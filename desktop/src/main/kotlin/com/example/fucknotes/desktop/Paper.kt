package com.example.fucknotes.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.example.fucknotes.sync.MediaRef
import com.example.fucknotes.sync.NoteDoc
import org.jetbrains.skia.Paint
import java.util.LinkedHashMap
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.round
import kotlin.math.roundToInt

internal data class PageSize(val width: Float, val height: Float) {
    companion object {
        fun decode(format: String): PageSize {
            if (format.startsWith("PDF_")) {
                val values = format.split('_')
                val w = values.getOrNull(1)?.toFloatOrNull()
                val h = values.getOrNull(2)?.toFloatOrNull()
                if (w != null && h != null && w in 72f..2000f && h in 72f..2000f) return PageSize(w, h)
            }
            val (w, h) = when (format.removeSuffix("_L")) {
                "A5" -> PageSize(420f, 595f)
                "B5" -> PageSize(499f, 709f)
                "LETTER" -> PageSize(612f, 792f)
                else -> PageSize(595f, 842f)
            }
            return if (format.endsWith("_L")) PageSize(h, w) else PageSize(w, h)
        }
    }
}

internal fun NoteDoc.night(systemDark: Boolean) = when (appearance) {
    "DARK", "PITCH_BLACK" -> true
    "LIGHT" -> false
    else -> systemDark
}

internal val NoteDoc.isInk: Boolean get() = type == "NOTEBOOK" || type == "DRAWING"
internal val NoteDoc.firstTitle: String get() = title.ifBlank { "Untitled" }

internal val nightImage by lazy { ColorFilter.colorMatrix(ColorMatrix(FloatArray(20) { i ->
    val row = i / 5
    val col = i % 5
    when {
        row == 3 -> if (col == 3) 1f else 0f
        col == 4 -> 255f * 0.86f
        col == 3 -> 0f
        row == col -> 0.333f * 0.86f
        else -> -0.667f * 0.86f
    }
})) }

/** Matches the Android reader's hue-preserving inversion, including the highlight lightness floor. */
internal fun nightInk(argb: Int, highlight: Boolean): Int {
    val r = (argb ushr 16 and 255) / 255f
    val g = (argb ushr 8 and 255) / 255f
    val b = (argb and 255) / 255f
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val l = (max + min) / 2
    val d = max - min
    val saturation = if (d == 0f) 0f else d / (if (l > 0.5f) 2f - max - min else max + min)
    val hue = when {
        d == 0f -> 0f
        max == r -> ((g - b) / d + if (g < b) 6f else 0f) / 6f
        max == g -> ((b - r) / d + 2f) / 6f
        else -> ((r - g) / d + 4f) / 6f
    }
    val light = if (highlight) maxOf(l, 0.60f) else minOf(1f - l, 0.88f)
    val s = saturation * 0.92f
    val q = if (light < 0.5f) light * (1f + s) else light + s - light * s
    val p = 2f * light - q
    fun channel(h: Float): Int {
        val t = (h + 1f) % 1f
        val v = when {
            t < 1f / 6 -> p + (q - p) * 6f * t
            t < 0.5f -> q
            t < 2f / 3 -> p + (q - p) * (2f / 3 - t) * 6f
            else -> p
        }
        return (v * 255f).roundToInt().coerceIn(0, 255)
    }
    return (argb and 0xff000000.toInt()) or (channel(hue + 1f / 3) shl 16) or
        (channel(hue) shl 8) or channel(hue - 1f / 3)
}

/** Old Android builds sometimes saved ink in its displayed night color. Preserve valid palette RGBs. */
private val knownInks = intArrayOf(
    0x1B1B1F, 0x5A5A66, 0x2F6FED, 0x1B9AAA, 0x2E9E5B, 0xE8A317, 0xE23B3B, 0x8E44AD,
    0xFFE14D, 0x7BE0A6, 0xFFAFCC, 0x171B23, 0x7B818A, 0xD1D5DB, 0xFFFFFF, 0x2386DC,
    0xE84158, 0x299B62, 0xFFDF43, 0xF18432, 0xC75AA4, 0x9C5B31, 0xFFBC7E, 0x9ADD70,
    0x44BF42, 0x7954A1, 0x279DA8,
)
private val daylightTables = listOf(false, true).map { highlight ->
    knownInks.associateBy { nightInk(it, highlight) and 0xffffff }
        .filterKeys { it != 0 && it !in knownInks }
}

