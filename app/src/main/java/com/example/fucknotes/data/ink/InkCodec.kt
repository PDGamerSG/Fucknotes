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

    /** Compressing a path costs far more than keeping it, so each stroke does it once. */
    private fun inputsOf(ink: InkStroke): String = ink.storedInputs ?: run {
        val bytes = ByteArrayOutputStream().use { out ->
            ink.inputs.encode(out)
            out.toByteArray()
        }
        Base64.encodeToString(bytes, Base64.NO_WRAP)
    }.also { ink.storedInputs = it }

    /** Identifies what a stroke looks like: the same ink always gives the same stamp. */
    internal fun stamp(ink: InkStroke): Long {
        val brush = ink.brush
        var hash = inputsOf(ink).hashCode().toLong()
        hash = hash * 1_000_003L + brush.colorIntArgb
        hash = hash * 1_000_003L + brush.size.toRawBits()
        return hash * 1_000_003L + ink.tool.ordinal * 31L + (ink.shape?.ordinal ?: -1)
    }

    /** [strokes] added to the end of stored ink, without building what is already there. */
    fun append(raw: String, strokes: List<InkStroke>): String {
        if (raw.isBlank()) return encode(strokes)
        if (strokes.isEmpty()) return raw
        val encoded = encode(strokes)
        join(raw, encoded)?.let { return it }
        val stored = json.decodeFromString<Page>(raw)
        val added = json.decodeFromString<Page>(encoded)
        return json.encodeToString(stored.copy(strokes = stored.strokes + added.strokes))
    }

    /** Two pages this codec wrote as one, copied rather than read; null when [first] is not one. */
    internal fun join(first: String, second: String): String? {
        if (!first.startsWith(PAGE_START) || !first.endsWith("}$PAGE_END")) return null
        return StringBuilder(first.length + second.length)
            .append(first, 0, first.length - PAGE_END.length).append(',')
            .append(second, PAGE_START.length, second.length).toString()
    }

    /**
     * The stored form of a page of ink. An autosave writes thousands of strokes that have not
     * changed since the last one, so their paths are copied into one buffer of the right size
     * instead of passing through the serializer; the text is the same, letter for letter.
     */
    fun encode(strokes: List<InkStroke>): String {
        if (strokes.isEmpty()) return ""
        var size = 16
        for (ink in strokes) size += inputsOf(ink).length + STROKE_OVERHEAD
        val out = StringBuilder(size).append(PAGE_START)
        strokes.forEachIndexed { i, ink ->
            val brush = ink.brush
            if (i > 0) out.append(',')
            appendStroke(out, inputsOf(ink), ink.tool, brush.colorIntArgb, brush.size, brush.epsilon, ink.shape)
        }
        return out.append(PAGE_END).toString()
    }

    /** Nothing here needs escaping: Base64, enum names and finite numbers. */
    internal fun appendStroke(
        out: StringBuilder, inputs: String, tool: InkTool, colorArgb: Int, size: Float, epsilon: Float, shape: InkShape?,
    ) {
        out.append("{\"inputs\":\"").append(inputs).append("\",\"tool\":\"").append(tool.name)
            .append("\",\"colorArgb\":").append(colorArgb).append(",\"size\":").append(size)
            .append(",\"epsilon\":").append(epsilon)
        if (shape != null) out.append(",\"shape\":\"").append(shape.name).append('"')
        out.append('}')
    }

    private const val PAGE_START = "{\"strokes\":["
    private const val PAGE_END = "]}"

    // The names of the fields, and room for the numbers in them.
    private const val STROKE_OVERHEAD = 128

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
        val stored = parseOwn(raw) ?: runCatching { json.decodeFromString<Page>(raw) }.getOrNull()?.strokes
        return stored.orEmpty().map { dto ->
            val tool = runCatching { InkTool.valueOf(dto.tool) }.getOrDefault(InkTool.PEN)
            daylightOfNightSlip(dto.colorArgb, tool)?.let { dto.copy(colorArgb = it) } ?: dto
        }
    }

    /**
     * Reads a page laid out exactly as [encode] lays it out, several times faster than the
     * serializer, which looks at every letter of the paths. Null for any other JSON: another
     * order of fields, spaces, escapes or a version this app does not know, all of which are the
     * serializer's to judge.
     */
    internal fun parseOwn(raw: String): List<StrokeDto>? {
        if (!raw.startsWith(PAGE_START) || !raw.endsWith("}$PAGE_END") || raw.indexOf('\\') >= 0) return null
        val end = raw.length - PAGE_END.length
        val strokes = ArrayList<StrokeDto>(raw.length / 400 + 16)
        var at = PAGE_START.length
        /** The text from after [name] to the next [until], or null when [name] is not what comes next. */
        fun field(name: String, until: Char): String? {
            if (!raw.startsWith(name, at)) return null
            val from = at + name.length
            val to = raw.indexOf(until, from)
            if (to < 0 || to >= end) return null
            at = to + 1
            return raw.substring(from, to)
        }
        while (true) {
            val inputs = field("{\"inputs\":\"", '"') ?: return null
            val tool = field(",\"tool\":\"", '"') ?: return null
            val color = field(",\"colorArgb\":", ',')?.toIntOrNull() ?: return null
            val size = field("\"size\":", ',')?.toFloatOrNull() ?: return null
            if (!raw.startsWith("\"epsilon\":", at)) return null
            at += "\"epsilon\":".length
            val from = at
            while (at < end && raw[at] != ',' && raw[at] != '}') at++
            val epsilon = raw.substring(from, at).toFloatOrNull() ?: return null
            val shape = if (at < end && raw[at] == ',') {
                val name = field(",\"shape\":\"", '"') ?: return null
                InkShape.entries.firstOrNull { it.name == name } ?: return null
            } else null
            if (at >= end || raw[at] != '}') return null
            strokes += StrokeDto(inputs, tool, color, size, epsilon, shape)
            at++
            if (at == end) return strokes
            if (raw[at] != ',') return null
            at++
        }
    }

    /** One stroke from its stored form: the input batch decoded and the mesh built. */
    fun decodeStroke(dto: StrokeDto): InkStroke? = decodeInputs(dto)?.let { build(dto, it) }

    /** The cheap half of a stroke: where the pen went. */
    internal fun decodeInputs(dto: StrokeDto): ImmutableStrokeInputBatch? = storedInputs(dto)?.batch

    private fun storedInputs(dto: StrokeDto): StoredInputs? =
        runCatching { StoredInputsReader.read(dto.inputs) }.getOrNull() ?: runCatching {
            val batch = ByteArrayInputStream(Base64.decode(dto.inputs, Base64.NO_WRAP)).use { StrokeInputBatch.decode(it) }
            StoredInputs(batch, StoredInputsReader.extentOf(batch))
        }.getOrNull()

    /** A stored stroke whose outline is made the first time something needs it. */
    internal fun open(dto: StrokeDto): InkStroke? = runCatching {
        val stored = storedInputs(dto) ?: return null
        InkStroke.unbuilt(brushOf(dto), stored, toolOf(dto), dto.shape).also { it.storedInputs = dto.inputs }
    }.getOrNull()

    /** How far down the notebook a stroke begins. */
    internal fun startOf(inputs: StrokeInputBatch): Float? = if (inputs.size == 0) null else inputs.get(0).y

    /** The expensive half: the outline the pen leaves. */
    internal fun build(dto: StrokeDto, inputs: ImmutableStrokeInputBatch): InkStroke? = runCatching {
        InkStroke(Stroke(brush = brushOf(dto), inputs = inputs), toolOf(dto), dto.shape).also { it.storedInputs = dto.inputs }
    }.getOrNull()

    private fun toolOf(dto: StrokeDto) = runCatching { InkTool.valueOf(dto.tool) }.getOrDefault(InkTool.PEN)

    private fun brushOf(dto: StrokeDto): Brush {
        val tool = toolOf(dto)
        return Brush.createWithColorIntArgb(
            family = if (dto.shape != null && tool == InkTool.MARKER) shapeFamily else familyForTool(tool),
            colorIntArgb = colorForTool(tool, dto.colorArgb),
            size = dto.size,
            epsilon = dto.epsilon,
        )
    }

    /** Another colour for the same path, outline and shape. */
    fun recolor(inkStroke: InkStroke, colorArgb: Int): InkStroke = inkStroke.copy(
        stroke = inkStroke.stroke.run { copy(brush.copyWithColorIntArgb(colorForTool(inkStroke.tool, colorArgb))) },
    ).also { it.storedInputs = inkStroke.storedInputs }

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
