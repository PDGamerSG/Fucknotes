package com.example.fucknotes.desktop.ink

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.example.fucknotes.desktop.CodedInk
import com.example.fucknotes.desktop.InkBatch
import com.example.fucknotes.desktop.MAX_NIB
import com.example.fucknotes.desktop.inkColors
import com.example.fucknotes.desktop.nibOutline
import org.jetbrains.skia.Path
import java.lang.ref.SoftReference
import kotlin.math.abs
import kotlin.math.hypot

/** Where the pen went, and with what nib. Shared by every copy of a stroke, wherever it is moved. */
internal class InkGeometry(
    val batch: InkBatch, val tool: String, val size: Float, private val epsilon: Float, private val exact: Boolean,
) {
    /** Around the inputs and the widest the nib can be, so it never has to wait for the outline. */
    val bounds: Rect = run {
        val x = batch.x
        val y = batch.y
        var left = x[0]; var right = x[0]; var top = y[0]; var bottom = y[0]
        for (i in 1 until x.size) {
            if (x[i] < left) left = x[i] else if (x[i] > right) right = x[i]
            if (y[i] < top) top = y[i] else if (y[i] > bottom) bottom = y[i]
        }
        // The pen can grow to twice its size, and its spring can carry it a little past a turn.
        val reach = if (tool == "PEN" && !exact) size + 2f else size / 2f * if (tool == "DASHED") 2.3f else 1.1f
        Rect(left - reach, top - reach, right + reach, bottom + reach)
    }

    // An outline is quick to make again, and a large notebook has more of them than fit comfortably.
    private var kept: SoftReference<Path>? = null

    val path: Path get() = kept?.get() ?: nibOutline(tool, size, epsilon, exact, batch).toPath().also { kept = SoftReference(it) }

    /** Whether a round eraser of [radius] going from [a] to [b] touches the stroke. */
    fun touches(a: Offset, b: Offset, radius: Float): Boolean {
        val x = batch.x
        val y = batch.y
        val reach = radius + size / 2f
        if (x.size == 1) return segmentDistance(a, b, x[0], y[0], x[0], y[0]) <= reach
        for (i in 1 until x.size) if (segmentDistance(a, b, x[i - 1], y[i - 1], x[i], y[i]) <= reach) return true
        return false
    }
}

/**
 * One stroke on the page. It never changes; an edit puts another in its place. Strokes are told
 * apart by identity, so the same stroke is found again after an undo.
 */
