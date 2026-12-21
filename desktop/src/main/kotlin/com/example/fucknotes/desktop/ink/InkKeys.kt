package com.example.fucknotes.desktop.ink

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import com.example.fucknotes.desktop.platform

private val onMac = platform == "macos"

internal fun shortcut(key: String, shift: Boolean = false) =
    if (onMac) (if (shift) "⇧" else "") + "⌘$key" else "Ctrl+" + (if (shift) "Shift+" else "") + key

private val Digits = listOf(Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine)

/** The keys of the page. True when the key meant something here. */
internal fun InkDesk.key(event: KeyEvent): Boolean {
    // Someone is typing a page number.
    if (panel == InkPanel.GO_TO) return false
    if (event.key == Key.Spacebar) {
        ink.spaceHeld = event.type == KeyEventType.KeyDown
        return true
    }
    if (event.type != KeyEventType.KeyDown) return false
    val command = if (onMac) event.isMetaPressed else event.isCtrlPressed
    if (command) return !event.isAltPressed && commandKey(event)
    if (event.isAltPressed || event.isCtrlPressed || event.isMetaPressed) return false
    if (panel == InkPanel.PAGES) return event.key == Key.Escape && true.also { close() }
    val step = if (event.isShiftPressed) 10f else 1f
    when (event.key) {
        Key.Escape -> return if (panel != null) { close(); true } else ink.escape()
        Key.Enter, Key.NumPadEnter -> if (ink.crop != null) applyCrop() else return false
        Key.Delete, Key.Backspace -> if (ink.selection != null && ink.crop == null) ink.delete() else return false
        Key.P -> take(InkTool.PEN)
        Key.H -> take(InkTool.HIGHLIGHTER)
        Key.M -> take(InkTool.MARKER)
        Key.D -> take(InkTool.DASHED)
        Key.E -> take(InkTool.ERASER)
        Key.L, Key.V -> take(InkTool.LASSO)
        Key.S -> take(InkTool.SHAPE)
        Key.R -> take(InkTool.LASER)
        Key.G -> take(InkTool.PAN)
        Key.LeftBracket -> ink.resizeNib(false)
        Key.RightBracket -> ink.resizeNib(true)
        Key.DirectionUp -> arrow(0f, -step)
        Key.DirectionDown -> arrow(0f, step)
        Key.DirectionLeft -> arrow(-step, 0f)
        Key.DirectionRight -> arrow(step, 0f)
        Key.PageUp -> turnPage(-1)
        Key.PageDown -> turnPage(1)
        Key.MoveHome -> if (ink.state.notebook) ink.camera.showPage(0) else return false
        Key.MoveEnd -> if (ink.state.notebook) ink.camera.showPage(ink.state.pageCount - 1) else return false
        else -> {
            val slot = Digits.indexOf(event.key)
            if (slot < 0 || slot >= ink.choice.tray.size) return false
            close()
            ink.usePen(slot)
        }
    }
    return true
}

private fun InkDesk.take(tool: InkTool) {
    close()
    ink.use(tool)
}

private fun InkDesk.commandKey(event: KeyEvent): Boolean {
    when (event.key) {
        Key.Z -> if (event.isShiftPressed) ink.redo() else ink.undo()
        Key.Y -> ink.redo()
        Key.C -> return copy()
        Key.X -> if (ink.selection == null) return false else cut()
        Key.V -> paste()
        Key.D -> if (ink.selection == null) return false else ink.duplicate()
        Key.A -> ink.selectAll()
        else -> return false
    }
    return true
}

/** The arrows move what is selected, or else the page. */
private fun InkDesk.arrow(x: Float, y: Float) {
    if (ink.selection != null) ink.nudge(Offset(x, y)) else ink.camera.moveBy(Offset(-x, -y) * (60 * ink.camera.density))
}

private fun InkDesk.turnPage(by: Int) {
    val camera = ink.camera
    if (ink.state.notebook) camera.showPage((camera.page + by).coerceIn(0, ink.state.pageCount - 1))
    else camera.moveBy(Offset(0f, -by * camera.viewport.height * 0.85f))
}
