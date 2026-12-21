package com.example.fucknotes.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import kotlinx.serialization.Serializable
import java.awt.BasicStroke
import java.awt.geom.Path2D
import java.awt.geom.PathIterator
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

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
private data class Sample(val position: Offset, val radius: Float)

/** Builds world-space fill geometry once. A single nonzero-winding fill also composites a
 * highlighter stroke as one shape, even where its chisel stamps overlap. */
internal fun StoredStroke.outline(): InkOutline? {
    if (!size.isFinite() || size <= 0f || size > 2000f) return null
    val batch = CodedInk.decode(inputs)
    if (batch.x.isEmpty()) return null
    val brush = when (tool) {
        "MARKER", "HIGHLIGHTER", "DASHED" -> tool
        else -> "PEN"
    }
    val samples = batch.samples(size, brush == "PEN" && shape == null)
    val points = if (shape == null) smooth(samples, epsilon) else samples
    val path = when {
        shape != null -> sharpShape(points, size)
        brush == "HIGHLIGHTER" -> chisel(points, size)
        brush == "DASHED" -> dashed(points, size)
        else -> roundSweep(points)
    }
    val highlighter = brush == "HIGHLIGHTER"
    val color = restoreDaylight(colorArgb, highlighter).let {
        if (highlighter) (it and 0xffffff) or (minOf(it ushr 24, 64) shl 24) else it
    }
    return InkOutline(path, path.getBounds(), color, nightInk(color, highlighter))
}

private fun InkBatch.samples(size: Float, pen: Boolean): List<Sample> {
    val points = x.indices.map { Offset(x[it], y[it]) }
    require(points.all { kotlin.math.abs(it.x) < 10_000_000 && kotlin.math.abs(it.y) < 10_000_000 })
    if (!pen) return points.map { Sample(it, size / 2f) }
    var smoothedPressure = (pressure?.firstOrNull() ?: 0f)
    var remaining = 0f
    val result = ArrayList<Sample>(points.size)
    for (i in points.indices.reversed()) {
        val next = points.getOrElse(i + 1) { points[i] }
        remaining += (next - points[i]).getDistance()
        result.add(Sample(points[i], (0.75f + 0.25f * (remaining / (size * 3f)).coerceAtMost(1f))))
    }
    result.reverse()
    return result.mapIndexed { i, sample ->
        if (i > 0) {
            val elapsed = (seconds[i] - seconds[i - 1]).coerceAtLeast(0.001f)
            smoothedPressure += ((pressure?.get(i) ?: 0f) - smoothedPressure) * (1f - exp(-elapsed / 0.03f))
        }
        val pressureScale = if (tool == 3) 1f + 0.5f * ((smoothedPressure - 0.8f) / 0.2f).coerceIn(0f, 1f) else 1f
        val direction = points.getOrElse(i + 1) { points[i] } - points.getOrElse(i - 1) { points[i] }
        val down = direction.unit().y
        val directionScale = 1f + 0.17f * ((down - 0.45f) / 0.2f).coerceIn(0f, 1f)
        sample.copy(radius = sample.radius * size / 2f * pressureScale * directionScale)
    }
}

private fun Offset.unit(): Offset {
    val distance = getDistance()
    return if (distance > 0.00001f) this / distance else Offset.Zero
}

/** Interpolates freehand input while limiting handles near short segments and tight turns. */
private fun smooth(points: List<Sample>, epsilon: Float): List<Sample> = buildList {
    add(points.first())
    val step = (epsilon.takeIf { it.isFinite() } ?: 0.1f).coerceIn(0.05f, 1f)
    for (i in 0 until points.lastIndex) {
        val a = points[i]
        val b = points[i + 1]
        val delta = b.position - a.position
        val distance = delta.getDistance()
        if (distance <= 0.0001f) continue
        val before = points.getOrElse(i - 1) { a }.position
        val after = points.getOrElse(i + 2) { b }.position
        val handle = distance / 3f
        val c1 = a.position + (b.position - before).unit() * handle
        val c2 = b.position - (after - a.position).unit() * handle
        val bend = ((c1 - a.position) - delta / 3f).getDistance() +
            ((b.position - c2) - delta / 3f).getDistance()
        val count = (sqrt(bend / step).toInt() + 1).coerceIn(1, 16)
        for (j in 1..count) {
            val t = j.toFloat() / count
            val s = 1f - t
            val p = a.position * (s * s * s) + c1 * (3 * s * s * t) + c2 * (3 * s * t * t) + b.position * (t * t * t)
            add(Sample(p, a.radius + (b.radius - a.radius) * t))
        }
    }
}

