package com.example.fucknotes.ui.editor.ink

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.unit.dp
import com.example.fucknotes.data.db.AttachmentEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The picture being moved, resized or cropped.
 *
 * The ink surface offers it every touch first ([handle]) and carries on with its own tools when
 * the touch is not the picture's. While a drag lasts only [selected] changes; the note is told
 * once, when the hand lifts, so one drag is one undo step and one write.
 */
internal class PictureEditState {
    /** The selected picture as it looks right now, mid-drag included. */
    var selected: AttachmentEntity? by mutableStateOf(null)
        private set

    /** The part being kept while cropping, in fractions of the picture; null when not cropping. */
    var crop: Rect? by mutableStateOf(null)
        private set

    /** A hand is on the picture. */
    var dragging: Boolean by mutableStateOf(false)
        private set

    /** The picture's file is being rewritten; it holds still until that is done. */
    var working: Boolean by mutableStateOf(false)

    val active: Boolean get() = selected != null

    var onChange: (before: AttachmentEntity, after: AttachmentEntity) -> Unit = { _, _ -> }

    private var owner: PointerId? = null
    private var grip: Grip? = null
    private var original: AttachmentEntity? = null
    private var startRect = Rect.Zero
    private var startCrop = Rect.Zero
    private var grabbedAt = Offset.Zero
    private var moved = false
    private var pinched = false

    private var hold: Job? = null
    private var holdId: PointerId? = null
    private var tapId: PointerId? = null
    private var pressedAt = Offset.Zero
    private var penSeenMs = -PEN_QUIET_MS

    fun select(image: AttachmentEntity) {
        release()
        crop = null
        working = false
        selected = image
    }

    fun clear() {
        release()
        crop = null
        working = false
        selected = null
    }

    /** One step out: from cropping to the picture, from the picture to the page. */
    fun stepBack() { if (crop != null) crop = null else clear() }

    fun startCrop() { crop = Rect(0f, 0f, 1f, 1f) }

    /** Follows the stored picture: an undo, a page move or a removal can change it from outside. */
    fun sync(images: List<AttachmentEntity>) {
        val current = selected ?: return
        if (dragging) return
        val stored = images.firstOrNull { it.id == current.id }
        if (stored == null || stored.pageIndex == null) clear()
        else if (stored != current) {
            if (stored.path != current.path) crop = null
            selected = stored
        }
    }

