package com.example.fucknotes.desktop.ink

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.example.fucknotes.sync.MediaRef
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/** One report of the mouse, pen or finger, in pixels of the page area. */
internal data class InkPointer(
    val at: Offset,
    val millis: Long,
    /** Null when the device does not say how hard it is pressed, as a mouse never does. */
    val pressure: Float? = null,
    val shift: Boolean = false,
)

/** What the hand is in the middle of. Nothing in it is part of the note until the hand lets go. */
internal sealed interface Gesture {
    class Pan(var last: Offset) : Gesture
    class Write(val hand: Hand, var stroke: LiveStroke) : Gesture
    class Draw(val from: Offset, val points: List<Offset>, val color: Int, val size: Float) : Gesture
    class Erase(val last: Offset, val gone: Set<InkStroke>) : Gesture
    class Loop(val points: List<Offset>, val adding: Boolean) : Gesture
    class Move(val from: Offset, val by: Offset) : Gesture
    class Resize(val picture: MediaRef, val grip: Grip, val from: Offset, val start: Rect, val rect: Rect) : Gesture
    class CropEdge(val grip: Grip, val from: Offset, val start: Rect) : Gesture
    class Glow(val points: List<Offset>) : Gesture
}

/**
 * Turns what a hand does into places for the nib. A mouse reports whole pixels and no force, so its
 * path is evened out a little and it presses harder where it moves slowly, as a hand with a pen does.
 */
internal class Hand(first: InkPointer, val start: Offset, private val density: Float) {
    private val startMillis = first.millis
    private var last = first
    private var smooth = first.at
    private var speed = 0f
    private var force = SLOW

    fun next(pointer: InkPointer): Place {
        val seconds = (pointer.millis - startMillis) / 1000f
        if (pointer.pressure != null) return Place(pointer.at, seconds, pointer.pressure.coerceIn(0f, 1f)).also { last = pointer }
        val elapsed = (pointer.millis - last.millis).coerceAtLeast(1) / 1000f
        val step = hypot(pointer.at.x - last.at.x, pointer.at.y - last.at.y) / density
        val follow = 1 - exp(-elapsed / 0.045f)
        speed += (step / elapsed - speed) * follow
        force += (SLOW + (QUICK - SLOW) * (speed / FAST).coerceIn(0f, 1f) - force) * follow
        smooth += (pointer.at - smooth) * (1 - exp(-elapsed / 0.006f))
        last = pointer
        return Place(smooth, seconds, force)
    }

    /** The nib ends exactly where the pointer was let go. */
    fun end(pointer: InkPointer): Place = next(pointer).copy(at = pointer.at)

    data class Place(val at: Offset, val seconds: Float, val pressure: Float)

    companion object {
        // Ink's pen widens from a force of 0.8 on, by half its size at full force.
        const val SLOW = 0.89f
        const val QUICK = 0.79f
        const val EVEN = 0.84f
        /** Dp a second at which a line is at its thinnest. */
        private const val FAST = 1500f
    }
}

/** [to], brought onto the level, upright or diagonal through [from] when it is within a few degrees of it. */
internal fun straightened(from: Offset, to: Offset): Offset {
    val by = to - from
    val length = by.getDistance()
    if (length < 1f) return to
    val angle = atan2(by.y, by.x)
    val eighth = (angle / (PI / 4)).roundToInt() * (PI / 4).toFloat()
    if (abs(angle - eighth) > 5 * PI / 180) return to
    return from + Offset(cos(eighth), sin(eighth)) * length
}

/** The end of a shape drawn with Shift: a square, a circle, or a line at a round angle. */
internal fun regular(shape: InkShape, from: Offset, to: Offset): Offset {
    val by = to - from
    if (shape == InkShape.LINE || shape == InkShape.ARROW) {
        val step = PI / 12
        val angle = ((atan2(by.y, by.x) / step).roundToInt() * step).toFloat()
        return from + Offset(cos(angle), sin(angle)) * by.getDistance()
    }
    val side = max(abs(by.x), abs(by.y))
    return from + Offset(if (by.x < 0) -side else side, if (by.y < 0) -side else side)
}
