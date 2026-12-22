package com.example.fucknotes.desktop.ui

import androidx.compose.ui.input.key.Key
import com.example.fucknotes.desktop.Glyph
import com.example.fucknotes.desktop.ThemeMode
import com.example.fucknotes.desktop.library.Place
import com.example.fucknotes.desktop.library.SortOrder
import java.awt.event.KeyEvent as AwtKey

/** One thing the user can do. The menu bar, the palette, the shortcuts and the context menus all read this one table. */
internal class Command(
    val label: String, val glyph: Glyph? = null, val shortcut: Shortcut? = null, val enabled: Boolean = true,
    val checked: Boolean? = null, val danger: Boolean = false,
    /** False for what makes no sense out of its menu, such as Copy. */
    val inPalette: Boolean = true, val run: () -> Unit,
)

internal sealed interface Entry {
    class Item(val command: Command) : Entry
    class Sub(val label: String, val glyph: Glyph? = null, val enabled: Boolean = true, val entries: List<Entry>) : Entry
    data object Line : Entry
}

internal class CommandMenu(val label: String, val mnemonic: Char, val entries: List<Entry>)

/** What the window can do besides changing the library. */
internal interface ShellActions {
    val canSignIn: Boolean
    val canSignOut: Boolean
    val syncs: Boolean
    fun signIn()
    fun signOut()
    fun syncNow()
    fun importFiles()
    fun export(uid: String, format: ExportFormat)
    fun print(uid: String)
    fun minimize()
    fun maximize()
    fun quit()
    /** Sends a key to whatever has the caret, for the Edit menu. */
    fun key(code: Int, shift: Boolean = false)
}

internal enum class ExportFormat(val label: String, val extension: String) {
    PDF("Save as PDF…", "pdf"), DOCX("Word (.docx)…", "docx"), HTML("Web page (.html)…", "html"),
    MARKDOWN("Markdown (.md)…", "md"), TEXT("Plain text…", "txt"), PNG("Pictures (.png)…", "png"),
}

internal fun exportFormats(type: String): List<ExportFormat> = when (type) {
    "NOTEBOOK", "DRAWING" -> listOf(ExportFormat.PDF, ExportFormat.PNG)
    "DOCUMENT" -> listOf(ExportFormat.PDF, ExportFormat.DOCX, ExportFormat.HTML, ExportFormat.MARKDOWN)
    else -> listOf(ExportFormat.PDF, ExportFormat.DOCX, ExportFormat.HTML, ExportFormat.MARKDOWN, ExportFormat.TEXT)
}

private class Entries {
    val list = ArrayList<Entry>()
    fun item(
        label: String, glyph: Glyph? = null, shortcut: Shortcut? = null, enabled: Boolean = true, checked: Boolean? = null,
        danger: Boolean = false, inPalette: Boolean = true, run: () -> Unit,
    ) { list += Entry.Item(Command(label, glyph, shortcut, enabled, checked, danger, inPalette, run)) }
    fun line() { if (list.isNotEmpty() && list.last() != Entry.Line) list += Entry.Line }
    fun sub(label: String, glyph: Glyph? = null, enabled: Boolean = true, build: Entries.() -> Unit) { list += Entry.Sub(label, glyph, enabled, entries(build)) }
}

private fun entries(build: Entries.() -> Unit): List<Entry> =
    Entries().apply(build).list.let { if (it.lastOrNull() == Entry.Line) it.dropLast(1) else it }