internal fun restoreDaylight(argb: Int, highlight: Boolean): Int {
    val rgb = daylightTables[if (highlight) 1 else 0][argb and 0xffffff] ?: return argb
    return (argb and 0xff000000.toInt()) or rgb
}

internal data class PageImage(val ref: MediaRef, val rect: Rect, val clip: Rect?)

internal class InkPage(
    val doc: NoteDoc,
    private val strokes: StrokeIndex,
) {
    val page = PageSize.decode(doc.pageFormat)
    val notebook = doc.type == "NOTEBOOK"
    val images = doc.media.mapNotNull { media ->
        val index = media.pageIndex ?: return@mapNotNull null
        if (media.type != "IMAGE" || index < 0 || media.width <= 0 || media.height <= 0 ||
            !listOf(media.x, media.y, media.width, media.height).all { it.isFinite() && kotlin.math.abs(it) <= 10_000_000f }
        ) return@mapNotNull null
        val top = if (notebook) index * page.height else 0f
        val clip = if (notebook) Rect(0f, top, page.width, top + page.height) else null
        PageImage(media, Rect(Offset(media.x, media.y + top), Size(media.width, media.height)), clip)
    }
    private val inkBounds = images.fold(strokes.bounds) { bounds, image -> bounds?.union(image.rect) ?: image.rect }
    // Android keeps pages until explicitly removed, even if there is nothing on them.
    val pageCount = doc.pageCount.coerceIn(1, 500)
    val annotationBottom: Float get() = strokes.bounds?.bottom ?: 0f
    val bounds = if (notebook) Rect(0f, 0f, page.width, pageCount * page.height)
        else Rect(0f, 0f, page.width, page.height).let { original ->
            if (inkBounds == null) original else original.union(inkBounds.inflate(36f))
        }

    fun DrawScope.paint(view: Rect, zoom: Float, dark: Boolean, bitmaps: Map<String, ImageBitmap>, awaited: Set<String> = emptySet()) {
        val paper = if (dark) Color.Black else Color(doc.colorArgb.takeIf { it != 0 } ?: 0xffFFFFFF.toInt())
        val rule = if (dark) Color(0xff4A5566) else Color(doc.lineColorArgb.takeIf { it != 0 } ?: 0xffD5DBE4.toInt())
        if (notebook) {
            val visible = bounds.intersect(view)
            if (visible.width <= 0f || visible.height <= 0f) return
            val start = floor(visible.top / page.height).toInt()
            val end = ceil(visible.bottom / page.height).toInt().coerceAtMost(pageCount)
            clipRect(bounds.left, bounds.top, bounds.right, bounds.bottom) {
                for (i in start until end) {
                    val sheet = Rect(0f, i * page.height, page.width, (i + 1) * page.height)
                    drawRect(paper, sheet.topLeft, sheet.size)
                    rules(doc, sheet.intersect(view), sheet.topLeft, sheet.width, zoom, rule)
                    if (i > 0) drawLine(if (dark) Color(0xff2C323D) else Color(0xffD6DBE4),
                        sheet.topLeft, sheet.topRight, strokeWidth = 1f / zoom)
                }
                drawContent(visible, dark, bitmaps, awaited)
            }
        } else {
            drawRect(paper, view.topLeft, view.size)
            rules(doc, view, Offset.Zero, 0f, zoom, rule)
            drawContent(view, dark, bitmaps, awaited)
        }
    }

    fun DrawScope.paintAnnotation(view: Rect, dark: Boolean) {
        val canvas = drawContext.canvas.nativeCanvas
        Paint().use { paint ->
            paint.isAntiAlias = true
            for (stroke in strokes.visible(view)) {
                paint.color = if (dark) stroke.night else stroke.day
                canvas.drawPath(stroke.path, paint)
            }
        }
    }

    private fun DrawScope.drawContent(view: Rect, dark: Boolean, bitmaps: Map<String, ImageBitmap>, awaited: Set<String>) {
        for ((ref, rect, clip) in images) {
            val bitmap = bitmaps[ref.sha256]
            if (bitmap == null && ref.sha256 !in awaited) continue
            if (!view.overlaps(rect)) continue
            val visible = clip?.intersect(view) ?: view
            if (!visible.overlaps(rect)) continue
            clipRect(visible.left, visible.top, visible.right, visible.bottom) {
                if (bitmap == null) awaitedPicture(rect, dark)
                else drawImage(bitmap, dstOffset = IntOffset(rect.left.roundToInt(), rect.top.roundToInt()),
                    dstSize = IntSize(rect.width.roundToInt().coerceAtLeast(1), rect.height.roundToInt().coerceAtLeast(1)),
                    colorFilter = if (dark) nightImage else null)
            }
        }
        paintAnnotation(view, dark)
    }
}

