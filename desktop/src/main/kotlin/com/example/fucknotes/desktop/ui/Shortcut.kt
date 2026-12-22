package com.example.fucknotes.desktop.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.KeyShortcut
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type

/** A key chord. [command] is Command on a Mac and Control elsewhere; [control] is Control on a Mac too. */
internal data class Shortcut(
    val key: Key, val name: String, val command: Boolean = true, val shift: Boolean = false, val alt: Boolean = false, val control: Boolean = false,
) {
    fun matches(event: KeyEvent): Boolean = event.type == KeyEventType.KeyDown && event.key == key &&
        event.isShiftPressed == shift && event.isAltPressed == alt &&
        event.isMetaPressed == (command && isMac) && event.isCtrlPressed == (if (isMac) control else command || control)

    /** As the system writes it: ⇧⌘N, or Ctrl+Shift+N. */
    val label: String get() = if (isMac) buildString {
        if (control) append('⌃')
        if (alt) append('⌥')
        if (shift) append('⇧')
        if (command) append('⌘')
        append(name)
    } else buildList {
        if (command || control) add("Ctrl")
        if (alt) add("Alt")
        if (shift) add("Shift")
        add(when (name) { "⌫" -> "Delete"; "⇥" -> "Tab"; else -> name })
    }.joinToString("+")

    fun forMenu() = KeyShortcut(key, ctrl = if (isMac) control else command || control, meta = isMac && command, alt = alt, shift = shift)
}
