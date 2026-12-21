package com.example.fucknotes.document.ui.engine

import androidx.compose.ui.geometry.Offset
import com.example.fucknotes.document.ImageBlock
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** The nine grips of a selected picture. [x] and [y] say which side it pulls: -1, 0 or 1. */
internal enum class Grip(val x: Int, val y: Int) {
    TOP_LEFT(-1, -1), TOP(0, -1), TOP_RIGHT(1, -1), RIGHT(1, 0), BOTTOM_RIGHT(1, 1), BOTTOM(0, 1), BOTTOM_LEFT(-1, 1), LEFT(-1, 0), ROTATE(0, 0),
}

/** A selected picture on the screen, in pixels: its middle, its size before turning, and its angle. */
internal class PictureFrame(val block: ImageBlock, val page: Int, val center: Offset, val width: Float, val height: Float, private val density: Float) {
    private val angle = Math.toRadians(block.rotation.toDouble())

    /** From the picture's own directions to the screen's. */
    fun turned(x: Float, y: Float) = Offset(center.x + (x * cos(angle) - y * sin(angle)).toFloat(), center.y + (x * sin(angle) + y * cos(angle)).toFloat())
    private fun straight(p: Offset): Offset {
        val d = p - center
        return Offset((d.x * cos(angle) + d.y * sin(angle)).toFloat(), (-d.x * sin(angle) + d.y * cos(angle)).toFloat())
    }

    fun place(grip: Grip): Offset = if (grip == Grip.ROTATE) turned(0f, -height / 2 - ROTATE_AWAY * density) else turned(grip.x * width / 2, grip.y * height / 2)

    fun gripAt(point: Offset, reach: Float): Grip? {
        // On a small picture the corners win over the sides, which have no room left.
        val small = minOf(width, height) < reach * 3
        return Grip.entries.filter { !small || it == Grip.ROTATE || it.x != 0 && it.y != 0 }.map { it to (place(it) - point).getDistance() }.filter { it.second <= reach }.minByOrNull { it.second }?.first
    }

    fun contains(point: Offset): Boolean = straight(point).let { abs(it.x) <= width / 2 && abs(it.y) <= height / 2 }

    /** The picture with [grip] pulled to [point]. Corners keep its shape, sides stretch it. [scale] is pixels to the point. */
    fun pulled(grip: Grip, point: Offset, scale: Float, widest: Float, free: Boolean): ImageBlock {
        if (grip == Grip.ROTATE) {
            val d = point - center
            var degrees = Math.toDegrees(atan2(d.x.toDouble(), -d.y.toDouble())).toFloat()
            // It catches at right angles, and stays free with the key held.
            val near = (degrees / 45f).roundToInt() * 45f
            if (!free && abs(degrees - near) < 4f) degrees = near
            return block.copy(rotation = degrees.mod(360f))
        }
        val at = straight(point)
        // The opposite side stays where it is, so the pull is measured from there.
        val wide = if (grip.x == 0) width else (at.x * grip.x + width / 2)
        val high = if (grip.y == 0) height else (at.y * grip.y + height / 2)
        if (grip.x != 0 && grip.y != 0 && !free) {
            val factor = (hypot(maxOf(wide, 1f), maxOf(high, 1f)) / hypot(width, height)).coerceIn(MIN * scale / minOf(width, height), widest * scale / width)
            return block.copy(width = width * factor / scale, height = height * factor / scale)
        }
        return block.copy(width = (wide / scale).coerceIn(MIN, widest), height = (high / scale).coerceIn(MIN, widest * 3))
    }

    companion object {
        const val ROTATE_AWAY = 24f
        private const val MIN = 12f
    }
}

internal fun Editing.pictureFrame(): PictureFrame? {
    val image = selectedImage ?: return null
    val (page, placed) = geometry?.placedObject(image.id) ?: return null
    if (placed !is PlacedImage) return null
    return PictureFrame(image, page, view.toScreen(page, placed.x + placed.width / 2, placed.y + placed.height / 2), placed.shownWidth * view.scale, placed.shownHeight * view.scale, view.density)
}
