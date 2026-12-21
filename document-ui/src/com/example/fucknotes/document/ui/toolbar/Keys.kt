package com.example.fucknotes.document.ui.toolbar

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import com.example.fucknotes.document.ui.DocumentCommand

/**
 * The keys that open something around the page. Those that change the text belong to the page, which
 * hears them only while it has the focus.
 */
internal fun editorKeys(ui: EditorUi, event: KeyEvent): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    val mac = ui.host.isMac
    val command = if (mac) event.isMetaPressed else event.isCtrlPressed
    val alt = event.isAltPressed
    val shift = event.isShiftPressed
    when {
        event.key == Key.Escape -> return ui.back()
        event.key == Key.F3 && (!shift || ui.find) || mac && command && !alt && event.key == Key.G -> if (ui.find) ui.controller.perform(DocumentCommand.FindNext(shift)) else ui.openFind(false)
        command && !alt && !shift && event.key == Key.F -> ui.openFind(false)
        // Command+H hides the app on a Mac, so replacing is Control+H on both.
        event.isCtrlPressed && !alt && !shift && event.key == Key.H -> ui.openFind(true)
        command && alt && event.key == (if (mac) Key.A else Key.M) -> ui.openForm(COMMENT)
        event.key == Key.Equals && !shift && (if (mac) event.isCtrlPressed && !event.isMetaPressed else alt && !event.isCtrlPressed) -> ui.openForm(EQUATION)
        else -> return false
    }
    return true
}

/** The page answers this one itself, with the words of the link at the caret, so it is only taken when the page does not have the focus. */
internal fun linkKey(ui: EditorUi, event: KeyEvent): Boolean {
    val command = if (ui.host.isMac) event.isMetaPressed else event.isCtrlPressed
    if (event.type != KeyEventType.KeyDown || !command || event.isAltPressed || event.isShiftPressed || event.key != Key.K || ui.controller.readOnly) return false
    ui.openForm(LINK)
    return true
}
