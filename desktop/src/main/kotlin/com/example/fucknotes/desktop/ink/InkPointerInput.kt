package com.example.fucknotes.desktop.ink

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import java.awt.Cursor
import kotlin.math.exp

/** Hands the page what the mouse, a pen, fingers and the wheel do. */
internal fun Modifier.inkPointer(ink: InkController, onPress: () -> Unit): Modifier = pointerInput(ink) {
    awaitPointerEventScope {
        var held: Long? = null
        var pinching = false
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.first()
            when (event.type) {
                PointerEventType.Scroll -> {
                    val wheel = change.scrollDelta
                    if (event.keyboardModifiers.isCtrlPressed || event.keyboardModifiers.isMetaPressed) ink.camera.zoomAt(change.position, exp(-wheel.y * 0.12f))
                    else ink.camera.moveBy(-wheel * (48f * density))
                    change.consume()
                    continue
                }
                PointerEventType.Exit -> { ink.hover = null; continue }
                else -> Unit
            }
            val fingers = event.changes.filter { it.pressed && it.type == PointerType.Touch }
            if (fingers.size > 1 || pinching) {
                // Two fingers move the page. The first may have begun a stroke, which was never meant.
                if (!pinching) { ink.release(null); held = null }
                pinching = event.changes.any { it.pressed }
                if (fingers.size > 1) {
                    val pan = event.calculatePan()
                    val zoom = event.calculateZoom()
                    ink.camera.moveBy(pan)
                    if (zoom != 1f) ink.camera.zoomAt(event.calculateCentroid(), zoom)
                }
                event.changes.forEach { it.consume() }
                continue
            }
            val mine = event.changes.firstOrNull { it.id.value == held } ?: change
            if (mine.type != PointerType.Touch) ink.hover = mine.position
            when {
                held == null && event.type == PointerEventType.Press && starts(event.buttons, mine) -> {
                    held = mine.id.value
                    onPress()
                    ink.press(mine.pointer(event), pan = event.buttons.isTertiaryPressed, eraser = mine.type == PointerType.Eraser)
                }
                held != null && goesOn(event.buttons, mine) -> {
                    // Everything the system noticed since the last frame, not only where the pointer is now.
                    for (past in mine.historical) ink.move(mine.pointer(event).copy(at = past.position, millis = past.uptimeMillis))
                    if (event.type == PointerEventType.Move) ink.move(mine.pointer(event))
                }
                held != null -> {
                    held = null
                    ink.release(mine.pointer(event))
                }
                // Whatever changes the zoom next, a pinch on the trackpad or a button, does it around the pointer.
                else -> ink.camera.pin(mine.position)
            }
            event.changes.forEach { it.consume() }
        }
    }
}

private fun starts(buttons: PointerButtons, change: PointerInputChange) =
    if (change.type == PointerType.Mouse) buttons.isPrimaryPressed || buttons.isTertiaryPressed else change.pressed

private fun goesOn(buttons: PointerButtons, change: PointerInputChange) =
    if (change.type == PointerType.Mouse) buttons.isPrimaryPressed || buttons.isTertiaryPressed else change.pressed

/** A pen says how hard it is pressed. A mouse reports a constant that means nothing. */
private fun PointerInputChange.pointer(event: PointerEvent) = InkPointer(position, uptimeMillis,
    pressure.takeIf { type == PointerType.Stylus && it > 0f }, event.keyboardModifiers.isShiftPressed)

private val Cross = PointerIcon(Cursor(Cursor.CROSSHAIR_CURSOR))
private val Moving = PointerIcon(Cursor(Cursor.MOVE_CURSOR))
private val Grips = mapOf(
    Grip.TOP_LEFT to Cursor.NW_RESIZE_CURSOR, Grip.TOP_RIGHT to Cursor.NE_RESIZE_CURSOR,
    Grip.BOTTOM_LEFT to Cursor.SW_RESIZE_CURSOR, Grip.BOTTOM_RIGHT to Cursor.SE_RESIZE_CURSOR,
    Grip.TOP to Cursor.N_RESIZE_CURSOR, Grip.BOTTOM to Cursor.S_RESIZE_CURSOR,
    Grip.LEFT to Cursor.W_RESIZE_CURSOR, Grip.RIGHT to Cursor.E_RESIZE_CURSOR, Grip.MOVE to Cursor.MOVE_CURSOR,
).mapValues { PointerIcon(Cursor(it.value)) }

/** Tells by the pointer what a press here would do. */
internal fun InkController.cursor(): PointerIcon {
    if (gesture is Gesture.Pan || spaceHeld || choice.tool == InkTool.PAN) return PointerIcon.Hand
    val at: Offset = hover ?: return PointerIcon.Default
    when (val hold = holdAt(at)) {
        null -> Unit
        Grip.MOVE -> return Moving
        else -> return Grips.getValue(hold)
    }
    return if (choice.tool == InkTool.ERASER || (choice.tool != InkTool.LASSO && !writable(camera.toPage(at)))) PointerIcon.Default else Cross
}
