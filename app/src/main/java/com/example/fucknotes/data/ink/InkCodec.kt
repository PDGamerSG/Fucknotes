package com.example.fucknotes.data.ink

import android.util.Base64
import androidx.ink.brush.Brush
import androidx.ink.brush.ExperimentalInkCustomBrushApi
import androidx.ink.brush.BrushFamily
import androidx.ink.brush.StockBrushes
import androidx.ink.storage.decode
import androidx.ink.storage.encode
import androidx.ink.strokes.ImmutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInputBatch
import com.example.fucknotes.data.model.InkTool
import com.example.fucknotes.ui.editor.ink.daylightOfNightSlip
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Collections
import java.util.WeakHashMap

/**
 * An Ink API stroke plus the tool that drew it.
 *
 * The tool is carried alongside rather than recovered from [Stroke.brush] because a [BrushFamily]
 * is an opaque native handle — tagging at creation time is exact, cheap and survives a round trip
 * through storage.
 */
data class InkStroke(
    val stroke: Stroke,
    val tool: InkTool,
    /** Optional clean-shape metadata; null keeps ordinary handwriting compact. */
    val shape: InkShape? = null,
) {
    // The mesh is immutable. Compute once, off the UI thread for decoded ink.
    val bounds = stroke.shape.computeBoundingBox()
}

/**
 * Persists Ink API strokes into the single `drawingJson` column on a note.
 *
 * A stroke is fully described by its input batch plus the brush that drew it, so only those are
 * stored; the tessellated mesh is rebuilt by the Ink runtime on load. Input batches are encoded by
 * the library into a compressed binary blob, Base64-wrapped so the whole page still travels inside
 * ordinary JSON — and therefore inside the backup zip unchanged.
 */
object InkCodec {

    const val FORMAT_VERSION = 1

    // Omit optional shape tags on ordinary handwriting. The required brush/input fields are still
    // present, while old JSON remains readable because every omitted value has a decoder default.
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    /**
     * Re-encoding every stroke on each autosave gets wasteful once a page runs long, so encoded
     * bytes are memoised per stroke instance. Weak keys let strokes dropped by undo be collected.
     */
    private val encodedCache: MutableMap<Stroke, String> =
        Collections.synchronizedMap(WeakHashMap())

