package com.example.fucknotes.desktop.ink

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.example.fucknotes.sync.MediaRef
import kotlin.math.hypot

/** The part of a selected picture a drag takes hold of, and the edges it carries. */
internal enum class Grip(val x: Int, val y: Int) {
    MOVE(0, 0),
    TOP_LEFT(-1, -1), TOP_RIGHT(1, -1), BOTTOM_LEFT(-1, 1), BOTTOM_RIGHT(1, 1),
    TOP(0, -1), BOTTOM(0, 1), LEFT(-1, 0), RIGHT(1, 0);

    val corner: Boolean get() = x != 0 && y != 0

    fun on(rect: Rect): Offset = Offset(
        if (x < 0) rect.left else if (x > 0) rect.right else rect.center.x,
        if (y < 0) rect.top else if (y > 0) rect.bottom else rect.center.y,
    )
}

/** The paper a picture lies on. A canvas note has one endless sheet; a notebook keeps pictures on a page. */
internal data class Sheet(val page: PageSpec, val notebook: Boolean, val pageCount: Int) {
    fun pageRect(index: Int): Rect? = if (!notebook) null else {
        val top = page.topOf(index)
        Rect(0f, top, page.width, top + page.height)
    }

    fun pageAt(y: Float): Int =
        if (!notebook) 0 else page.indexAt(y).coerceIn(0, (pageCount - 1).coerceAtLeast(0))
}

/** Where pictures go and how they change size. World units throughout, so zoom never matters. */
internal object PictureGeometry {
    /** Small enough for a sticker, large enough to take hold of again. */
    const val MIN_SIDE = 16f

    /** A picture that takes up a whole page is its background: a resting hand must not lift it. */
    private const val BACKGROUND_SHARE = 0.9f

    fun rectOf(image: MediaRef, sheet: Sheet): Rect {
        val top = (if (sheet.notebook) sheet.page.topOf(image.pageIndex ?: 0) else 0f) + image.y
        return Rect(image.x, top, image.x + image.width, top + image.height)
    }

    /** The picture laid on [rect], on the page that holds its middle. */
    fun laidOn(image: MediaRef, rect: Rect, sheet: Sheet): MediaRef {
        val index = sheet.pageAt(rect.center.y)
        val kept = keepOnPage(rect, sheet)
        return image.copy(
            pageIndex = index, x = kept.left,
            y = kept.top - (if (sheet.notebook) sheet.page.topOf(index) else 0f),
            width = kept.width, height = kept.height,
        )
    }

    /** Slides [rect] onto the page under its middle, shrinking it only when it cannot fit at all. */
    fun keepOnPage(rect: Rect, sheet: Sheet): Rect {
        val page = sheet.pageRect(sheet.pageAt(rect.center.y)) ?: return rect
        val scale = minOf(1f, page.width / rect.width, page.height / rect.height)
        val w = rect.width * scale
        val h = rect.height * scale
        val left = (rect.center.x - w / 2).coerceIn(page.left, maxOf(page.left, page.right - w))
        val top = (rect.center.y - h / 2).coerceIn(page.top, maxOf(page.top, page.bottom - h))
        return Rect(left, top, left + w, top + h)
    }

    /**
     * [start] with the edges under [grip] moved by the drag. A corner keeps the shape unless
     * [free]; a side stretches. The opposite corner or side never moves.
     */
    fun resize(start: Rect, grip: Grip, dx: Float, dy: Float, limits: Rect?, free: Boolean = false, minSide: Float = MIN_SIDE): Rect {
        if (grip == Grip.MOVE) return start.translate(dx, dy)
        if (grip.corner && !free) {
            val w = start.width
            val h = start.height
            // The drag measured along the diagonal, so neither axis alone decides the size.
            val wanted = ((w + grip.x * dx) * w + (h + grip.y * dy) * h) / (w * w + h * h)
            val smallest = minOf(1f, minSide / minOf(w, h))
            val largest = if (limits == null) Float.MAX_VALUE else minOf(
                (if (grip.x < 0) start.right - limits.left else limits.right - start.left) / w,
                (if (grip.y < 0) start.bottom - limits.top else limits.bottom - start.top) / h,
            )
            val scale = wanted.coerceIn(smallest, maxOf(smallest, largest))
            val left = if (grip.x < 0) start.right - w * scale else start.left
            val top = if (grip.y < 0) start.bottom - h * scale else start.top
            return Rect(left, top, left + w * scale, top + h * scale)
        }
        var left = start.left; var top = start.top; var right = start.right; var bottom = start.bottom
        if (grip.x < 0) left = minOf(maxOf(left + dx, limits?.left ?: -Float.MAX_VALUE), right - minSide)
        if (grip.x > 0) right = maxOf(minOf(right + dx, limits?.right ?: Float.MAX_VALUE), left + minSide)
        if (grip.y < 0) top = minOf(maxOf(top + dy, limits?.top ?: -Float.MAX_VALUE), bottom - minSide)
        if (grip.y > 0) bottom = maxOf(minOf(bottom + dy, limits?.bottom ?: Float.MAX_VALUE), top + minSide)
        return Rect(left, top, right, bottom)
    }

