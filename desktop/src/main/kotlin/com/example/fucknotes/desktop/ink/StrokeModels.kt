package com.example.fucknotes.desktop.ink

import com.example.fucknotes.desktop.InkBatch
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min

/** Where a nib is at each step of a stroke, and how wide it is there. */
internal class NibPath(capacity: Int = 64) {
    var x = FloatArray(capacity); private set
    var y = FloatArray(capacity); private set
    var r = FloatArray(capacity); private set
    var size = 0
        private set

    fun add(px: Float, py: Float, radius: Float = 0f) {
        if (size == x.size) {
            x = x.copyOf(size * 2)
            y = y.copyOf(size * 2)
            r = r.copyOf(size * 2)
        }
        x[size] = px
        y[size] = py
        r[size++] = radius
    }

    fun truncate(length: Int) { size = min(size, length) }
}

/**
 * The input model Ink gives the pen: the nib hangs on a damped spring behind the stylus. It takes
 * the tremble out of a hand, and of a mouse, without moving corners. The tablet smooths a stroke
 * this way each time it opens the note, so the desktop has to do the same to show the same line.
 */
internal class SpringModel(private val stop: Float) {
    val path = NibPath()

    /** What each step was made at: [STATE] numbers a step. */
    var state = FloatArray(64 * STATE)
        private set

    private var px = 0f
    private var py = 0f
    private var vx = 0f
    private var vy = 0f
    private var ax = 0f
    private var ay = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var lastTime = 0f

    // The latest inputs. The nib trails the stylus, so its force is the one the stylus had here.
    private val recent = Array(RECENT) { FloatArray(3) }
    private var inputs = 0
    private var beside = 0

    fun add(x: Float, y: Float, seconds: Float, force: Float) {
        recent[inputs++ % RECENT].let { it[0] = x; it[1] = y; it[2] = force }
        if (path.size == 0) {
            px = x
            py = y
            keep(seconds)
        } else {
            val span = (seconds - lastTime).coerceAtLeast(0f)
            // A long pause leaves the nib at rest on the stylus; more steps would all be that point.
            val steps = ceil(span * RATE).toInt().coerceIn(1, MAX_STEPS)
            val dt = min(span, MAX_STEPS / RATE) / steps
            for (i in 1..steps) {
                val part = i.toFloat() / steps
                step(lastX + (x - lastX) * part, lastY + (y - lastY) * part, dt)
                keep(lastTime + span * part)
            }
        }
        lastX = x
        lastY = y
        lastTime = seconds
    }

    /** Lets the nib catch up with the stylus, as it does when the pen lifts. */
    fun finish() {
        var dt = 1 / RATE
        var now = lastTime
        repeat(END_STEPS) {
            val fromX = px
            val fromY = py
            val speedX = vx
            val speedY = vy
            step(lastX, lastY, dt)
            if (hypot(px - fromX, py - fromY) < stop) return
            // Past the stylus: go back and take a shorter step.
            if ((lastX - px) * (px - fromX) + (lastY - py) * (py - fromY) < 0f) {
                px = fromX; py = fromY; vx = speedX; vy = speedY
                dt /= 2
                return@repeat
            }
            now += dt
            keep(now)
            if (hypot(px - lastX, py - lastY) < stop) return
        }
    }

    /** Runs [block] on the finished stroke, then goes on as if the pen had not lifted. */
    inline fun <T> asFinished(block: () -> T): T {
        val size = path.size
        val x = px; val y = py; val sx = vx; val sy = vy; val near = beside
        finish()
        return try { block() } finally {
            path.truncate(size)
            px = x; py = y; vx = sx; vy = sy; beside = near
        }
    }

    private fun step(anchorX: Float, anchorY: Float, dt: Float) {
        ax = (anchorX - px) / SPRING - DRAG * vx
        ay = (anchorY - py) / SPRING - DRAG * vy
        vx += dt * ax
        vy += dt * ay
        px += dt * vx
        py += dt * vy
    }

    private fun forceHere(): Float {
        beside = beside.coerceAtLeast(inputs - RECENT)
        var nearest = Float.MAX_VALUE
        var force = recent[(inputs - 1) % RECENT][2]
        for (i in beside until inputs - 1) {
            val a = recent[i % RECENT]
            val b = recent[(i + 1) % RECENT]
            val dx = b[0] - a[0]
            val dy = b[1] - a[1]
            val length = dx * dx + dy * dy
            val t = if (length > 0f) (((px - a[0]) * dx + (py - a[1]) * dy) / length).coerceIn(0f, 1f) else 0f
            val distance = hypot(a[0] + dx * t - px, a[1] + dy * t - py)
            if (distance <= nearest) {
                nearest = distance
                force = a[2] + (b[2] - a[2]) * t
                beside = i
            }
        }
        return force
    }

    private fun keep(seconds: Float) {
        val force = forceHere()
        val i = path.size * STATE
        path.add(px, py)
        if (i + STATE > state.size) state = state.copyOf(state.size * 2)
        state[i] = seconds
        state[i + 1] = force
        state[i + 2] = vx
        state[i + 3] = vy
        state[i + 4] = ax
        state[i + 5] = ay
    }

