package com.example.fucknotes.desktop.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.example.fucknotes.desktop.Glyph
import com.example.fucknotes.desktop.GlyphIcon
import com.example.fucknotes.desktop.LocalColors
import com.example.fucknotes.desktop.NoteHead
import com.example.fucknotes.desktop.Type
import com.example.fucknotes.desktop.library.Place
import com.example.fucknotes.desktop.library.SortOrder
import com.example.fucknotes.desktop.library.folderPath
import com.example.fucknotes.desktop.shownTitle
import kotlinx.coroutines.launch

@Composable
internal fun NoteList(desk: Desk, drag: NoteDrag, covers: Covers, shell: ShellActions, modifier: Modifier = Modifier) {
    val c = LocalColors.current
    val list = remember { LazyGridState() }
    val focus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val notes = desk.shown
    val grid = desk.settings.value.grid
    LaunchedEffect(desk.place, desk.searching) { list.scrollToItem(0) }
    fun step(by: Int, extend: Boolean): Boolean {
        val uid = desk.step(by, extend) ?: return false
        val at = desk.shown.indexOfFirst { it.uid == uid }
        scope.launch {
            val shown = list.layoutInfo.visibleItemsInfo.filter { it.offset.y >= 0 && it.offset.y + it.size.height <= list.layoutInfo.viewportEndOffset }
            if (shown.none { it.index == at }) if (by > 0 && shown.isNotEmpty()) list.animateScrollToItem((at - shown.size + 2).coerceAtLeast(0)) else list.animateScrollToItem(at)
        }
        return true
    }
    Column(modifier.fillMaxHeight().background(c.shelf)) {
        SearchField(desk) { if (notes.isNotEmpty()) { focus.requestFocus(); if (desk.current == null || desk.currentNote !in notes) desk.open(notes.first().uid) } }
        ListHeader(desk, shell)
        if (notes.isEmpty()) NothingHere(desk, Modifier.weight(1f).fillMaxWidth())
        else Box(
            Modifier.weight(1f).focusRequester(focus).onPreviewKeyEvent {
                if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val columns = if (grid) list.layoutInfo.visibleItemsInfo.maxOfOrNull { row -> row.column }?.plus(1) ?: 1 else 1
                when (it.key) {
                    Key.DirectionDown -> step(columns, it.isShiftPressed)
                    Key.DirectionUp -> step(-columns, it.isShiftPressed)
                    Key.DirectionRight -> grid && step(1, it.isShiftPressed)
                    Key.DirectionLeft -> grid && step(-1, it.isShiftPressed)
                    Key.Escape -> { desk.select(desk.current?.uid ?: return@onPreviewKeyEvent false, toggle = false, range = false); true }
                    else -> if (matchesSelectAll(it)) { desk.selectAll(); true } else false
                }
            }.focusable(),
        ) {
            LazyVerticalGrid(
                if (grid) GridCells.Adaptive(118.dp) else GridCells.Fixed(1), state = list,
                contentPadding = PaddingValues(start = 8.dp, end = 10.dp, top = 2.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(if (grid) 12.dp else 1.dp), horizontalArrangement = Arrangement.spacedBy(if (grid) 8.dp else 0.dp),
            ) {
                itemsIndexed(notes, key = { _, note -> note.uid }, contentType = { _, _ -> grid }) { at, note ->
                    NoteItem(desk, drag, covers, shell, note, notes.getOrNull(at + 1), grid) { focus.requestFocus() }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 3.dp, horizontal = 2.dp), style = quietScrollbar())
        }
        if (desk.selection.size > 1) SelectionBar(desk)
    }
}

private fun matchesSelectAll(event: androidx.compose.ui.input.key.KeyEvent) = Shortcut(Key.A, "A").matches(event)

@Composable
private fun SearchField(desk: Desk, onDown: () -> Unit) {
    val c = LocalColors.current
    val state = remember { TextFieldState(desk.query) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(state) { snapshotFlow { state.text.toString() }.collect { desk.query = it } }
    // Going to a folder clears the search from outside.
    LaunchedEffect(desk.query) { if (desk.query != state.text.toString()) state.setTextAndPlaceCursorAtEnd(desk.query) }
    LaunchedEffect(desk.searchRequests) { if (desk.takeSearchRequest()) focus.requestFocus() }
    TextInput(
        state, if (desk.place == Place.Trash) "Search the Trash" else "Search titles and words",
        Modifier.padding(start = 10.dp, end = 10.dp, top = 4.dp).focusRequester(focus).onPreviewKeyEvent {
            it.type == KeyEventType.KeyDown && when (it.key) {
                Key.DirectionDown, Key.Enter -> { onDown(); true }
                Key.Escape -> { state.setTextAndPlaceCursorAtEnd(""); true }
                else -> false
            }
        }, Glyph.SEARCH,
    ) {
        if (state.text.isEmpty()) Text(Shortcut(Key.F, "F").label, style = Type.label, color = c.faint)
        else IconButton(Glyph.CLOSE, "Clear search", size = 20.dp, icon = 12.dp) { state.setTextAndPlaceCursorAtEnd("") }
    }
}

@Composable
private fun ListHeader(desk: Desk, shell: ShellActions) {
    val c = LocalColors.current
    val settings = desk.settings.value
    var menu by remember { mutableStateOf(false) }
    val title = if (desk.searching) "Results" else when (val place = desk.place) {
        Place.All -> "All notes"
        Place.Unfiled -> "Not in a folder"
        Place.Archive -> "Archive"
        Place.Trash -> "Trash"
        is Place.Folder -> desk.index.folders.firstOrNull { it.uid == place.uid }?.name?.ifBlank { "Untitled folder" } ?: "Folder"
        is Place.Tag -> place.name
    }
    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 10.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f, fill = false), style = Type.title, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${desk.shown.size}", Modifier.padding(start = 8.dp, top = 4.dp), style = Type.small, color = c.faint)
        }
        Spacer(Modifier.width(8.dp))
        if (desk.place == Place.Trash && !desk.searching && desk.shown.isNotEmpty()) PushButton("Empty", emphasis = Emphasis.QUIET) { desk.emptyTrash() }
        IconButton(if (settings.grid) Glyph.LIST else Glyph.GRID, if (settings.grid) "Show as a list" else "Show pages") { desk.settings.update { copy(grid = !grid) } }
        Box {
            IconButton(Glyph.SORT, "Sort: ${settings.sort.label}", enabled = !desk.searching && desk.place != Place.Trash, selected = menu) { menu = true }
            Menu(menu, { menu = false }, SortOrder.entries.map { order ->
                MenuItem.Action(order.label, checked = settings.sort == order) { desk.settings.update { copy(sort = order) } }
            }, alignEnd = true)
        }
    }
}