    /** Takes the touches that belong to the picture. False hands the event to the page's own tools. */
    fun handle(
        event: PointerEvent, camera: InkCamera, sheet: Sheet, images: () -> List<AttachmentEntity>,
        /** Fingers move the page, so a finger held still on a picture can mean the picture. */
        fingerSelects: Boolean,
        scope: CoroutineScope, holdMs: Long, slopPx: Float, onLifted: () -> Unit,
    ): Boolean {
        if (event.changes.any { it.type == PointerType.Stylus }) penSeenMs = SystemClock.uptimeMillis()
        val pressed = event.changes.filter { it.pressed }

        owner?.let { id ->
            val change = event.changes.firstOrNull { it.id == id }
            // Some tablets report the palm and the pen in separate packets.
            if (change == null && pressed.none { it.type == PointerType.Stylus && !it.previousPressed }) return true
            if (change != null) {
                val fingers = pressed.filter { it.type == PointerType.Touch }
                when {
                    !change.pressed -> finish(cancelled = change.isConsumed)
                    change.type == PointerType.Touch && fingers.size >= 2 && crop == null && grip != null ->
                        pinchBy(event, camera, sheet)
                    else -> dragTo(change.position, camera, sheet, slopPx)
                }
                return true
            }
            finish(cancelled = true)
        }

        holdId?.let { id ->
            val change = event.changes.firstOrNull { it.id == id }
            if (change == null || !change.pressed || pressed.size > 1 || (change.position - pressedAt).getDistance() > slopPx) stopHold()
        }
        tapId?.let { id ->
            val change = event.changes.firstOrNull { it.id == id }
            if (change == null || pressed.size > 1 || (change.position - pressedAt).getDistance() > slopPx) tapId = null
            else if (!change.pressed) {
                tapId = null
                if (!change.isConsumed && crop == null && !working) clear()
            }
        }

        val down = pressed.filter { !it.previousPressed }.let { new -> new.firstOrNull { it.type == PointerType.Stylus } ?: new.firstOrNull() }
            ?: return false
        val pen = down.type == PointerType.Stylus
        if (!pen && pressed.size > 1) return false
        val current = selected
        if (current == null) {
            // A palm settling next to the pen is not asking for the picture under it.
            if (pen || !fingerSelects || SystemClock.uptimeMillis() - penSeenMs < PEN_QUIET_MS) return false
            holdId = down.id
            pressedAt = down.position
            hold = scope.launch {
                delay(holdMs)
                holdId = null
                val image = PictureGeometry.pick(images(), camera.screenToWorld(pressedAt), sheet) ?: return@launch
                select(image)
                grab(down.id, Grip.MOVE, pressedAt, camera, sheet)
                onLifted()
            }
            return false
        }

        val reach = HANDLE_REACH_DP * camera.density
        val onScreen = camera.toScreen(PictureGeometry.rectOf(current, sheet).let { rect -> crop?.let { PictureGeometry.cropped(rect, it) } ?: rect })
        val under = PictureGeometry.gripAt(down.position, onScreen, reach, SIDE_ROOM_DP * camera.density)
        return when {
            working -> pen.also { if (it) grab(down.id, null, down.position, camera, sheet) }
            under != null -> { grab(down.id, under, down.position, camera, sheet); true }
            // Cropping ends with its own buttons: a pen beside the picture must not write meanwhile.
            crop != null && (pen || !fingerSelects) -> { grab(down.id, null, down.position, camera, sheet); true }
            pen || !fingerSelects -> { clear(); false }
            else -> { tapId = down.id; pressedAt = down.position; false }
        }
    }

    private fun grab(id: PointerId, part: Grip?, at: Offset, camera: InkCamera, sheet: Sheet) {
        owner = id
        grip = part
        original = selected
        moved = false
        pinched = false
        takeBearings(at, camera, sheet)
    }

    private fun takeBearings(at: Offset, camera: InkCamera, sheet: Sheet) {
        selected?.let { startRect = PictureGeometry.rectOf(it, sheet) }
        startCrop = crop ?: Rect.Zero
        pressedAt = at
        grabbedAt = camera.screenToWorld(at)
    }

    private fun dragTo(position: Offset, camera: InkCamera, sheet: Sheet, slopPx: Float) {
        val part = grip ?: return
        val image = selected ?: return
        if (pinched) {
            // One finger of a pinch lifted: the other carries the picture on from where it is.
            pinched = false
            grip = Grip.MOVE
            takeBearings(position, camera, sheet)
            return
        }
        if (!moved && (position - pressedAt).getDistance() < slopPx / 2) return
        moved = true
        dragging = true
        val delta = camera.screenToWorld(position) - grabbedAt
        if (crop != null) {
            val whole = Rect(0f, 0f, 1f, 1f)
            val dx = delta.x / startRect.width
            val dy = delta.y / startRect.height
            crop = if (part == Grip.MOVE) startCrop.translate(
                dx.coerceIn(-startCrop.left, 1f - startCrop.right), dy.coerceIn(-startCrop.top, 1f - startCrop.bottom),
            ) else PictureGeometry.resize(startCrop, part, dx, dy, whole, free = true, minSide = MIN_CROP)
            return
        }
        val limits = original?.pageIndex?.let(sheet::pageRect)
        selected = PictureGeometry.laidOn(image, PictureGeometry.resize(startRect, part, delta.x, delta.y, limits), sheet)
    }

