package com.example.fucknotes.desktop.edit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.fucknotes.desktop.ChecklistRow
import com.example.fucknotes.desktop.Glyph
import com.example.fucknotes.desktop.GlyphIcon
import com.example.fucknotes.desktop.LocalColors
import com.example.fucknotes.desktop.ReaderAssets
import com.example.fucknotes.desktop.ReaderZoom
import com.example.fucknotes.desktop.Type
import com.example.fucknotes.desktop.encodeRows
import com.example.fucknotes.desktop.interfaceFont
import com.example.fucknotes.desktop.library.NoteSession
import com.example.fucknotes.desktop.rowsOf
import com.example.fucknotes.desktop.ui.Shortcut
import com.example.fucknotes.desktop.ui.isMac
import com.example.fucknotes.desktop.ui.pressable

/** The lines of a checklist and every change to them, with undo across all of them. */
internal class ChecklistState(private val session: NoteSession, private val clock: () -> Long = System::currentTimeMillis) {
    var rows by mutableStateOf(emptyList<ChecklistRow>())
        private set
    /** Where the caret should go: a line and a place in it. */
    var wanted by mutableStateOf<Pair<String, Int>?>(null)
    private var from = 0
    private val undo = ArrayDeque<List<ChecklistRow>>()
    private val redo = ArrayDeque<List<ChecklistRow>>()
    private var typed: String? = null
    private var typedAt = 0L

    init { refill() }

    /** Takes the note as it is now, after another device changed it. */
    fun refill() {
        from = session.generation.value
        rows = rowsOf(session.note.value.checklistJson)
        undo.clear(); redo.clear(); typed = null
    }

    private fun put(next: List<ChecklistRow>): Boolean {
        if (!session.edit(from) { it.copy(checklistJson = encodeRows(next)) }) { refill(); return false }
        rows = next
        return true
    }

    /** One step of undo, except that a run of typing in one line ([typing]) is one step together. */
    private fun change(next: List<ChecklistRow>, typing: String? = null) {
        if (next == rows) return
        val before = rows
        val together = typing != null && typing == typed && clock() - typedAt < 1_200
        if (!put(next)) return
        if (!together) { undo.addLast(before); if (undo.size > 200) undo.removeFirst() }
        redo.clear()
        typed = typing
        typedAt = clock()
    }

    fun undo() { undo.removeLastOrNull()?.let { val now = rows; if (put(it)) redo.addLast(now); typed = null } }
    fun redo() { redo.removeLastOrNull()?.let { val now = rows; if (put(it)) undo.addLast(now); typed = null } }

    fun type(id: String, text: String) {
        val lines = text.split('\n')
        if (lines.size == 1) return change(rows.map { if (it.id == id) it.copy(text = text) else it }, typing = id)
        // Pasted lines become items of their own.
        val at = rows.indexOfFirst { it.id == id }
        if (at < 0) return
        val added = lines.drop(1).map { ChecklistRow(text = it) }
        change(rows.toMutableList().apply { this[at] = this[at].copy(text = lines[0]); addAll(at + 1, added) })
        wanted = added.last().id to added.last().text.length
    }

    fun toggle(id: String) = change(rows.map { if (it.id == id) it.copy(checked = !it.checked) else it })

    fun split(id: String, caret: Int) {
        val at = rows.indexOfFirst { it.id == id }
        val row = rows.getOrNull(at) ?: return
        val cut = caret.coerceIn(0, row.text.length)
        val next = ChecklistRow(text = row.text.substring(cut))
        change(rows.toMutableList().apply { this[at] = row.copy(text = row.text.substring(0, cut)); add(at + 1, next) })
        wanted = next.id to 0
    }

    /** Backspace at the start of a line joins it to the one above. */
    fun join(id: String): Boolean {
        val at = rows.indexOfFirst { it.id == id }
        if (at <= 0) return if (at == 0 && rows[0].text.isEmpty() && rows.size > 1) { remove(id); true } else false
        val above = rows[at - 1]
        change(rows.toMutableList().apply { this[at - 1] = above.copy(text = above.text + rows[at].text); removeAt(at) })
        wanted = above.id to above.text.length
        return true
    }