internal fun DrawScope.rules(doc: NoteDoc, visible: Rect, origin: Offset, width: Float, zoom: Float, color: Color) =
    rules(doc.paperStyle, doc.lineSpacingDp, visible, origin, width, zoom, color)

internal fun DrawScope.rules(style: String, spacing: Int, visible: Rect, origin: Offset, width: Float, zoom: Float, color: Color) {
    if (style !in listOf("LINED", "GRID", "DOTTED")) return
    val dot = style == "DOTTED"
    var pitch = spacing.takeIf { it > 0 }?.toFloat()?.coerceAtLeast(2f) ?: 24f
    if (dot) {
        pitch *= 1.77f
        if (width > pitch) pitch = width / round(width / pitch)
    }
    val start = if (dot) pitch / 2f else pitch
    var step = pitch
    while (step * zoom < if (dot) 18f else 4f) step *= 2
    fun first(edge: Float, offset: Float): Float = offset + start + ceil((edge - offset - start) / step) * step
    val xStart = first(visible.left, origin.x)
    var y = first(visible.top, origin.y)
    val weight = (0.75f / zoom).coerceIn(0.35f, 1.15f)
    while (y < visible.bottom) {
        if (dot) {
            var x = xStart
            while (x < visible.right) {
                drawCircle(color, 0.9f / zoom.coerceIn(0.6f, 1.4f), Offset(x, y))
                x += step
            }
        } else drawLine(color, Offset(visible.left, y), Offset(visible.right, y), weight)
        y += step
    }
    if (style == "GRID") {
        var x = xStart
        while (x < visible.right) {
            drawLine(color, Offset(x, visible.top), Offset(x, visible.bottom), weight)
            x += step
        }
    }
}

internal fun Rect.union(other: Rect) = Rect(minOf(left, other.left), minOf(top, other.top),
    maxOf(right, other.right), maxOf(bottom, other.bottom))

/** A bounding-volume tree skips off-screen ink in both axes. Visible hits are still painted
 * in original order, since a highlighter and a pen can overlap. */
internal class StrokeIndex(private val strokes: List<InkOutline>) {
    private class Node(val bounds: Rect, val ids: List<Int>, val left: Node? = null, val right: Node? = null)
    private val root = if (strokes.isEmpty()) null else build(strokes.indices.toList())
    val bounds: Rect? get() = root?.bounds

    private fun build(ids: List<Int>): Node {
        val box = ids.map { strokes[it].bounds }.reduce(Rect::union)
        if (ids.size <= 16) return Node(box, ids)
        val sorted = ids.sortedBy { if (box.width >= box.height) strokes[it].bounds.center.x else strokes[it].bounds.center.y }
        val middle = sorted.size / 2
        return Node(box, emptyList(), build(sorted.subList(0, middle)), build(sorted.subList(middle, sorted.size)))
    }

    fun visible(view: Rect): List<InkOutline> {
        val hits = ArrayList<Int>()
        fun visit(node: Node?) {
            if (node == null || !node.bounds.overlaps(view)) return
            for (id in node.ids) if (strokes[id].bounds.overlaps(view)) hits.add(id)
            visit(node.left)
            visit(node.right)
        }
        visit(root)
        hits.sort()
        return hits.map(strokes::get)
    }
}

internal class InkRepository {
    private val outlines = object : LinkedHashMap<StoredStroke, InkOutline?>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<StoredStroke, InkOutline?>) = size > 12_000
    }
    private val pages = object : LinkedHashMap<String, Pair<String, StrokeIndex>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<String, StrokeIndex>>) = size > 6
    }

    @Synchronized
    fun page(doc: NoteDoc): InkPage {
        val stored = pages[doc.uid]?.takeIf { it.first == doc.drawingJson }?.second ?: StrokeIndex(
            runCatching { desktopJson.decodeFromString<StoredInk>(doc.drawingJson).strokes }.getOrDefault(emptyList())
                .mapNotNull { dto -> outlines.getOrPut(dto) { runCatching { dto.outline() }.getOrNull() } },
        ).also { pages[doc.uid] = doc.drawingJson to it }
        return InkPage(doc, stored)
    }
}