    private fun pinchBy(event: PointerEvent, camera: InkCamera, sheet: Sheet) {
        val image = selected ?: return
        pinched = true
        dragging = true
        val about = event.calculateCentroid(useCurrent = false)
        if (about == Offset.Unspecified) return
        val rect = PictureGeometry.pinch(
            PictureGeometry.rectOf(image, sheet), event.calculateZoom().takeIf { it > 0f } ?: 1f,
            camera.screenToWorld(about), event.calculatePan() / camera.scale, sheet,
        )
        selected = PictureGeometry.laidOn(image, rect, sheet)
    }

    private fun finish(cancelled: Boolean) {
        val before = original
        val after = selected
        release()
        if (before == null || after == null || before == after) return
        if (cancelled) selected = before else onChange(before, after)
    }

    private fun stopHold() {
        hold?.cancel()
        hold = null
        holdId = null
    }

    private fun release() {
        stopHold()
        tapId = null
        owner = null
        grip = null
        original = null
        dragging = false
    }

    private companion object {
        const val HANDLE_REACH_DP = 24f
        const val MIN_CROP = 0.05f
        const val PEN_QUIET_MS = 1500L
    }
}

private const val SIDE_ROOM_DP = 84f

internal fun InkCamera.toScreen(rect: Rect): Rect = Rect(
    rect.left * scale + panX, rect.top * scale + panY, rect.right * scale + panX, rect.bottom * scale + panY,
)

/** The frame and handles around the selected picture, or the crop window inside it. */
@Composable
internal fun PictureOverlay(state: PictureEditState, camera: InkCamera, sheet: () -> Sheet) {
    val accent = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxSize()) {
        val image = state.selected ?: return@Canvas
        val picture = camera.toScreen(PictureGeometry.rectOf(image, sheet()))
        val line = 1.5.dp.toPx()
        val crop = state.crop
        if (crop == null) {
            drawRect(accent, picture.topLeft, picture.size, style = Stroke(line))
            handles(picture, accent)
            return@Canvas
        }
        val kept = PictureGeometry.cropped(picture, crop)
        val shade = Color.Black.copy(alpha = 0.55f)
        drawRect(shade, picture.topLeft, Size(picture.width, kept.top - picture.top))
        drawRect(shade, Offset(picture.left, kept.bottom), Size(picture.width, picture.bottom - kept.bottom))
        drawRect(shade, Offset(picture.left, kept.top), Size(kept.left - picture.left, kept.height))
        drawRect(shade, Offset(kept.right, kept.top), Size(picture.right - kept.right, kept.height))
        for (i in 1..2) {
            val x = kept.left + kept.width * i / 3
            val y = kept.top + kept.height * i / 3
            val rule = Color.White.copy(alpha = 0.45f)
            drawLine(rule, Offset(x, kept.top), Offset(x, kept.bottom), 1.dp.toPx())
            drawLine(rule, Offset(kept.left, y), Offset(kept.right, y), 1.dp.toPx())
        }
        drawRect(Color.White, kept.topLeft, kept.size, style = Stroke(line))
        handles(kept, accent)
    }
}

private fun DrawScope.handles(rect: Rect, accent: Color) {
    val ring = Stroke(2.dp.toPx())
    PictureGeometry.grips(rect, SIDE_ROOM_DP * density).forEach { grip ->
        val at = grip.on(rect)
        if (grip.corner) {
            drawCircle(Color.White, 6.5.dp.toPx(), at)
            drawCircle(accent, 6.5.dp.toPx(), at, style = ring)
        } else {
            val long = 20.dp.toPx()
            val thin = 7.dp.toPx()
            val size = if (grip.x == 0) Size(long, thin) else Size(thin, long)
            val corner = CornerRadius(thin / 2)
            val topLeft = at - Offset(size.width / 2, size.height / 2)
            drawRoundRect(Color.White, topLeft, size, corner)
            drawRoundRect(accent, topLeft, size, corner, style = ring)
        }
    }
}
