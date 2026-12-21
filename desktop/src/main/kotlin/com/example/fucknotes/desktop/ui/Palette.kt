package com.example.fucknotes.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.fucknotes.desktop.Glyph
import com.example.fucknotes.desktop.GlyphIcon
import com.example.fucknotes.desktop.LocalColors
import com.example.fucknotes.desktop.Type
import com.example.fucknotes.desktop.library.Place
import com.example.fucknotes.desktop.library.folderPath
import com.example.fucknotes.desktop.shownTitle

internal class PaletteRow(val group: String, val title: String, val detail: String, val glyph: Glyph, val shortcut: String = "", val run: () -> Unit)

/**
 * How well [text] answers [query]: a start beats the start of a word, which beats letters in the
 * middle, and all the letters in order still count for something. Zero is no match.
 */
internal fun matchScore(text: String, query: String): Int {
    if (query.isEmpty()) return 1
    val at = text.indexOf(query, ignoreCase = true)
    if (at == 0) return if (text.length == query.length) 100 else 90
    if (at > 0) return if (!text[at - 1].isLetterOrDigit()) 80 else 50
    // "mtf" finds "Move to folder": the first letters of the words, in order.
    var next = 0
    for ((i, letter) in text.withIndex()) if (next < query.length && letter.equals(query[next], true) && (i == 0 || !text[i - 1].isLetterOrDigit())) next++
    if (next == query.length && query.length > 1) return 40
    val words = query.split(' ').filter { it.isNotBlank() }
    return if (words.size > 1 && words.all { text.contains(it, ignoreCase = true) }) 45 else 0
}

internal fun paletteRows(desk: Desk, shell: ShellActions, query: String, newTab: Boolean): List<PaletteRow> {
    val text = query.trim()
    val index = desk.index
    val notes = index.notes.filter { it.deletedAt == null }
        .mapNotNull { note -> matchScore(note.shownTitle, text).takeIf { it > 0 }?.let { it to note } }
        .sortedWith(compareByDescending<Pair<Int, com.example.fucknotes.desktop.NoteHead>> { if (text.isEmpty()) 0 else it.first }.thenByDescending { it.second.updatedAt })
        .take(if (text.isEmpty()) 6 else 12)
        .map { (score, note) -> score to PaletteRow(if (text.isEmpty()) "Recent" else "Notes", note.shownTitle, folderPath(index.folders, note.folderUid).joinToString(" / ").ifEmpty { kind(note) }, kindGlyph(note.type)) { desk.open(note.uid, newTab) } }
    if (newTab && text.isEmpty()) return notes.map { it.second } + newNoteEntries(desk).commands().map { PaletteRow("New", it.label, "", it.glyph ?: Glyph.COMPOSE, it.shortcut?.label.orEmpty(), it.run) }
    val places = index.folders.map { it.name to Place.Folder(it.uid) }.mapNotNull { (name, place) -> matchScore(name, text).takeIf { it > 0 && text.isNotEmpty() }?.let { it to PaletteRow("Folders", name, folderPath(index.folders, place.uid).dropLast(1).joinToString(" / "), Glyph.FOLDER) { desk.go(place) } } }
    val commands = commandMenus(desk, shell).flatMap { it.entries.commands() }.filter { it.enabled && it.inPalette }.distinctBy { it.label }
        .mapNotNull { command -> matchScore(command.label.trimEnd('…'), text).takeIf { it > 0 }?.let { it to PaletteRow("Actions", command.label.trimEnd('…'), "", command.glyph ?: Glyph.RIGHT, command.shortcut?.label.orEmpty(), command.run) } }
        .let { if (text.isEmpty()) it.take(9) else it.sortedByDescending { row -> row.first }.take(8) }
    val groups = listOf(notes, places.sortedByDescending { it.first }.take(5), commands)
    // The group with the best answer comes first; ties keep notes on top.
    val rows = (if (text.isEmpty()) groups else groups.sortedByDescending { group -> group.maxOfOrNull { it.first } ?: 0 }).flatten().map { it.second }
    return if (text.isEmpty()) rows else rows + PaletteRow("Search", "Search all words for “$text”", "", Glyph.SEARCH) { desk.go(Place.All); desk.query = text; desk.focusSearch() } +
        PaletteRow("Search", "New document “$text”", "", Glyph.COMPOSE) { desk.create("DOCUMENT", text) }
}

/** One field to reach every note, folder and command. */
@Composable
internal fun Palette(desk: Desk, shell: ShellActions) {
    val c = LocalColors.current
    val newTab = desk.paletteNewTab
    var query by remember { mutableStateOf("") }
    var at by remember { mutableIntStateOf(0) }
    val rows = remember(query, desk.index) { paletteRows(desk, shell, query, newTab) }
    val list = rememberLazyListState()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(query) { at = 0; list.scrollToItem(0) }
    LaunchedEffect(at) { if (list.layoutInfo.visibleItemsInfo.none { it.index == at } || at >= (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0)) list.animateScrollToItem((at - 6).coerceAtLeast(0)) }
    fun close() { desk.palette = false }
    fun run(row: PaletteRow) { close(); row.run() }
    Modal("Go to anything", { close() }, top = true) {
        Column(Modifier.width(600.dp)) {
            Row(Modifier.fillMaxWidth().height(50.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                GlyphIcon(Glyph.SEARCH, c.faint, size = 18.dp)
                BasicTextField(
                    query, { query = it }, Modifier.weight(1f).focusRequester(focus).onPreviewKeyEvent {
                        it.type == KeyEventType.KeyDown && when (it.key) {
                            Key.DirectionDown -> { if (rows.isNotEmpty()) at = (at + 1) % rows.size; true }
                            Key.DirectionUp -> { if (rows.isNotEmpty()) at = (at - 1).mod(rows.size); true }
                            Key.Enter, Key.NumPadEnter -> { rows.getOrNull(at)?.let(::run); true }
                            Key.Escape -> { close(); true }
                            else -> false
                        }
                    }.semantics { contentDescription = "Go to anything" },
                    singleLine = true, textStyle = Type.heading.copy(color = c.text, fontWeight = androidx.compose.ui.text.font.FontWeight.Normal), cursorBrush = SolidColor(c.accent),
                    decorationBox = { field -> Box { if (query.isEmpty()) Text(if (newTab) "Open in a new tab…" else "Go to a note or folder, or do something…", style = Type.heading.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Normal), color = c.faint); field() } },
                )
            }
            Divider()
            LazyColumn(Modifier.heightIn(max = 420.dp), list, contentPadding = PaddingValues(6.dp)) {
                itemsIndexed(rows) { i, row ->
                    Column {
                        if (i == 0 || rows[i - 1].group != row.group) Text(row.group, Modifier.padding(start = 10.dp, top = if (i == 0) 6.dp else 12.dp, bottom = 4.dp), style = Type.label, color = c.faint)
                        Row(
                            Modifier.fillMaxWidth().height(34.dp).pressable(selected = i == at) { run(row) }.padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp),
                        ) {
                            GlyphIcon(row.glyph, if (i == at) c.accent else c.muted, size = 16.dp)
                            Text(row.title, Modifier.widthIn(max = 380.dp), style = Type.body, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(row.detail, Modifier.weight(1f), style = Type.small, color = c.faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (row.shortcut.isNotEmpty()) Text(row.shortcut, style = Type.small, color = c.faint)
                        }
                    }
                }
            }
        }
    }
}