    fun remove(id: String) {
        val at = rows.indexOfFirst { it.id == id }
        if (at < 0) return
        change(rows.filter { it.id != id })
        (rows.getOrNull(at) ?: rows.lastOrNull())?.let { wanted = it.id to it.text.length }
    }

    fun add() {
        val row = ChecklistRow(text = "")
        change(rows + row)
        wanted = row.id to 0
    }

    fun move(id: String, by: Int) {
        val at = rows.indexOfFirst { it.id == id }
        val to = (at + by).coerceIn(0, rows.lastIndex.coerceAtLeast(0))
        if (at < 0 || to == at) return
        change(rows.toMutableList().apply { add(to, removeAt(at)) })
    }

    fun step(id: String, by: Int): Boolean {
        val to = rows.getOrNull(rows.indexOfFirst { it.id == id } + by) ?: return false
        wanted = to.id to to.text.length
        return true
    }

    fun clearDone() = change(rows.filterNot { it.checked })
}

@Composable
internal fun ChecklistEditor(session: NoteSession, assets: ReaderAssets, zoom: ReaderZoom, night: Boolean, readOnly: Boolean, actions: AttachmentActions?) {
    val note by session.note.collectAsState()
    val generation by session.generation.collectAsState()
    val list = remember { ChecklistState(session) }
    LaunchedEffect(generation) { if (generation != 0) list.refill() }
    LaunchedEffect(Unit) { if (list.rows.isEmpty() && !readOnly) list.add() }
    val colors = remember(note.colorArgb, night) { SheetColors(note, night) }
    val done = list.rows.count { it.checked }
    val keys = { event: KeyEvent ->
        when {
            readOnly -> false
            Shortcut(Key.Z, "Z").matches(event) -> { list.undo(); true }
            Shortcut(Key.Z, "Z", shift = true).matches(event) || (!isMac && Shortcut(Key.Y, "Y").matches(event)) -> { list.redo(); true }
            else -> false
        }
    }
    Sheet(note, night, assets, zoom, actions, onEmptyClick = { if (!readOnly) list.rows.lastOrNull()?.takeIf { it.text.isEmpty() }?.let { list.wanted = it.id to 0 } ?: list.add() }) {
        Column(Modifier.onPreviewKeyEvent(keys)) {
            if (list.rows.size > 1) Row(Modifier.fillMaxWidth().padding(bottom = 14.dp, start = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("$done of ${list.rows.size} done", Modifier.weight(1f), style = Type.small, color = colors.ink.copy(alpha = 0.55f))
                if (done > 0 && !readOnly) Text("Remove done", Modifier.pressable(onClick = list::clearDone).padding(horizontal = 8.dp, vertical = 3.dp), style = Type.small, color = colors.ink.copy(alpha = 0.7f))
            }
            for (row in list.rows) key(row.id) { Line(list, row, colors, zoom.value, readOnly) }
            if (list.rows.isEmpty() && readOnly) Text("This checklist is empty.", style = Type.body, color = colors.ink.copy(alpha = 0.5f))
            if (!readOnly) Row(
                Modifier.padding(start = 20.dp, top = 4.dp).pressable(onClick = list::add).padding(start = 5.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                GlyphIcon(Glyph.PLUS, colors.ink.copy(alpha = 0.5f), size = 17.dp)
                Text("Add item", color = colors.ink.copy(alpha = 0.55f), style = Type.body)
            }
        }
    }
}

@Composable
private fun Line(list: ChecklistState, row: ChecklistRow, colors: SheetColors, zoom: Float, readOnly: Boolean) {
    val accent = LocalColors.current.accent
    val focus = remember { FocusRequester() }
    val field = remember { TextFieldState(row.text) }
    fun kept() = list.rows.firstOrNull { it.id == row.id }?.text
    // The line was changed from outside: by undo, a line joined to it, or another device.
    LaunchedEffect(row.text) {
        val text = kept()
        if (text != null && text != field.text.toString()) field.edit {
            val was = selection.start
            replace(0, length, text)
            selection = TextRange(was.coerceAtMost(length))
        }
    }
    // Runs with the key itself. The list may keep something else, as when pasted lines become items.
    val written = remember {
        InputTransformation {
            val text = toString()
            if (text != originalText.toString()) {
                list.type(row.id, text)
                kept()?.let { if (it != text) replace(0, length, it) }
            }
        }
    }
    LaunchedEffect(list.wanted) {
        val (id, at) = list.wanted ?: return@LaunchedEffect
        if (id != row.id) return@LaunchedEffect
        field.edit { selection = TextRange(at.coerceAtMost(length)) }
        focus.requestFocus()
        list.wanted = null
    }
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    var height by remember { mutableFloatStateOf(30f) }
    var dragged by remember { mutableFloatStateOf(0f) }
    var held by remember { mutableStateOf(false) }
    val style = TextStyle(
        fontFamily = interfaceFont, fontSize = (15.5f * zoom).sp, lineHeight = (22f * zoom).sp,
        color = if (row.checked) colors.ink.copy(alpha = 0.5f) else colors.ink, textDecoration = if (row.checked) TextDecoration.LineThrough else null,
    )
    val line by rememberUpdatedState(row)
    Row(
        Modifier.zIndex(if (held) 1f else 0f).graphicsLayer { translationY = dragged }.onSizeChanged { height = it.height.toFloat() }.fillMaxWidth().hoverable(source)
            .then(if (held) Modifier.background(colors.paper, RoundedCornerShape(6.dp)) else Modifier).padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(20.dp).alpha(if ((hovered || held) && !readOnly) 1f else 0f).pointerHoverIcon(PointerIcon.Hand).then(if (readOnly) Modifier else Modifier.pointerInput(row.id) {
            detectDragGestures(onDragStart = { held = true }, onDragEnd = { held = false; dragged = 0f }, onDragCancel = { held = false; dragged = 0f }) { change, by ->
                change.consume()
                dragged += by.y
                // Past half a line the neighbours change places, and the row keeps under the pointer.
                while (dragged > height * 0.6f && list.rows.last().id != line.id) { list.move(line.id, 1); dragged -= height }
                while (dragged < -height * 0.6f && list.rows.first().id != line.id) { list.move(line.id, -1); dragged += height }
            }
        }).semantics { contentDescription = "Drag to reorder" }, contentAlignment = Alignment.Center) { GlyphIcon(Glyph.GRIP, colors.ink.copy(alpha = 0.4f), size = 14.dp) }
        Box(
            Modifier.padding(start = 4.dp, end = 10.dp).size(20.dp).pressable(RoundedCornerShape(6.dp), !readOnly, role = Role.Checkbox) { list.toggle(row.id) }
                .background(if (row.checked) accent else Color.Transparent, RoundedCornerShape(6.dp))
                .border(1.5.dp, if (row.checked) accent else colors.ink.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
                .semantics { contentDescription = if (row.checked) "Done: ${row.text}" else "To do: ${row.text}" },
            contentAlignment = Alignment.Center,
        ) { if (row.checked) GlyphIcon(Glyph.CHECK, if (LocalColors.current.dark) Color.Black else Color.White, size = 13.dp) }
        BasicTextField(
            field,
            Modifier.weight(1f).focusRequester(focus).onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || readOnly || event.isMetaPressed || event.isCtrlPressed) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.Enter, Key.NumPadEnter -> { list.split(row.id, field.selection.start); true }
                    Key.Backspace -> if (field.selection.start == 0 && field.selection.collapsed) list.join(row.id) else false
                    Key.DirectionUp -> if (event.isAltPressed) { list.move(row.id, -1); true } else list.step(row.id, -1)
                    Key.DirectionDown -> if (event.isAltPressed) { list.move(row.id, 1); true } else list.step(row.id, 1)
                    else -> false
                }
            }.semantics { contentDescription = "Item" },
            readOnly = readOnly, inputTransformation = written, textStyle = style, cursorBrush = SolidColor(accent),
        )
        if (!readOnly) Box(Modifier.alpha(if (hovered) 1f else 0f)) {
            Box(Modifier.size(24.dp).pressable(label = "Remove item") { list.remove(row.id) }.semantics { contentDescription = "Remove item" }, contentAlignment = Alignment.Center) {
                GlyphIcon(Glyph.CLOSE, colors.ink.copy(alpha = 0.45f), size = 13.dp)
            }
        }
        Spacer(Modifier.height(1.dp))
    }
}
