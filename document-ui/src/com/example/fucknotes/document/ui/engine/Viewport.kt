package com.example.fucknotes.document.ui.engine

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.example.fucknotes.document.PageSetup

/** At 100 % a point is as large as on a desktop screen in Word: 96 to the inch. */
internal const val DP_PER_POINT = 4f / 3f

/** Where the pages are on the desk: scrolling and zoom. Pages are equal in size, so any of them is found at once. */
@Stable
internal class Viewport {
    var width by mutableIntStateOf(0)
        private set
    var height by mutableIntStateOf(0)
        private set
    var density by mutableFloatStateOf(1f)
        private set
    var zoom by mutableFloatStateOf(1f)
        private set
    var scrollX by mutableFloatStateOf(0f)
        private set
    var scrollY by mutableFloatStateOf(0f)
        private set
    private var sheet by mutableStateOf(Size(PageSetup.A4_WIDTH, PageSetup.A4_HEIGHT))
    private var pages by mutableIntStateOf(1)
    private var margin = 72f
    /** The first size decides the zoom, unless somebody chose one. */
    private var fitted = false

    /** Pixels for each point. */
    val scale: Float get() = zoom * DP_PER_POINT * density
    val gap: Float get() = GAP * density
    val pageWidth: Float get() = sheet.width * scale
    val pageHeight: Float get() = sheet.height * scale

    fun resize(width: Int, height: Int, density: Float) {
        this.width = width
        this.height = height
        this.density = density
        if (!fitted && width > 0) {
            fitted = true
            // On a phone the words fill the width; the paper's empty margins can be off the screen.
            val words = (sheet.width - margin * 2 + 24f) * DP_PER_POINT * density
            val whole = sheet.width * DP_PER_POINT * density + gap * 2
            zoom = when {
                whole <= width -> 1f
                sheet.width * DP_PER_POINT * density * 0.75f <= width -> (width - gap) / (sheet.width * DP_PER_POINT * density)
                else -> width / words
            }.coerceIn(MIN_ZOOM, MAX_ZOOM)
            scrollX = (pageWidth - width) / 2 + sideRoom
        }
        settle()
    }

    fun pages(count: Int, setup: PageSetup) {
        sheet = Size(setup.width, setup.height)
        margin = minOf(setup.marginLeft, setup.marginRight)
        pages = maxOf(count, 1)
        settle()
    }

    private val sideRoom: Float get() = if (pageWidth + gap * 2 > width) gap / 2 else 0f
    val contentHeight: Float get() = pages * (pageHeight + gap) + gap
    val maxScrollY: Float get() = maxOf(0f, contentHeight - height)
    val maxScrollX: Float get() = maxOf(0f, pageWidth + sideRoom * 2 - width)

    /** The left edge of every page on the screen. */
    val pageLeft: Float get() = if (maxScrollX <= 0f) (width - pageWidth) / 2 else sideRoom - scrollX
    fun pageTop(index: Int): Float = gap + index * (pageHeight + gap) - scrollY
    fun pageAt(y: Float): Int = ((y + scrollY - gap / 2) / (pageHeight + gap)).toInt().coerceIn(0, pages - 1)
    val visible: IntRange get() = if (height == 0) IntRange.EMPTY else pageAt(0f)..pageAt(height.toFloat())
    /** The page most of the window is on. */
    val current: Int get() = pageAt(height / 2f)

    fun toScreen(page: Int, x: Float, y: Float) = Offset(pageLeft + x * scale, pageTop(page) + y * scale)
    fun toScreen(page: Int, rect: Rect) = Rect(toScreen(page, rect.left, rect.top), toScreen(page, rect.right, rect.bottom))
    fun toPage(point: Offset): Pair<Int, Offset> {
        val page = pageAt(point.y)
        return page to Offset((point.x - pageLeft) / scale, (point.y - pageTop(page)) / scale)
    }

    /** Returns what could be used of it. */
    fun scrollBy(dx: Float, dy: Float): Offset {
        val x = scrollX
        val y = scrollY
        scrollX = (x + dx).coerceIn(0f, maxScrollX)
        scrollY = (y + dy).coerceIn(0f, maxScrollY)
        return Offset(scrollX - x, scrollY - y)
    }

    fun scrollToFraction(fraction: Float) { scrollY = (fraction * maxScrollY).coerceIn(0f, maxScrollY) }

    /** Zooms around a point of the screen, which stays over the same letter. */
    fun zoomTo(target: Float, around: Offset = Offset(width / 2f, height / 3f)) {
        fitted = true
        val next = target.coerceIn(MIN_ZOOM, MAX_ZOOM)
        if (next == zoom) return
        val (page, point) = toPage(around)
        zoom = next
        scrollY = gap + page * (pageHeight + gap) + point.y * scale - around.y
        scrollX = sideRoom + point.x * scale - around.x
        settle()
    }

    private fun settle() {
        scrollX = scrollX.coerceIn(0f, maxScrollX)
        scrollY = scrollY.coerceIn(0f, maxScrollY)
    }

    /** Scrolls as little as it takes to show [rect] of a page with some room around it. */
    fun reveal(page: Int, rect: Rect) {
        if (height == 0) return
        val r = toScreen(page, rect)
        val room = minOf(32f * density, height / 6f)
        val dy = when {
            r.height > height - room * 2 -> r.top - room
            r.top < room -> r.top - room
            r.bottom > height - room -> r.bottom - height + room
            else -> 0f
        }
        val dx = when {
            maxScrollX <= 0f -> 0f
            r.left < room / 2 -> r.left - room / 2
            r.right > width - room / 2 -> r.right - width + room / 2
            else -> 0f
        }
        scrollBy(dx, dy)
    }

    /** Puts a place of a page near the top, as after a jump to a heading. */
    fun jump(page: Int, y: Float) { scrollY = (gap + page * (pageHeight + gap) + y * scale - 24f * density).coerceIn(0f, maxScrollY) }

    companion object {
        const val MIN_ZOOM = 0.25f
        const val MAX_ZOOM = 5f
        private const val GAP = 16f
    }
}