@Composable
private fun NothingHere(desk: Desk, modifier: Modifier) {
    val make: @Composable () -> Unit = { PushButton("New document", glyph = Glyph.COMPOSE) { desk.create("DOCUMENT") } }
    when {
        desk.searching -> Empty("Nothing found", "No title, tag or text has “${desk.query.trim().take(40)}”.", Glyph.SEARCH, modifier)
        desk.place == Place.Trash -> Empty("Trash is empty", "Notes you delete wait here until you empty it.", Glyph.TRASH, modifier)
        desk.place == Place.Archive -> Empty("Nothing archived", "Archive a note to keep it out of the way without deleting it.", Glyph.ARCHIVE, modifier)
        desk.place is Place.Folder -> Empty("This folder is empty", "Drag notes here, or start a new one.", Glyph.FOLDER, modifier, make)
        else -> Empty("No notes yet", "Start a document, or drop a Word file, a PDF or pictures on the window.", Glyph.NOTE, modifier, make)
    }
}

@Composable
private fun NoteItem(
    desk: Desk, drag: NoteDrag, covers: Covers, shell: ShellActions, note: NoteHead, next: NoteHead?, grid: Boolean, onFocus: () -> Unit,
) {
    val c = LocalColors.current
    val keys = LocalWindowInfo.current.keyboardModifiers
    val held by rememberUpdatedState(keys)
    val selected = note.uid in desk.selection
    val open = note.uid == desk.current?.uid
    var menuAt by remember { mutableStateOf<Offset?>(null) }
    val follower by rememberUpdatedState(next?.uid)
    // The upper half of a row means before it, the lower half after it.
    val target = remember(note.uid) {
        NoteDrag.Target(
            { it.notes.size == 1 && note.uid !in it.notes && !desk.searching && desk.place !is Place.Tag && desk.place != Place.Trash },
            { what, at, bounds ->
                val after = if (desk.settings.value.grid) at.x > bounds.width / 2 else at.y > bounds.height / 2
                val uid = what.notes.single()
                desk.reorder(uid, if (after) follower.takeIf { it != uid } ?: desk.shown.dropWhile { it.uid != note.uid }.drop(1).firstOrNull { it.uid != uid }?.uid else note.uid)
            },
        )
    }
    val place = remember(note.uid) { "note:${note.uid}" }
    DisposableEffect(place) { drag.register(place, target); onDispose { drag.unregister(place) } }
    val aimed = drag.over == place
    val after = aimed && if (grid) drag.pointer.x > target.bounds.center.x else drag.pointer.y > target.bounds.center.y
    val shape = RoundedCornerShape(8.dp)
    val click = {
        onFocus()
        desk.select(note.uid, toggle = if (isMac) held.isMetaPressed else held.isCtrlPressed, range = held.isShiftPressed)
    }
    Box(
        Modifier.dropTarget(target).draggedAs(drag, note.uid) {
            val uids = if (note.uid in desk.selection) desk.selection else setOf(note.uid)
            NoteDrag.Load(uids, label = if (uids.size == 1) note.shownTitle else "${uids.size} notes")
        }.onSecondaryClick(note.uid) { at -> if (note.uid !in desk.selection) desk.choose(note.uid); menuAt = at },
    ) {
        if (grid) Column(Modifier.fillMaxWidth().pressable(shape, onClick = click).padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Cover(covers, note, Modifier.fillMaxWidth().aspectRatio(0.76f), selected)
            Text(note.shownTitle, Modifier.padding(top = 7.dp), style = Type.medium, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(shortDate(note.updatedAt), style = Type.label, color = c.faint)
        } else Row(
            Modifier.fillMaxWidth().height(66.dp).pressable(shape, selected = selected, onClick = click).padding(horizontal = 9.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            Cover(covers, note, Modifier.size(38.dp, 49.dp), false)
            RowWords(desk, note, open)
        }
        if (aimed) Box(
            if (grid) Modifier.align(if (after) Alignment.CenterEnd else Alignment.CenterStart).width(2.dp).fillMaxHeight(0.8f).background(c.accent, CircleShape)
            else Modifier.align(if (after) Alignment.BottomCenter else Alignment.TopCenter).offset(y = if (after) 1.dp else (-1).dp).fillMaxWidth().height(2.dp).background(c.accent, CircleShape),
        )
        Menu(menuAt != null, { menuAt = null }, if (menuAt == null) emptyList() else noteEntries(desk, shell, desk.selection).asMenu(), at = menuAt ?: Offset.Zero)
    }
}

@Composable
private fun RowWords(desk: Desk, note: NoteHead, open: Boolean) {
    val c = LocalColors.current
    val query = desk.query.trim()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (note.colorArgb != 0 && (note.type == "TEXT" || note.type == "CHECKLIST")) Spacer(Modifier.size(8.dp).background(Color(note.colorArgb), CircleShape).border(1.dp, c.text.copy(alpha = 0.2f), CircleShape))
            Text(found(note.shownTitle, query, c.accent), Modifier.weight(1f), style = Type.strong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (note.pinned) GlyphIcon(Glyph.PIN, c.accent, size = 12.dp)
            if (note.locked) GlyphIcon(Glyph.LOCK, c.faint, size = 12.dp)
        }
        val excerpt = if (query.isEmpty() || note.locked) null else remember(note.stamp, query) { desk.library.store.words.excerpt(note.uid, query) }
        Text(
            found(excerpt ?: note.snippet.ifBlank { if (note.locked) "Locked" else kind(note) }, query, c.accent),
            style = Type.small, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        val where = if (desk.place == Place.All || desk.searching) folderPath(desk.index.folders, note.folderUid).lastOrNull() else null
        val date = if (desk.settings.value.sort in listOf(SortOrder.CREATED_ASC, SortOrder.CREATED_DESC)) note.createdAt else note.updatedAt
        Text(listOfNotNull(shortDate(date), where).joinToString("  ·  "), style = Type.label, color = c.faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** [text] with the searched words standing out. */
private fun found(text: String, query: String, color: Color): AnnotatedString = buildAnnotatedString {
    var at = 0
    while (query.isNotEmpty()) {
        val hit = text.indexOf(query, at, ignoreCase = true)
        if (hit < 0) break
        append(text, at, hit)
        withStyle(SpanStyle(color = color, fontWeight = FontWeight.SemiBold)) { append(text, hit, hit + query.length) }
        at = hit + query.length
    }
    append(text, at, text.length)
}

internal fun kind(note: NoteHead): String = when (note.type) {
    "NOTEBOOK" -> if (note.pageCount == 1) "Notebook, 1 page" else "Notebook, ${note.pageCount} pages"
    "DRAWING" -> "Canvas"
    "CHECKLIST" -> "Checklist"
    "DOCUMENT" -> "Document"
    else -> "Text note"
}

internal fun kindGlyph(type: String): Glyph = when (type) {
    "NOTEBOOK" -> Glyph.NOTEBOOK
    "DRAWING" -> Glyph.CANVAS
    "CHECKLIST" -> Glyph.CHECKLIST
    "DOCUMENT" -> Glyph.DOCUMENT
    else -> Glyph.NOTE
}

@Composable
private fun Cover(covers: Covers, note: NoteHead, modifier: Modifier, selected: Boolean) {
    val c = LocalColors.current
    val shape = RoundedCornerShape(4.dp)
    val cover = covers.of(note)
    Box(
        modifier.shadow(1.5.dp, shape, ambientColor = c.shadow, spotColor = c.shadow).clip(shape).background(if (c.dark) Color(0xff17171C) else Color.White)
            .border(if (selected) 2.dp else 1.dp, if (selected) c.accent else c.text.copy(alpha = if (c.dark) 0.14f else 0.09f), shape),
        contentAlignment = Alignment.Center,
    ) {
        when {
            note.locked -> GlyphIcon(Glyph.LOCK, c.faint, size = 18.dp)
            cover != null -> Image(cover, null, Modifier.fillMaxSize(), alignment = Alignment.TopCenter, contentScale = ContentScale.Crop, filterQuality = FilterQuality.High)
            else -> GlyphIcon(kindGlyph(note.type), c.line, size = 18.dp)
        }
    }
}

@Composable
private fun SelectionBar(desk: Desk) {
    val c = LocalColors.current
    val uids = desk.selection
    val trashed = uids.all { desk.head(it)?.deletedAt != null }
    Column {
        Divider()
        Row(Modifier.fillMaxWidth().background(c.chrome).padding(horizontal = 10.dp, vertical = 6.dp).semantics { contentDescription = "${uids.size} notes selected" },
            verticalAlignment = Alignment.CenterVertically) {
            Text("${uids.size} selected", Modifier.weight(1f).padding(start = 6.dp), style = Type.medium, color = c.text)
            if (trashed) {
                IconButton(Glyph.RESTORE, "Restore") { desk.restore(uids) }
                IconButton(Glyph.TRASH, "Delete for good", tint = c.danger) { desk.deleteForever(uids) }
            } else {
                IconButton(Glyph.PIN, "Pin to top") { desk.pin(uids, true) }
                IconButton(Glyph.MOVE, "Move to folder") { desk.dialog = DeskDialog.MoveNotes(uids) }
                IconButton(Glyph.TAG, "Tags") { desk.dialog = DeskDialog.Tags(uids) }
                IconButton(Glyph.ARCHIVE, "Archive") { desk.archive(uids, true) }
                IconButton(Glyph.TRASH, "Move to Trash") { desk.trash(uids) }
            }
        }
    }
}