internal class InkStroke private constructor(
    val geometry: InkGeometry?,
    val dx: Float,
    val dy: Float,
    val colorArgb: Int,
    private val source: Source,
) {
    /** What the stored text is made from. */
    private class Source(val inputs: Lazy<String>, val stored: String?, val shape: String?, val epsilon: Float)

    val bounds: Rect? = geometry?.bounds?.translate(dx, dy)
    val tool: String get() = geometry?.tool ?: "PEN"
    private val colors = inkColors(tool, colorArgb)
    val day: Int get() = colors.first
    val night: Int get() = colors.second

    /** The stroke as the note stores it. Coding it is the slow part, so it happens once, when first asked for. */
    val text: String by lazy {
        if (source.stored != null && (geometry == null || dx == 0f && dy == 0f && !recolored)) return@lazy source.stored
        val inputs = if (dx == 0f && dy == 0f) source.inputs.value else CodedInk.translate(source.inputs.value, dx, dy)
        val old = source.stored?.let(StrokeText::parse)
        if (old != null) old.changed("inputs" to "\"$inputs\"", "colorArgb" to "$colorArgb")
        else StrokeText.write(inputs, tool, colorArgb, geometry!!.size, source.epsilon, source.shape)
    }
    private var recolored = false

    fun moved(x: Float, y: Float) = InkStroke(geometry, dx + x, dy + y, colorArgb, source).also { it.recolored = recolored }
    fun recolored(argb: Int) = InkStroke(geometry, dx, dy, forTool(tool, argb), source).also { it.recolored = true }

    fun touches(a: Offset, b: Offset, radius: Float): Boolean {
        val by = Offset(dx, dy)
        return geometry?.touches(a - by, b - by, radius) == true
    }

    /** The share of the stroke's inputs inside a loop. */
    fun shareInside(loop: List<Offset>): Float {
        val batch = geometry?.batch ?: return 0f
        var inside = 0
        for (i in batch.x.indices) if (loopContains(loop, batch.x[i] + dx, batch.y[i] + dy)) inside++
        return inside / batch.x.size.toFloat()
    }

    companion object {
        /** A new stroke. Its points lie on the grid they will be stored on. */
        fun written(tool: InkTool, argb: Int, size: Float, epsilon: Float, batch: InkBatch, shape: InkShape? = null): InkStroke {
            val inputs = lazy { CodedInk.encode(batch) }
            return InkStroke(InkGeometry(batch, tool.name, size, epsilon, shape != null), 0f, 0f, forTool(tool.name, argb),
                Source(inputs, null, shape?.name, epsilon))
        }

        /** A stored stroke. One that cannot be read is kept as it is, so saving never loses it, but not shown. */
        fun stored(text: String): InkStroke {
            var argb = 0
            var inputs = ""
            val geometry = runCatching {
                val fields = StrokeText.parse(text)
                inputs = checkNotNull(fields.string("inputs"))
                argb = checkNotNull(fields.int("colorArgb"))
                val size = checkNotNull(fields.float("size"))
                require(size.isFinite() && size > 0f && size <= MAX_NIB)
                val batch = CodedInk.decode(inputs)
                require(batch.x.isNotEmpty() && batch.x.all { abs(it) < 10_000_000 } && batch.y.all { abs(it) < 10_000_000 })
                val tool = fields.string("tool").takeIf { it in Brushes } ?: "PEN"
                InkGeometry(batch, tool, size, fields.float("epsilon") ?: 0.1f, fields.string("shape") != null)
            }.getOrNull()
            return InkStroke(geometry, 0f, 0f, argb, Source(lazyOf(inputs), text, null, 0.1f))
        }

        fun stored(tool: InkTool, argb: Int): Int = forTool(tool.name, argb)

        private val Brushes = InkTool.entries.filter { it.isBrush }.map { it.name }.toSet()

        /** A highlighter is stored see-through. Limited rather than multiplied, so saving again never fades it. */
        private fun forTool(tool: String, argb: Int) =
            if (tool == "HIGHLIGHTER") (argb and 0xffffff) or (minOf(argb ushr 24, 64) shl 24) else argb
    }
}

/** Even-odd test; an open loop counts as closed. */
internal fun loopContains(loop: List<Offset>, x: Float, y: Float): Boolean {
    if (loop.size < 3) return false
    var inside = false
    var b = loop.last()
    for (a in loop) {
        if ((a.y > y) != (b.y > y) && x < (b.x - a.x) * (y - a.y) / (b.y - a.y) + a.x) inside = !inside
        b = a
    }
    return inside
}

private fun segmentDistance(a: Offset, b: Offset, cx: Float, cy: Float, ex: Float, ey: Float): Float {
    fun side(px: Float, py: Float, qx: Float, qy: Float, x: Float, y: Float) = (qx - px) * (y - py) - (qy - py) * (x - px)
    val one = side(a.x, a.y, b.x, b.y, cx, cy)
    val two = side(a.x, a.y, b.x, b.y, ex, ey)
    val three = side(cx, cy, ex, ey, a.x, a.y)
    val four = side(cx, cy, ex, ey, b.x, b.y)
    if (one * two < 0f && three * four < 0f) return 0f
    return minOf(
        pointDistance(cx, cy, a.x, a.y, b.x, b.y), pointDistance(ex, ey, a.x, a.y, b.x, b.y),
        pointDistance(a.x, a.y, cx, cy, ex, ey), pointDistance(b.x, b.y, cx, cy, ex, ey),
    )
}

private fun pointDistance(x: Float, y: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
    val dx = bx - ax
    val dy = by - ay
    val length = dx * dx + dy * dy
    val t = if (length > 0f) (((x - ax) * dx + (y - ay) * dy) / length).coerceIn(0f, 1f) else 0f
    return hypot(ax + dx * t - x, ay + dy * t - y)
}