    /** As large as the page takes it, in its own shape. */
    fun fitted(rect: Rect, sheet: Sheet): Rect {
        val page = sheet.pageRect(sheet.pageAt(rect.center.y)) ?: return rect
        val scale = minOf(page.width / rect.width, page.height / rect.height)
        return keepOnPage(around(Offset(page.center.x, rect.center.y), rect.width * scale, rect.height * scale), sheet)
    }

    /** A quarter turn about the middle. */
    fun turned(rect: Rect, sheet: Sheet): Rect = keepOnPage(around(rect.center, rect.height, rect.width), sheet)

    /** The part of [rect] that [crop], in fractions of it, keeps. */
    fun cropped(rect: Rect, crop: Rect): Rect = Rect(
        rect.left + crop.left * rect.width, rect.top + crop.top * rect.height,
        rect.left + crop.right * rect.width, rect.top + crop.bottom * rect.height,
    )

    /**
     * A picture as it first lands: a comfortable part of [room] around [centre], never enlarged,
     * so there is page left around it. It also fits in [view], what is on screen, so that all its
     * handles can be reached.
     */
    fun landing(width: Int, height: Int, centre: Offset, room: Rect, sheet: Sheet, view: Rect? = null): Rect {
        val w = width.coerceAtLeast(1).toFloat()
        val h = height.coerceAtLeast(1).toFloat()
        val seen = if (view == null) 1f else minOf(view.width * 0.6f / w, view.height * 0.5f / h)
        val scale = minOf(minOf(room.width * 0.6f / w, room.height * 0.45f / h), seen, 1f)
        return keepOnPage(around(centre, maxOf(w * scale, 1f), maxOf(h * scale, 1f)), sheet)
    }

    /** The picture under a point, topmost first; page backgrounds are not lifted this way. */
    fun pick(images: List<MediaRef>, at: Offset, sheet: Sheet): MediaRef? = images.lastOrNull { image ->
        image.pageIndex != null && image.width > 0f && image.height > 0f && !isBackground(image, sheet) &&
            rectOf(image, sheet).contains(at)
    }

    fun isBackground(image: MediaRef, sheet: Sheet): Boolean = sheet.notebook &&
        image.width * image.height >= sheet.page.width * sheet.page.height * BACKGROUND_SHARE

    /** Side handles only where there is room between the corners. */
    fun grips(screen: Rect, roomPx: Float): List<Grip> = Grip.entries.filter {
        when {
            it == Grip.MOVE -> false
            it.corner -> true
            it.x == 0 -> screen.width >= roomPx
            else -> screen.height >= roomPx
        }
    }

    /**
     * What a touch at [point] takes hold of, all in pixels: the nearest handle within [reachPx],
     * else the picture itself, else nothing. Inside a small picture the handles give way, so its
     * middle can always be dragged.
     */
    fun gripAt(point: Offset, screen: Rect, reachPx: Float, sideRoomPx: Float): Grip? {
        val inside = screen.contains(point)
        val reach = if (inside) minOf(reachPx, minOf(screen.width, screen.height) / 3f) else reachPx
        return grips(screen, sideRoomPx)
            .map { grip -> grip to grip.on(screen).let { hypot(it.x - point.x, it.y - point.y) } }
            .filter { it.second <= reach }
            .minByOrNull { it.second }?.first
            ?: Grip.MOVE.takeIf { inside }
    }

    private fun around(centre: Offset, w: Float, h: Float) =
        Rect(centre.x - w / 2, centre.y - h / 2, centre.x + w / 2, centre.y + h / 2)
}
