package com.example.fucknotes.desktop

import androidx.compose.ui.geometry.Rect
import com.example.fucknotes.desktop.ink.Contours
import com.example.fucknotes.desktop.ink.NibPath
import com.example.fucknotes.desktop.ink.PenNib
import com.example.fucknotes.desktop.ink.SpringModel
import com.example.fucknotes.desktop.ink.roundSweep
import com.example.fucknotes.desktop.ink.simplified
import com.example.fucknotes.desktop.ink.slidingWindow
import com.example.fucknotes.desktop.ink.tipSweep
import kotlinx.serialization.Serializable
import org.jetbrains.skia.Path
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

@Serializable
internal data class StoredInk(val version: Int = 1, val strokes: List<StoredStroke> = emptyList())

@Serializable
internal data class StoredStroke(
    val inputs: String,
    val tool: String,
    val colorArgb: Int,
    val size: Float,
    val epsilon: Float,
    val shape: String? = null,
)

internal data class InkOutline(val path: Path, val bounds: Rect, val day: Int, val night: Int)

/** Builds world-space fill geometry once. A single nonzero-winding fill also composites a
 * highlighter stroke as one shape, even where it crosses itself. */
internal fun StoredStroke.outline(): InkOutline? {
    if (!size.isFinite() || size <= 0f || size > MAX_NIB) return null
    val batch = CodedInk.decode(inputs)
    if (batch.x.isEmpty()) return null
    val outline = nibOutline(tool, size, epsilon, shape != null, batch)
    val (day, night) = inkColors(tool, colorArgb)
    return InkOutline(outline.toPath(), outline.bounds, day, night)
}

internal const val MAX_NIB = 2000f

/** What a stroke's stored colour looks like on a light and on a dark page. */
internal fun inkColors(tool: String, argb: Int): Pair<Int, Int> {
    val highlighter = tool == "HIGHLIGHTER"
    val color = restoreDaylight(argb, highlighter).let {
        if (highlighter) (it and 0xffffff) or (minOf(it ushr 24, 64) shl 24) else it
    }
    return color to nightInk(color, highlighter)
}

/** The area [tool] covers along [batch]: the shape the tablet's own library gives it. */
internal fun nibOutline(tool: String, size: Float, epsilon: Float, exact: Boolean, batch: InkBatch): Contours {
    require(batch.x.all { abs(it) < 10_000_000 } && batch.y.all { abs(it) < 10_000_000 })
    val path = Contours()
    when {
        exact || tool == "MARKER" -> {
            // A drawn shape is already the exact path; smoothing it would cut its corners.
            val line = if (exact) NibPath(batch.x.size).apply { for (i in batch.x.indices) add(batch.x[i], batch.y[i]) }
                else slidingWindow(batch)
            line.r.fill(size / 2f, 0, line.size)
            path.roundSweep(line.simplified())
        }
        tool == "HIGHLIGHTER" -> path.tipSweep(slidingWindow(batch).simplified(), chisel(size))
        tool == "DASHED" -> path.dashes(slidingWindow(batch), size)
        else -> {
            val nib = SpringModel(epsilon.takeIf { it.isFinite() }?.coerceIn(0.001f, 1f) ?: 0.1f)
            for (i in batch.x.indices) nib.add(batch.x[i], batch.y[i], batch.seconds[i], batch.pressure?.get(i) ?: 0f)
            nib.finish()
            PenNib(size, batch.tool == InkBatch.STYLUS, batch.unitCm).shape(nib.path, nib.state)
            path.roundSweep(nib.path.simplified())
        }
    }
    return path
}

/** The highlighter's nib: an upright bar with round ends, a quarter as wide as it is tall, leaning. */
internal fun chisel(size: Float) = roundedBar(size / 4f, size, size / 8f, 150.0)

/** The corners of a bar of [w] by [h] with corners of [radius], turned by [degrees], clockwise. */
private fun roundedBar(w: Float, h: Float, radius: Float, degrees: Double): Pair<FloatArray, FloatArray> {
    val turn = Math.toRadians(degrees)
    val x = FloatArray(4 * BAR_CORNER)
    val y = FloatArray(4 * BAR_CORNER)
    for (i in x.indices) {
        val quarter = i / BAR_CORNER
        val a = (quarter + (i % BAR_CORNER) / (BAR_CORNER - 1.0)) * Math.PI / 2
        val px = radius * cos(a) + (w / 2 - radius) * if (quarter == 0 || quarter == 3) 1 else -1
        val py = radius * sin(a) + (h / 2 - radius) * if (quarter < 2) 1 else -1
        x[i] = (px * cos(turn) - py * sin(turn)).toFloat()
        y[i] = (px * sin(turn) + py * cos(turn)).toFloat()
    }
    return x to y
}

private const val BAR_CORNER = 7

/** Dashes stay in line with the way the pen goes: bars twice as long as the pen is wide, three widths apart. */
internal fun Contours.dashes(line: NibPath, size: Float) {
    val (barX, barY) = roundedBar(size * 2f, size, size * 0.225f, 0.0)
    fun dash(x: Float, y: Float, angle: Float) {
        val c = cos(angle)
        val s = sin(angle)
        for (i in barX.indices) point(x + c * barX[i] - s * barY[i], y + s * barX[i] + c * barY[i])
        close()
    }
    var untilNext = 0f
    for (i in 0 until line.size - 1) {
        val dx = line.x[i + 1] - line.x[i]
        val dy = line.y[i + 1] - line.y[i]
        val distance = hypot(dx, dy)
        // Bound the number of dashes on unusually long lines with very small brushes.
        val gap = maxOf(size * 3f, distance / 10_000f)
        while (untilNext < distance) {
            val t = untilNext / distance
            dash(line.x[i] + dx * t, line.y[i] + dy * t, atan2(dy, dx))
            untilNext += gap
        }
        untilNext -= distance
    }
    if (line.size == 1) dash(line.x[0], line.y[0], 0f)
}