    /**
     * Which tool a brush was made for. Strong and bounded rather than weak: brushes compare by
     * value, and a weak map keyed by an older equal brush could lose the entry under the feet of a
     * stroke still being drawn. The brush family answers on its own when the map does not.
     */
    private val brushTools: MutableMap<Brush, InkTool> = Collections.synchronizedMap(
        object : LinkedHashMap<Brush, InkTool>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Brush, InkTool>?): Boolean = size > 512
        }
    )

    fun toolForStroke(stroke: Stroke, fallback: InkTool): InkTool =
        brushTools[stroke.brush] ?: toolForFamily(stroke.brush.family) ?: fallback

    /** The brush tool whose family this is, by value; null for a family this app never makes. */
    fun toolForFamily(family: BrushFamily): InkTool? =
        InkTool.entries.firstOrNull { it.isBrush && familyForTool(it) == family }

    @Serializable
    private data class Page(
        val version: Int = FORMAT_VERSION,
        val strokes: List<StrokeDto> = emptyList(),
    )

    @Serializable
    data class StrokeDto(
        /** Base64 of the library-encoded [StrokeInputBatch]. */
        val inputs: String,
        val tool: String,
        val colorArgb: Int,
        val size: Float,
        val epsilon: Float,
        /** Omitted for ordinary freehand strokes to keep legacy notes small. */
        val shape: InkShape? = null,
    )

    private fun inputsOf(stroke: Stroke): String = encodedCache.getOrPut(stroke) {
        val bytes = ByteArrayOutputStream().use { out ->
            stroke.inputs.encode(out)
            out.toByteArray()
        }
        Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    /** Identifies what a stroke looks like: the same ink always gives the same stamp. */
    internal fun stamp(ink: InkStroke): Long {
        val brush = ink.stroke.brush
        var hash = inputsOf(ink.stroke).hashCode().toLong()
        hash = hash * 1_000_003L + brush.colorIntArgb
        hash = hash * 1_000_003L + brush.size.toRawBits()
        return hash * 1_000_003L + ink.tool.ordinal * 31L + (ink.shape?.ordinal ?: -1)
    }

    /** [strokes] added to the end of stored ink, without building what is already there. */
    fun append(raw: String, strokes: List<InkStroke>): String {
        if (raw.isBlank()) return encode(strokes)
        val stored = json.decodeFromString<Page>(raw)
        val added = json.decodeFromString<Page>(encode(strokes))
        return json.encodeToString(stored.copy(strokes = stored.strokes + added.strokes))
    }

    fun encode(strokes: List<InkStroke>): String {
        if (strokes.isEmpty()) return ""
        val dtos = strokes.map { inkStroke ->
            val brush = inkStroke.stroke.brush
            StrokeDto(
                inputs = inputsOf(inkStroke.stroke),
                tool = inkStroke.tool.name,
                colorArgb = brush.colorIntArgb,
                size = brush.size,
                epsilon = brush.epsilon,
                shape = inkStroke.shape,
            )
        }
        return json.encodeToString(Page(strokes = dtos))
    }

    fun decode(raw: String): List<InkStroke> = parse(raw).mapNotNull { decodeStroke(it) }

    /**
     * The stored strokes, parsed but not yet built; building is the expensive half.
     *
     * A stroke that was stored in its night colour by the old pen-lift bug comes back in the pen
     * it was written with, so the page, its thumbnails and every export agree; the note itself
     * is rewritten the next time it is edited. See [daylightOfNightSlip].
     */
    fun parse(raw: String): List<StrokeDto> {
        if (raw.isBlank()) return emptyList()
        return runCatching { json.decodeFromString<Page>(raw) }.getOrNull()?.strokes.orEmpty().map { dto ->
            val tool = runCatching { InkTool.valueOf(dto.tool) }.getOrDefault(InkTool.PEN)
            daylightOfNightSlip(dto.colorArgb, tool)?.let { dto.copy(colorArgb = it) } ?: dto
        }
    }

    /** One stroke from its stored form: the input batch decoded and the mesh built. */
    fun decodeStroke(dto: StrokeDto): InkStroke? = decodeInputs(dto)?.let { build(dto, it) }

    /** The cheap half of a stroke: where the pen went. */
    internal fun decodeInputs(dto: StrokeDto): ImmutableStrokeInputBatch? = runCatching {
        ByteArrayInputStream(Base64.decode(dto.inputs, Base64.NO_WRAP)).use { StrokeInputBatch.decode(it) }
    }.getOrNull()

    /** How far down the notebook a stroke begins. */
    internal fun startOf(inputs: StrokeInputBatch): Float? = if (inputs.size == 0) null else inputs.get(0).y

    /** The expensive half: the outline the pen leaves. */
    internal fun build(dto: StrokeDto, inputs: ImmutableStrokeInputBatch): InkStroke? = runCatching {
        val tool = runCatching { InkTool.valueOf(dto.tool) }.getOrDefault(InkTool.PEN)
        val brush = Brush.createWithColorIntArgb(
            family = if (dto.shape != null && tool == InkTool.MARKER) shapeFamily else familyForTool(tool),
            colorIntArgb = colorForTool(tool, dto.colorArgb),
            size = dto.size,
            epsilon = dto.epsilon,
        )
        InkStroke(Stroke(brush = brush, inputs = inputs), tool, dto.shape).also {
            encodedCache[it.stroke] = dto.inputs
        }
    }.getOrNull()

    /** Rebuilds only the brush, preserving the exact vector input batch and shape metadata. */
    fun recolor(inkStroke: InkStroke, colorArgb: Int): InkStroke = inkStroke.copy(
        stroke = Stroke(
            brush = inkStroke.stroke.brush.copyWithColorIntArgb(colorForTool(inkStroke.tool, colorArgb)),
            inputs = inkStroke.stroke.inputs,
        )
    )

    /**
     * Builds the brush for a tool.
     *
     * [worldToScreenScale] is the combined density-and-zoom factor. Ink expresses `epsilon` in
     * stroke units, so the on-screen distance it stands for changes with zoom; scaling it here
     * keeps curve smoothing consistent whether the page sits at 1:1 or magnified.
     */
    fun brushFor(tool: InkTool, colorArgb: Int, widthDp: Float, worldToScreenScale: Float): Brush =
        Brush.createWithColorIntArgb(
            family = familyForTool(tool),
            colorIntArgb = colorForTool(tool, colorArgb),
            size = widthDp.coerceAtLeast(0.5f),
            epsilon = (0.1f / worldToScreenScale.coerceAtLeast(0.05f)).coerceIn(0.001f, 1f),
        ).also { brushTools[it] = tool }

    /** Generated geometry must reach every corner, both immediately and after decoding. */
    fun brushForShape(colorArgb: Int, widthDp: Float, worldToScreenScale: Float): Brush =
        brushFor(InkTool.MARKER, colorArgb, widthDp, worldToScreenScale)
            .copy(family = shapeFamily)
            .also { brushTools[it] = InkTool.MARKER }

    /**
     * Clamp rather than multiply alpha: repeated saves must never fade a highlight.  A quarter
     * opacity keeps black text readable underneath the chisel tip on both paper and imported PDFs.
     */
    internal fun colorForTool(tool: InkTool, argb: Int): Int =
        if (tool == InkTool.HIGHLIGHTER) {
            (argb and 0x00FFFFFF) or (minOf(argb ushr 24, HIGHLIGHTER_ALPHA) shl 24)
        } else argb

    private const val HIGHLIGHTER_ALPHA = 64

    // One instance per family, so lookups by family work by identity as well as by value.
    @OptIn(ExperimentalInkCustomBrushApi::class)
    // Ink 1.0.0 exposes its spring input model with a library annotation; pinned and device-tested.
    @Suppress("RestrictedApi")
    private val penFamily: BrushFamily by lazy { StockBrushes.pressurePen().copy(inputModel = BrushFamily.SPRING_MODEL) }
    private val markerFamily: BrushFamily by lazy { StockBrushes.marker() }
    @OptIn(ExperimentalInkCustomBrushApi::class)
    @Suppress("RestrictedApi")
    // The stock marker's sliding-window model rounds a sparse rectangle into a loop and
    // shortens arrowheads. Shape inputs already describe their exact path; do not smooth it.
    private val shapeFamily: BrushFamily by lazy {
        StockBrushes.marker().copy(inputModel = BrushFamily.EXPERIMENTAL_NAIVE_MODEL)
    }
    private val highlighterFamily: BrushFamily by lazy { StockBrushes.highlighter() }
    private val dashedFamily: BrushFamily by lazy { StockBrushes.dashedLine() }
    private val plainPenFamily: BrushFamily by lazy { StockBrushes.pressurePen() }

    private fun familyForTool(tool: InkTool): BrushFamily = when (tool) {
        // The stock pressure pen uses the raw input model.  On a large, high-density tablet that
        // can make tiny digitiser samples visible as a wobble, especially at slow handwriting
        // speed.  Reusing its coat with Ink's spring input model keeps pressure and tilt behaviour
        // while smoothing the path before it is tessellated.  The same family is used on decode so
        // saved strokes retain the exact rendering behaviour of newly written strokes.
        InkTool.PEN -> penFamily
        InkTool.MARKER -> markerFamily
        InkTool.HIGHLIGHTER -> highlighterFamily
        InkTool.DASHED -> dashedFamily
        // Not brush tools; fall back to the pen so callers never get a null family.
        InkTool.ERASER, InkTool.PAN, InkTool.LASSO, InkTool.SHAPE, InkTool.LASER -> plainPenFamily
    }
}
