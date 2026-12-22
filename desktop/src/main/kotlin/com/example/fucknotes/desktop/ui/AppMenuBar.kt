package com.example.fucknotes.desktop.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.MenuBar
import androidx.compose.ui.window.MenuScope

/** The menu bar at the top of a Mac's screen. Its shortcuts work wherever the caret is. */
@Composable
internal fun FrameWindowScope.AppMenuBar(desk: Desk, shell: ShellActions) {
    // While a dialog waits for an answer, only the Edit menu has something to act on.
    val open = desk.dialog == null && !desk.palette
    MenuBar {
        for (menu in commandMenus(desk, shell)) Menu(menu.label, menu.mnemonic) { Entries(menu.entries, open || menu.label == "Edit") }
    }
}

@Composable
private fun MenuScope.Entries(entries: List<Entry>, open: Boolean) {
    for (entry in entries) when (entry) {
        Entry.Line -> Separator()
        is Entry.Sub -> Menu(entry.label, enabled = entry.enabled && open) { Entries(entry.entries, open) }
        is Entry.Item -> with(entry.command) {
            val keys = shortcut?.forMenu()
            if (checked != null) CheckboxItem(label, checked, shortcut = keys, enabled = enabled && open, onCheckedChange = { run() })
            else Item(label, shortcut = keys, enabled = enabled && open, onClick = run)
        }
    }
}

/** The same shortcuts where there is no menu bar to hold them. */
internal fun runShortcut(desk: Desk, shell: ShellActions, event: androidx.compose.ui.input.key.KeyEvent): Boolean {
    if (desk.dialog != null || desk.palette) return false
    val command = commandMenus(desk, shell).filter { it.label != "Edit" }.flatMap { it.entries.commands() }.firstOrNull { it.enabled && it.shortcut?.matches(event) == true }
        ?: return if (Shortcut(androidx.compose.ui.input.key.Key.F, "F").matches(event)) { desk.focusSearch(); true } else false
    command.run()
    return true
}
