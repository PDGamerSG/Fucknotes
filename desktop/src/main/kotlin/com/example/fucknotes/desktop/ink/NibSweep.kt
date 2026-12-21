package com.example.fucknotes.desktop.ink

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** How far, in points, a drawn edge may be from the true one: under half a pixel at the closest zoom. */
private const val FLATNESS = 0.03f

/** Leaves out the steps a straight run between their neighbours already covers. */
internal fun NibPath.simplified(from: Int = 0, until: Int = size): NibPath {
    val out = NibPath((until - from).coerceAtLeast(4) / 2)
    if (until <= from) return out
    out.add(x[from], y[from], r[from])
    var start = from
    var i = from + 2
    while (i < until) {
        // The window stays short so a long gentle curve cannot make this quadratic.
        var fits = i - start <= 24
        if (fits) {
            val dx = x[i] - x[start]
            val dy = y[i] - y[start]
            val length = hypot(dx, dy)
            for (k in start + 1 until i) {
                val px = x[k] - x[start]
                val py = y[k] - y[start]
                val t = if (length > 0.0001f) ((px * dx + py * dy) / (length * length)) else 0f
                if (t < 0f || t > 1f || hypot(px - t * dx, py - t * dy) > FLATNESS ||
                    abs(r[start] + (r[i] - r[start]) * t - r[k]) > FLATNESS) { fits = false; break }
            }
        }
        if (!fits) {
            start = i - 1
            out.add(x[start], y[start], r[start])
        }
        i++
    }
    if (until - from > 1) out.add(x[until - 1], y[until - 1], r[until - 1])
    return out
}

/**
 * The area a round nib covers, as one closed outline: down the left side, around the end and back
 * up the right. It is a fifth of the work of a circle and a bar for every step, for the same shape.
 */
internal fun Contours.roundSweep(path: NibPath) {
    val n = path.size
    if (n == 0) return
    val x = path.x
    val y = path.y
    val r = path.r
    var moved = hypot(x[n - 1] - x[0], y[n - 1] - y[0]) > 0.0001f
    var k = 1
    while (!moved && k < n) { moved = hypot(x[k] - x[0], y[k] - y[0]) > 0.0001f; k++ }
    if (!moved) {
        var radius = 0f
        for (i in 0 until n) radius = maxOf(radius, r[i])
        point(x[0] + radius, y[0])
        arc(x[0], y[0], radius, 1f, 0f, (2 * PI).toFloat(), ::point)
        close()
        return
    }
    /** One side of the stroke from step [a] to the end [b], then the cap around [b]. */
    fun side(a: Int, b: Int) {
        val dir = if (b > a) 1 else -1
        var i = a
        var nx = 0f
        var ny = 0f
        var started = false
        while (i != b) {
            var j = i + dir
            var dx = x[j] - x[i]
            var dy = y[j] - y[i]
            var length = hypot(dx, dy)
            while (length <= 0.0001f && j != b) {
                j += dir
                dx = x[j] - x[i]; dy = y[j] - y[i]; length = hypot(dx, dy)
            }
            if (length <= 0.0001f) break
            // The edge of two circles leans when their sizes differ.
            val lean = ((r[i] - r[j]) / length).coerceIn(-0.99f, 0.99f)
            val flat = sqrt(1 - lean * lean)
            val ux = dx / length
            val uy = dy / length
            val mx = uy * flat + ux * lean
            val my = -ux * flat + uy * lean
            if (started) {
                val cross = nx * my - ny * mx
                val dot = nx * mx + ny * my
                if (cross > 0f) arc(x[i], y[i], r[i], nx, ny, atan2(cross, dot), ::point)
                // The inside of a turn goes through the middle, so the outline never loops back out of the ink.
                else if (dot < 0.97f) point(x[i], y[i])
            }
            point(x[i] + mx * r[i], y[i] + my * r[i])
            point(x[j] + mx * r[j], y[j] + my * r[j])
            nx = mx
            ny = my
            started = true
            i = j
        }
        // Around the tip, to where the other side starts.
        var back = b - dir
        while (back != a && hypot(x[back] - x[b], y[back] - y[b]) <= 0.0001f) back -= dir
        val dx = x[back] - x[b]
        val dy = y[back] - y[b]
        val length = hypot(dx, dy).coerceAtLeast(0.0001f)
        val lean = ((r[b] - r[back]) / length).coerceIn(-0.99f, 0.99f)
        val flat = sqrt(1 - lean * lean)
        val mx = dy / length * flat + dx / length * lean
        val my = -dx / length * flat + dy / length * lean
        var turn = atan2(nx * my - ny * mx, nx * mx + ny * my)
        if (turn < 0f) turn += (2 * PI).toFloat()
        arc(x[b], y[b], r[b], nx, ny, turn, ::point)
    }
    side(0, n - 1)
    side(n - 1, 0)
    close()
}

private inline fun arc(cx: Float, cy: Float, r: Float, nx: Float, ny: Float, turn: Float, point: (Float, Float) -> Unit) {
    if (r <= 0f) return
    val step = 2f * acos((1f - FLATNESS / r).coerceIn(0.5f, 0.9999f))
    val count = ceil(turn / step).toInt()
    for (i in 1 until count) {
        val a = turn * i / count
        val c = cos(a)
        val s = sin(a)
        point(cx + (nx * c - ny * s) * r, cy + (nx * s + ny * c) * r)
    }
}

/** The area a flat nib of a fixed shape covers: one convex piece for each straight run. */
internal fun Contours.tipSweep(path: NibPath, tip: Pair<FloatArray, FloatArray>) {
    val (tipX, tipY) = tip
    val corners = tipX.size
    fun stamp(px: Float, py: Float) {
        for (i in 0 until corners) point(px + tipX[i], py + tipY[i])
        close()
    }
    if (path.size == 1) stamp(path.x[0], path.y[0])
    for (i in 1 until path.size) {
        val ax = path.x[i - 1]
        val ay = path.y[i - 1]
        val bx = path.x[i]
        val by = path.y[i]
        val nx = -(by - ay)
        val ny = bx - ax
        if (nx == 0f && ny == 0f) { if (path.size == 2) stamp(ax, ay); continue }
        var most = 0
        var least = 0
        for (k in 1 until corners) {
            val reach = tipX[k] * nx + tipY[k] * ny
            if (reach > tipX[most] * nx + tipY[most] * ny) most = k
            if (reach < tipX[least] * nx + tipY[least] * ny) least = k
        }
        // The corners run clockwise on screen: from the least to the most reaching one is the front.
        var k = least
        point(ax + tipX[k], ay + tipY[k])
        while (true) {
            point(bx + tipX[k], by + tipY[k])
            if (k == most) break
            k = (k + 1) % corners
        }
        while (true) {
            point(ax + tipX[k], ay + tipY[k])
            if (k == least) break
            k = (k + 1) % corners
        }
        close()
    }
}