internal fun newNoteEntries(desk: Desk): List<Entry> = entries {
    item("New document", Glyph.DOCUMENT, Shortcut(Key.N, "N")) { desk.create("DOCUMENT") }
    item("New notebook…", Glyph.NOTEBOOK, Shortcut(Key.N, "N", shift = true)) { desk.dialog = DeskDialog.NewPaper(canvas = false) }
    item("New canvas…", Glyph.CANVAS) { desk.dialog = DeskDialog.NewPaper(canvas = true) }
    item("New text note", Glyph.NOTE, Shortcut(Key.N, "N", alt = true)) { desk.create("TEXT") }
    item("New checklist", Glyph.CHECKLIST, Shortcut(Key.L, "L", shift = true)) { desk.create("CHECKLIST") }
    line()
    item("New folder…", Glyph.FOLDER_PLUS) { desk.dialog = DeskDialog.FolderName(null, (desk.place as? Place.Folder)?.uid) }
}

/** What can be done to [uids]: the Note menu, and the context menu of a row. */
internal fun noteEntries(desk: Desk, shell: ShellActions, uids: Set<String>): List<Entry> = entries {
    val notes = uids.mapNotNull(desk::head)
    val one = notes.singleOrNull()
    val some = notes.isNotEmpty()
    val open = one != null && desk.canRead(one)
    if (notes.isNotEmpty() && notes.all { it.deletedAt != null }) {
        item("Restore", Glyph.RESTORE) { desk.restore(uids) }
        item("Delete for good…", Glyph.TRASH, danger = true) { desk.deleteForever(uids) }
        return@entries
    }
    item("Open in new tab", Glyph.NEW_TAB, enabled = one != null, inPalette = false) { one?.let { desk.open(it.uid, newTab = true) } }
    item("Rename…", Glyph.RENAME, enabled = one != null) { one?.let { desk.dialog = DeskDialog.NoteName(it.uid) } }
    item("Duplicate", Glyph.COPY, Shortcut(Key.D, "D", shift = true), enabled = some && notes.none { it.locked }) { desk.duplicate(uids) }
    line()
    val pinned = some && notes.all { it.pinned }
    item(if (pinned) "Unpin" else "Pin to top", if (pinned) Glyph.PIN_OFF else Glyph.PIN, Shortcut(Key.P, "P", shift = true), some) { desk.pin(uids, !pinned) }
    item("Move to folder…", Glyph.MOVE, Shortcut(Key.M, "M", shift = true), some) { desk.dialog = DeskDialog.MoveNotes(uids) }
    item("Tags…", Glyph.TAG, Shortcut(Key.T, "T", shift = true), some) { desk.dialog = DeskDialog.Tags(uids) }
    sub("Colour", Glyph.COLOR, some) {
        for ((argb, name) in NOTE_COLORS) item(name, checked = some && notes.all { it.colorArgb == argb }, inPalette = false) { desk.color(uids, argb) }
    }
    if (one != null && one.type != "DOCUMENT") sub("Page", Glyph.MOON) {
        for ((label, value) in listOf("Like the app" to null, "Always light" to false, "Always dark" to true)) {
            val now = when (one.appearance) { "LIGHT" -> false; "DARK", "PITCH_BLACK" -> true; else -> null }
            item(label, checked = now == value, inPalette = false) { desk.darkPage(one.uid, value) }
        }
    }
    line()
    item(ExportFormat.PDF.label, Glyph.EXPORT, enabled = open) { one?.let { shell.export(it.uid, ExportFormat.PDF) } }
    sub("Export as", Glyph.DOCUMENT, open) {
        if (one != null) for (format in exportFormats(one.type) - ExportFormat.PDF) item(format.label) { shell.export(one.uid, format) }
    }
    item("Print…", Glyph.PRINT, Shortcut(Key.P, "P"), open) { one?.let { shell.print(it.uid) } }
    line()
    val archived = some && notes.all { it.archived }
    item(if (archived) "Take out of the archive" else "Archive", Glyph.ARCHIVE, Shortcut(Key.E, "E", shift = true), some) { desk.archive(uids, !archived) }
    val locked = some && notes.all { it.locked }
    item(if (locked) "Remove lock…" else "Lock", if (locked) Glyph.UNLOCK else Glyph.LOCK, enabled = some && (!locked || notes.all(desk::canUnlock))) { if (locked) desk.removeLock(uids) else desk.lock(uids) }
    line()
    item("Move to Trash", Glyph.TRASH, Shortcut(Key.Backspace, "⌫").takeIf { isMac } ?: Shortcut(Key.Delete, "Del"), some, danger = true) { desk.trash(uids) }
}

