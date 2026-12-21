package com.example.fucknotes.desktop.ink

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntSize
import com.example.fucknotes.desktop.ReaderZoom
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * What part of the note the window shows. It is kept as one point of the page and where on screen
 * that point is, so whatever changes the zoom, a pinch, a button or the window's own size, the
 * page stays put under the pointer.
 */
internal class InkCamera(val zoom: ReaderZoom, private val note: () -> InkState) {
    var viewport by mutableStateOf(IntSize.Zero)
        private set
    var density by mutableStateOf(1f)
        private set

    /** Room the tool bar takes over the first page, in pixels. */
    var topRoom by mutableStateOf(0f)

    private var world: Offset? = null
    private var screen = Offset.Zero
    private var moves by mutableIntStateOf(0)

    /** Pixels for one unit of the page at a zoom of one. */
    private val fit: Float get() = ((viewport.width - SIDES * density).coerceAtLeast(100f) / note().spec.width).coerceAtMost(1.25f * density)
    val scale: Float get() = fit * zoom.value

    fun resize(size: IntSize, density: Float) {
        if (size == viewport && density == this.density) return
        if (viewport != IntSize.Zero) pin(Offset(viewport.width / 2f, viewport.height / 2f))
        viewport = size
        this.density = density
    }

    /** The page point in the corner of the window, on a whole pixel so that the page's squares of ink stay sharp. */
    val origin: Offset get() {
        moves
        val scale = scale
        val state = note()
        val start = world?.let { it - screen / scale } ?: Offset(if (state.notebook) 0f else -24f * density / scale, -topRoom / scale)
        val at = if (state.notebook) kept(start, state, scale) else start
        return Offset((at.x * scale).roundToInt() / scale, (at.y * scale).roundToInt() / scale)
    }

    private fun kept(at: Offset, state: InkState, scale: Float): Offset {
        val width = viewport.width / scale
        val height = viewport.height / scale
        val side = 12 * density / scale
        val x = if (width >= state.spec.width) (state.spec.width - width) / 2
            else at.x.coerceIn(-side, state.spec.width + side - width)
        val top = -topRoom / scale
        return Offset(x, at.y.coerceIn(top, maxOf(top, state.bounds.bottom + BELOW * density / scale - height)))
    }

    val view: Rect get() = Rect(origin, Size(viewport.width / scale, viewport.height / scale))
    fun toPage(point: Offset): Offset = origin + point / scale
    fun toScreen(point: Offset): Offset = (point - origin) * scale
    fun toScreen(rect: Rect): Rect = Rect(toScreen(rect.topLeft), rect.size * scale)

    /** Holds on to what is at [point] now; the next change of the zoom happens around it. */
    fun pin(point: Offset) {
        world = toPage(point)
        screen = point
    }

    fun moveBy(pixels: Offset) {
        val middle = Offset(viewport.width / 2f, viewport.height / 2f)
        world = toPage(middle) - pixels / scale
        screen = middle
        moves++
    }

    fun zoomAt(point: Offset, factor: Float) {
        pin(point)
        zoom.change(factor)
        moves++
    }

    fun moveTo(origin: Offset) {
        world = origin
        screen = Offset.Zero
        moves++
    }

    /** The page in the middle of the window. */
    val page: Int get() = note().sheet.pageAt(view.center.y)

    fun showPage(index: Int) {
        val gap = if (index == 0) topRoom else minOf(topRoom, 20 * density)
        moveTo(Offset(origin.x, note().spec.topOf(index) - gap / scale))
    }

    /** Brings [area] into the window with the smallest move that does it. */
    fun reveal(area: Rect) {
        val seen = view
        val room = topRoom / scale
        val dx = if (area.left < seen.left) area.left - seen.left else if (area.right > seen.right) minOf(area.right - seen.right, area.left - seen.left) else 0f
        val dy = if (area.top < seen.top + room) area.top - seen.top - room
            else if (area.bottom > seen.bottom) minOf(area.bottom - seen.bottom, area.top - seen.top - room) else 0f
        if (dx != 0f || dy != 0f) moveTo(seen.topLeft + Offset(dx, dy))
    }

    val firstPage: Int get() = floor(view.top / note().spec.height).toInt().coerceAtLeast(0)

    private companion object {
        /** Free width beside a page at a zoom of one, and room below the last page, in dp. */
        const val SIDES = 58f
        const val BELOW = 70f
    }
}
