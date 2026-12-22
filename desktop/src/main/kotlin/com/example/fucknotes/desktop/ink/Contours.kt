package com.example.fucknotes.desktop.ink

import androidx.compose.ui.geometry.Rect
import org.jetbrains.skia.Path
import org.jetbrains.skia.PathBuilder

/** Closed outlines as plain numbers. They are built off the main thread and handed to Skia in one call each. */
internal class Contours {
    private var points = FloatArray(256)
    private var size = 0
    private var ends = IntArray(8)
    private var count = 0
    private var left = Float.POSITIVE_INFINITY
    private var top = Float.POSITIVE_INFINITY
    private var right = Float.NEGATIVE_INFINITY
    private var bottom = Float.NEGATIVE_INFINITY

    val bounds: Rect get() = if (size == 0) Rect.Zero else Rect(left, top, right, bottom)

    fun point(x: Float, y: Float) {
        if (size + 2 > points.size) points = points.copyOf(points.size * 2)
        points[size++] = x
        points[size++] = y
        if (x < left) left = x
        if (x > right) right = x
        if (y < top) top = y
        if (y > bottom) bottom = y
    }

    fun close() {
        if (count == ends.size) ends = ends.copyOf(count * 2)
        ends[count++] = size
    }

    fun toPath(): Path = PathBuilder().use { builder ->
        var from = 0
        for (i in 0 until count) {
            builder.addPoly(points.copyOfRange(from, ends[i]), true)
            from = ends[i]
        }
        builder.detach()
    }
}