private fun roundSweep(points: List<Sample>) = Path().apply {
    for ((i, sample) in points.withIndex()) {
        addOval(Rect(sample.position, sample.radius), Path.Direction.Clockwise)
        if (i == 0) continue
        val previous = points[i - 1]
        val direction = (sample.position - previous.position).unit()
        val normal = Offset(-direction.y, direction.x)
        bridge(previous.position, sample.position, normal * previous.radius, normal * sample.radius)
    }
}

private fun Path.bridge(a: Offset, b: Offset, start: Offset, end: Offset) {
    moveTo(a.x - start.x, a.y - start.y)
    lineTo(b.x - end.x, b.y - end.y)
    lineTo(b.x + end.x, b.y + end.y)
    lineTo(a.x + start.x, a.y + start.y)
    close()
}

private fun sharpShape(points: List<Sample>, size: Float): Path {
    if (points.size == 1) return roundSweep(points)
    val center = Path2D.Float().apply {
        val first = points.first().position
        moveTo(first.x, first.y)
        for (sample in points.drop(1)) lineTo(sample.position.x, sample.position.y)
        if (first == points.last().position) closePath()
    }
    val outline = BasicStroke(size, BasicStroke.CAP_ROUND, BasicStroke.JOIN_MITER)
        .createStrokedShape(center).getPathIterator(null)
    return Path().apply {
        val p = FloatArray(6)
        while (!outline.isDone) {
            when (outline.currentSegment(p)) {
                PathIterator.SEG_MOVETO -> moveTo(p[0], p[1])
                PathIterator.SEG_LINETO -> lineTo(p[0], p[1])
                PathIterator.SEG_QUADTO -> quadraticTo(p[0], p[1], p[2], p[3])
                PathIterator.SEG_CUBICTO -> cubicTo(p[0], p[1], p[2], p[3], p[4], p[5])
                PathIterator.SEG_CLOSE -> close()
            }
            outline.next()
        }
    }
}

private fun chisel(points: List<Sample>, size: Float): Path {
    val angle = Math.toRadians(150.0)
    val u = Offset(cos(angle).toFloat(), sin(angle).toFloat()) * (size * 0.125f)
    val v = Offset(-sin(angle).toFloat(), cos(angle).toFloat()) * (size / 2)
    return Path().apply {
        for ((i, sample) in points.withIndex()) {
            val p = sample.position
            moveTo(p.x + u.x, p.y + u.y)
            for (j in 1..20) {
                val theta = j * Math.PI / 10
                val q = p + u * cos(theta).toFloat() + v * sin(theta).toFloat()
                lineTo(q.x, q.y)
            }
            close()
            if (i == 0) continue
            val a = points[i - 1].position
            val direction = (p - a).unit()
            val n = Offset(-direction.y, direction.x)
            val nu = n.x * u.x + n.y * u.y
            val nv = n.x * v.x + n.y * v.y
            val length = sqrt(nu * nu + nv * nv)
            if (length > 0f) {
                val support = (u * nu + v * nv) / length
                bridge(a, p, support, support)
            }
        }
    }
}

private fun dashed(points: List<Sample>, size: Float): Path = Path().apply {
    var untilNext = 0f
    for (i in 0 until points.lastIndex) {
        val start = points[i].position
        val delta = points[i + 1].position - start
        val distance = delta.getDistance()
        // Bound tessellation for unusually long lines with very small brushes.
        val gap = maxOf(size * 3f, distance / 10_000f)
        while (untilNext < distance) {
            val p = start + delta * (untilNext / distance)
            dashStamp(p, size, atan2(delta.y, delta.x))
            untilNext += gap
        }
        untilNext -= distance
    }
    if (points.size == 1) dashStamp(points.first().position, size, 0f)
}

private fun Path.dashStamp(p: Offset, size: Float, angle: Float) {
    // Rounded ends stay aligned with the travel direction, as in the stock dashed brush.
    val direction = Offset(cos(angle), sin(angle))
    val normal = Offset(-direction.y, direction.x)
    for (i in 0..16) {
        val theta = i * Math.PI / 8
        val c = cos(theta).toFloat()
        val q = p + direction * ((0.5f * c + if (c >= 0f) 0.5f else -0.5f) * size) +
            normal * (sin(theta).toFloat() * size / 2f)
        if (i == 0) moveTo(q.x, q.y) else lineTo(q.x, q.y)
    }
    close()
}