    companion object {
        /** Time, force, speed across and down, acceleration across and down. */
        const val STATE = 6

        // The constants of Ink's stroke modeller.
        private const val SPRING = 11f / 32400f
        private const val DRAG = 72f
        private const val RATE = 180f
        private const val MAX_STEPS = 40
        private const val END_STEPS = 20
        private const val RECENT = 10
    }
}

/** Ink's model for the other brushes: every place is the average of the last and next ten milliseconds. */
internal fun slidingWindow(batch: InkBatch): NibPath {
    val n = batch.x.size
    val out = NibPath(n * 2)
    if (n == 0) return out
    val t = batch.seconds
    val first = t[0]
    val last = t[n - 1]
    var low = 0
    // Integral of a coordinate over the straight pieces between inputs, from a to b.
    fun average(a: Float, b: Float): Pair<Float, Float> {
        while (low < n - 2 && t[low + 1] <= a) low++
        var i = low
        var sx = 0.0
        var sy = 0.0
        var covered = 0.0
        while (i < n - 1 && t[i] < b) {
            val span = t[i + 1] - t[i]
            val from = maxOf(a, t[i])
            val to = min(b, t[i + 1])
            if (span > 0f && to > from) {
                val mid = ((from + to) / 2 - t[i]) / span
                val w = (to - from).toDouble()
                sx += w * (batch.x[i] + (batch.x[i + 1] - batch.x[i]) * mid)
                sy += w * (batch.y[i] + (batch.y[i + 1] - batch.y[i]) * mid)
                covered += w
            }
            i++
        }
        return if (covered <= 0.0) batch.x[low] to batch.y[low] else (sx / covered).toFloat() to (sy / covered).toFloat()
    }
    out.add(batch.x[0], batch.y[0])
    for (i in 1 until n) {
        val span = t[i] - t[i - 1]
        if (span <= 0f) continue
        val steps = ceil(span * 180f).toInt().coerceIn(1, 40)
        for (s in 1..steps) {
            val at = t[i - 1] + span * s / steps
            val half = minOf(0.01f, at - first, last - at)
            if (half <= 0f) out.add(batch.x[n - 1], batch.y[n - 1]) else {
                val (x, y) = average(at - half, at + half)
                out.add(x, y)
            }
        }
    }
    return out
}

/**
 * The nib of Ink's pressure pen. It is wider with force, on the way down and around quick
 * anticlockwise loops, each easing in over a few milliseconds, and it thins as it lifts.
 */
internal class PenNib(private val size: Float, private val stylus: Boolean, private val unitCm: Float) {
    private var done = 0
    private var full = FloatArray(64)
    private var thinned = 0
    private val eased = FloatArray(3)
    private val target = FloatArray(3)

    /** Every step before this one has its last width, however the stroke goes on. */
    val finished: Int get() = minOf(thinned, done)

    /** Sets the width at every step, as if the pen lifted at the last. Steps before [settled] are there to stay. */
    fun shape(path: NibPath, state: FloatArray, settled: Int = path.size) {
        val saved = eased.copyOf()
        // Both what was thinned for a pen that has not lifted yet and what is new needs its width.
        val stale = finished
        for (i in done until path.size) {
            if (i == settled) eased.copyInto(saved)
            if (i >= full.size) full = full.copyOf(full.size * 2)
            full[i] = size / 2f * width(state, i)
        }
        if (settled < path.size) saved.copyInto(eased)
        done = settled
        for (i in stale until path.size) path.r[i] = full[i]
        var remaining = 0f
        val taper = size * 3f
        thinned = 0
        for (i in path.size - 1 downTo 0) {
            if (i < path.size - 1) remaining += hypot(path.x[i + 1] - path.x[i], path.y[i + 1] - path.y[i])
            if (remaining >= taper) { thinned = i; break }
            path.r[i] *= 0.75f + 0.25f * remaining / taper
        }
    }

    private fun width(state: FloatArray, i: Int): Float {
        val at = i * SpringModel.STATE
        val vx = state[at + 2]
        val vy = state[at + 3]
        val speed = hypot(vx, vy)
        target[0] = if (stylus) ((state[at + 1] - 0.8f) / 0.2f).coerceIn(0f, 1f) else 0f
        target[1] = if (speed > 0f) ((vy / speed - 0.45f) / 0.2f).coerceIn(0f, 1f) else 0f
        val turning = if (speed > 0f) (vx * state[at + 5] - vy * state[at + 4]) / speed * unitCm else 0f
        target[2] = ((turning + 80f) / -150f).coerceIn(0f, 1f)
        if (i == 0) target.copyInto(eased) else {
            val elapsed = state[at] - state[at - SpringModel.STATE]
            for (k in 0..2) eased[k] = target[k] + (eased[k] - target[k]) * exp(-elapsed / EASING[k])
        }
        return ((1f + 0.5f * eased[0]) * (1f + 0.17f * eased[1]) * (1f + 0.25f * eased[2])).coerceAtMost(2f)
    }

    private companion object { val EASING = floatArrayOf(0.03f, 0.025f, 0.025f) }
}