/** Android's note colours, by name. */
internal val NOTE_COLORS = listOf(
    0 to "None", 0xFFFFF1B8.toInt() to "Yellow", 0xFFFFD8CC.toInt() to "Coral", 0xFFD6F5D6.toInt() to "Green",
    0xFFCDE7FF.toInt() to "Blue", 0xFFE8DAFF.toInt() to "Violet", 0xFFFFE0EE.toInt() to "Pink", 0xFFE0E0E0.toInt() to "Grey",
)

internal fun commandMenus(desk: Desk, shell: ShellActions): List<CommandMenu> {
    val settings = desk.settings.value
    val uids = desk.chosen
    val here = desk.currentNote
    return listOf(
        CommandMenu("File", 'F', entries {
            list += newNoteEntries(desk)
            line()
            item("Import…", Glyph.IMPORT, Shortcut(Key.O, "O")) { shell.importFiles() }
            line()
            item("Close tab", shortcut = Shortcut(Key.W, "W"), enabled = desk.tabs.isNotEmpty()) { desk.closeTab() }
            if (!isMac) {
                line()
                item("Settings…", Glyph.SETTINGS, Shortcut(Key.Comma, ",")) { desk.dialog = DeskDialog.Settings() }
                item("Exit") { shell.quit() }
            }
        }),
        CommandMenu("Edit", 'E', entries {
            fun edit(label: String, key: Key, name: String, code: Int, shift: Boolean = false) =
                item(label, shortcut = Shortcut(key, name, shift = shift), inPalette = false) { shell.key(code, shift) }
            edit("Undo", Key.Z, "Z", AwtKey.VK_Z)
            if (isMac) edit("Redo", Key.Z, "Z", AwtKey.VK_Z, shift = true) else edit("Redo", Key.Y, "Y", AwtKey.VK_Y)
            line()
            edit("Cut", Key.X, "X", AwtKey.VK_X)
            edit("Copy", Key.C, "C", AwtKey.VK_C)
            edit("Paste", Key.V, "V", AwtKey.VK_V)
            edit("Select all", Key.A, "A", AwtKey.VK_A)
            line()
            item("Search notes", Glyph.SEARCH, Shortcut(Key.F, "F")) { desk.focusSearch() }
        }),
        CommandMenu("Note", 'N', noteEntries(desk, shell, uids)),
        CommandMenu("View", 'V', entries {
            item("Sidebar", Glyph.SIDEBAR, if (isMac) Shortcut(Key.S, "S", control = true) else Shortcut(Key.B, "B", shift = true), checked = settings.sidebar) {
                desk.settings.update { copy(sidebar = !sidebar) }
            }
            item("Note list", Glyph.LIST_PANE, Shortcut(Key.S, "S", alt = true), checked = settings.list) { desk.settings.update { copy(list = !list) } }
            line()
            item("Notes as list", Glyph.LIST, Shortcut(Key.One, "1", alt = true), checked = !settings.grid) { desk.settings.update { copy(grid = false) } }
            item("Notes as pages", Glyph.GRID, Shortcut(Key.Two, "2", alt = true), checked = settings.grid) { desk.settings.update { copy(grid = true) } }
            sub("Sort by", Glyph.SORT) { for (order in SortOrder.entries) item(order.label, checked = settings.sort == order) { desk.settings.update { copy(sort = order) } } }
            line()
            val editor = desk.editor
            item("Zoom in", Glyph.PLUS, Shortcut(Key.Equals, "+"), editor != null) { editor?.zoom(1.2f) }
            item("Zoom out", Glyph.MINUS, Shortcut(Key.Minus, "−"), editor != null) { editor?.zoom(1 / 1.2f) }
            item("Actual size", shortcut = Shortcut(Key.Zero, "0"), enabled = editor != null) { editor?.zoom(null) }
            line()
            sub("Theme", Glyph.SUN) {
                for (mode in ThemeMode.entries) item("${mode.label} theme", checked = settings.theme == mode) { desk.settings.update { copy(theme = mode) } }
            }
        }),
        CommandMenu("Go", 'G', entries {
            item("Go to anything…", Glyph.COMMAND, Shortcut(Key.K, "K"), inPalette = false) { desk.openPalette() }
            item("New tab…", Glyph.NEW_TAB, Shortcut(Key.T, "T"), inPalette = false) { desk.openPalette(newTab = true) }
            line()
            item("All notes", Glyph.LIBRARY, checked = desk.place == Place.All) { desk.go(Place.All) }
            item("Archive", Glyph.ARCHIVE, checked = desk.place == Place.Archive) { desk.go(Place.Archive) }
            item("Trash", Glyph.TRASH, checked = desk.place == Place.Trash) { desk.go(Place.Trash) }
            line()
            item("Next note", shortcut = Shortcut(Key.DirectionDown, "↓", alt = true), enabled = here != null, inPalette = false) { desk.step(1) }
            item("Previous note", shortcut = Shortcut(Key.DirectionUp, "↑", alt = true), enabled = here != null, inPalette = false) { desk.step(-1) }
            item("Next tab", shortcut = Shortcut(Key.Tab, "⇥", command = false, control = true), enabled = desk.tabs.size > 1, inPalette = false) { desk.nextTab(1) }
            item("Previous tab", shortcut = Shortcut(Key.Tab, "⇥", command = false, control = true, shift = true), enabled = desk.tabs.size > 1, inPalette = false) { desk.nextTab(-1) }
        }),
        CommandMenu("Window", 'W', entries {
            item("Minimise", shortcut = Shortcut(Key.M, "M").takeIf { isMac }, inPalette = false) { shell.minimize() }
            item("Zoom", inPalette = false) { shell.maximize() }
            line()
            if (shell.syncs) item("Sync now", Glyph.SYNC) { shell.syncNow() }
            if (shell.canSignIn) item("Sign in with Google…", Glyph.CLOUD) { shell.signIn() }
            if (shell.canSignOut) item("Sign out…", Glyph.SIGN_OUT) { shell.signOut() }
            item("Account and devices…", Glyph.LAPTOP) { desk.dialog = DeskDialog.Settings(SettingsPage.SYNC) }
            item("Empty Trash…", Glyph.TRASH, enabled = desk.index.notes.any { it.deletedAt != null }, danger = true) { desk.emptyTrash() }
            if (isMac) item("Settings", Glyph.SETTINGS) { desk.dialog = DeskDialog.Settings() }
        }),
    )
}

internal fun List<Entry>.commands(): List<Command> = flatMap { entry ->
    when (entry) {
        is Entry.Item -> listOf(entry.command)
        is Entry.Sub -> entry.entries.commands().map { Command("${entry.label}: ${it.label}", it.glyph ?: entry.glyph, it.shortcut, entry.enabled && it.enabled, it.checked, it.danger, it.inPalette, it.run) }
        Entry.Line -> emptyList()
    }
}

internal fun List<Entry>.asMenu(): List<MenuItem> = map { entry ->
    when (entry) {
        is Entry.Item -> entry.command.let { MenuItem.Action(it.label, it.glyph, it.shortcut?.label.orEmpty(), it.enabled, it.danger, it.checked, it.run) }
        is Entry.Sub -> MenuItem.Sub(entry.label, entry.glyph, entry.enabled, entry.entries.asMenu())
        Entry.Line -> MenuItem.Line
    }
}
