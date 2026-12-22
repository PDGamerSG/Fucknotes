package com.example.fucknotes.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.selectAll
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.fucknotes.desktop.Glyph
import com.example.fucknotes.desktop.GlyphIcon
import com.example.fucknotes.desktop.LocalColors
import com.example.fucknotes.desktop.PageSize
import com.example.fucknotes.desktop.Paper
import com.example.fucknotes.desktop.Passcode
import com.example.fucknotes.desktop.Type
import com.example.fucknotes.desktop.library.folderRows
import com.example.fucknotes.desktop.rules
import com.example.fucknotes.sync.NoteDoc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun Dialogs(desk: Desk, account: @Composable () -> Unit) {
    val dialog = desk.dialog ?: return
    fun close() { if (desk.dialog === dialog) desk.dialog = null }
    when (dialog) {
        is DeskDialog.NewPaper -> NewPaperDialog(desk, dialog.canvas, { close() })
        is DeskDialog.FolderName -> {
            val folder = desk.index.folders.firstOrNull { it.uid == dialog.uid }
            NameDialog(if (folder == null) "New folder" else "Rename folder", "Name", folder?.name.orEmpty(), if (folder == null) "Create" else "Rename", { close() }) { name ->
                if (folder == null) desk.createFolder(name, dialog.parentUid) else desk.act { desk.library.renameFolder(folder.uid, name) }
            }
        }
        is DeskDialog.NoteName -> NameDialog("Rename note", "Title", desk.head(dialog.uid)?.title.orEmpty(), "Rename", { close() }, blank = true) { desk.rename(dialog.uid, it) }
        is DeskDialog.TagName -> NameDialog("Rename tag", "Name", dialog.name, "Rename", { close() }) { name -> desk.act { desk.library.renameTag(dialog.name, name) } }
        is DeskDialog.Tags -> TagsDialog(desk, dialog.uids, { close() })
        is DeskDialog.MoveNotes -> MoveDialog(desk, dialog.uids, { close() })
        is DeskDialog.Confirm -> Modal(dialog.title, { close() }) {
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { focus.requestFocus() }
            DialogPanel(dialog.title, dialog.message, buttons = {
                // What cannot be taken back needs a hand on its own button, not only the Enter key.
                PushButton("Cancel", if (dialog.danger) Modifier.focusRequester(focus) else Modifier, onClick = { close() })
                PushButton(dialog.action, if (dialog.danger) Modifier else Modifier.focusRequester(focus), if (dialog.danger) Emphasis.DANGER else Emphasis.PRIMARY) { close(); dialog.run() }
            })
        }
        is DeskDialog.Passcode -> key(dialog) { PasscodeDialog(desk, dialog, { close() }) }
        is DeskDialog.Settings -> SettingsDialog(desk, dialog.page, { close() }, account)
    }
}

@Composable
private fun NameDialog(title: String, placeholder: String, initial: String, action: String, close: () -> Unit, blank: Boolean = false, done: (String) -> Unit) {
    val state = rememberTextFieldState(initial)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus(); state.edit { selectAll() } }
    val ok = blank || state.text.isNotBlank()
    fun finish() { if (ok) { close(); done(state.text.toString()) } }
    Modal(title, close) {
        DialogPanel(title, width = 360.dp, buttons = {
            PushButton("Cancel", onClick = close)
            PushButton(action, emphasis = Emphasis.PRIMARY, enabled = ok, onClick = { finish() })
        }) { TextInput(state, placeholder, Modifier.fillMaxWidth().focusRequester(focus), height = 34.dp, onEnter = { finish() }) }
    }
}

// ---- paper -----------------------------------------------------------------------------------------

@Composable
private fun NewPaperDialog(desk: Desk, canvas: Boolean, close: () -> Unit) {
    val c = LocalColors.current
    var paper by remember { mutableStateOf(desk.settings.value.paper) }
    val title = rememberTextFieldState()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun create() { close(); desk.create(if (canvas) "DRAWING" else "NOTEBOOK", title.text.toString(), paper) }
    val name = if (canvas) "New canvas" else "New notebook"
    Modal(name, close) {
        Row(Modifier.width(600.dp).padding(20.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Box(Modifier.size(210.dp, 290.dp).background(c.desk, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) { PaperPreview(paper, canvas) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(name, style = Type.heading, color = c.text)
                TextInput(title, "Title", Modifier.fillMaxWidth().focusRequester(focus), height = 34.dp, onEnter = { create() })
                PaperChoices(paper, canvas) { paper = it }
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    PushButton("Cancel", onClick = close)
                    PushButton("Create", emphasis = Emphasis.PRIMARY, onClick = { create() })
                }
            }
        }
    }
}

@Composable
internal fun PaperPreview(paper: Paper, canvas: Boolean) {
    val c = LocalColors.current
    val page = PageSize.decode(paper.format)
    val fit = minOf(178f / page.width, 252f / page.height)
    val size = if (canvas) Modifier.size(186.dp, 262.dp) else Modifier.size((page.width * fit).dp, (page.height * fit).dp)
    val sample = remember(paper) { NoteDoc("", paperStyle = paper.style, lineSpacingDp = paper.spacing) }
    Canvas(size.shadow(4.dp, RoundedCornerShape(3.dp), ambientColor = c.shadow, spotColor = c.shadow).background(Color(paper.color), RoundedCornerShape(3.dp)).clipToBounds()) {
        val scale = this.size.width / if (canvas) 420f else page.width
        withTransform({ scale(scale, scale, Offset.Zero) }) {
            rules(sample, Rect(0f, 0f, this.size.width / scale, this.size.height / scale), Offset.Zero, if (canvas) 0f else page.width, scale, Color(paper.lineColor))
        }
    }
}

@Composable
internal fun PaperChoices(paper: Paper, canvas: Boolean, onChange: (Paper) -> Unit) {
    Choice("Paper") { Segmented(Paper.STYLES, paper.style) { onChange(paper.copy(style = it)) } }
    if (!canvas) Choice("Size") {
        val base = paper.format.removeSuffix("_L")
        val wide = paper.format.endsWith("_L")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Segmented(Paper.FORMATS.map { it to if (it == "LETTER") "Letter" else it }, base) { onChange(paper.copy(format = it + if (wide) "_L" else "")) }
            Segmented(listOf(false to "Tall", true to "Wide"), wide) { onChange(paper.copy(format = base + if (it) "_L" else "")) }
        }
    }
    Choice("Colour") {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Paper.COLORS.forEachIndexed { i, argb -> Swatch(Color(argb), Paper.COLOR_NAMES[i], paper.color == argb) { onChange(paper.copy(color = argb)) } }
        }
    }
    if (paper.style != "PLAIN") Choice(if (paper.style == "DOTTED") "Dots" else "Lines") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Paper.LINE_COLORS.forEachIndexed { i, argb -> Swatch(Color(argb), Paper.LINE_COLOR_NAMES[i], paper.lineColor == argb) { onChange(paper.copy(lineColor = argb)) } }
            Box(Modifier.width(10.dp))
            IconButton(Glyph.MINUS, "Closer together", enabled = paper.spacing > 8, icon = 14.dp) { onChange(paper.copy(spacing = (paper.spacing - 2).coerceAtLeast(8))) }
            Text("${paper.spacing}", Modifier.width(20.dp), style = Type.small, color = LocalColors.current.muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            IconButton(Glyph.PLUS, "Further apart", enabled = paper.spacing < 48, icon = 14.dp) { onChange(paper.copy(spacing = (paper.spacing + 2).coerceAtMost(48))) }
        }
    }
}

@Composable
private fun Choice(label: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(label, style = Type.label, color = LocalColors.current.muted)
        content()
    }
}

// ---- folders and tags --------------------------------------------------------------------------------

@Composable
private fun MoveDialog(desk: Desk, uids: Set<String>, close: () -> Unit) {
    val c = LocalColors.current
    val filter = rememberTextFieldState()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val text = filter.text.toString().trim()
    val rows = remember(desk.index.folders, text) { folderRows(desk.index.folders, emptySet()).filter { it.folder.name.contains(text, ignoreCase = true) } }
    val here = uids.map { desk.head(it)?.folderUid }.distinct().singleOrNull()
    fun move(folder: String?) { close(); desk.move(uids, folder) }
    Modal("Move to folder", close) {
        DialogPanel(if (uids.size == 1) "Move note to…" else "Move ${uids.size} notes to…", width = 360.dp, buttons = {
            PushButton("New folder…", emphasis = Emphasis.QUIET) { desk.dialog = DeskDialog.FolderName(null, null) }
            PushButton("Cancel", onClick = close)
        }) {
            TextInput(filter, "Find a folder", Modifier.fillMaxWidth().focusRequester(focus), Glyph.SEARCH, onEnter = { rows.firstOrNull()?.let { move(it.folder.uid) } })
            LazyColumn(Modifier.fillMaxWidth().height(230.dp)) {
                if (text.isEmpty()) item { FolderChoice("No folder", Glyph.INBOX, 0, here == null && uids.size == 1) { move(null) } }
                items(rows, key = { it.folder.uid }) { row -> FolderChoice(row.folder.name.ifBlank { "Untitled folder" }, Glyph.FOLDER, if (text.isEmpty()) row.depth else 0, here == row.folder.uid) { move(row.folder.uid) } }
                if (rows.isEmpty()) item { Text(if (text.isEmpty()) "You have no folders yet." else "No folder is called that.", Modifier.padding(10.dp), style = Type.body, color = c.muted) }
            }
        }
    }
}

@Composable
private fun FolderChoice(name: String, glyph: Glyph, depth: Int, current: Boolean, pick: () -> Unit) {
    val c = LocalColors.current
    Row(Modifier.fillMaxWidth().height(32.dp).pressable(onClick = pick).padding(start = (8 + depth * 16).dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        GlyphIcon(glyph, c.muted, size = 16.dp)
        Text(name, Modifier.weight(1f), style = Type.body, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (current) GlyphIcon(Glyph.CHECK, c.accent, size = 15.dp)
    }
}

@Composable
private fun TagsDialog(desk: Desk, uids: Set<String>, close: () -> Unit) {
    val c = LocalColors.current
    val state = rememberTextFieldState()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val notes = uids.mapNotNull(desk::head)
    val all = remember(desk.index) { desk.index.notes.flatMap { it.tags }.distinctBy { it.lowercase() }.sortedWith(String.CASE_INSENSITIVE_ORDER) }
    val typed = state.text.toString().trim().removePrefix("#")
    fun add() { if (typed.isNotEmpty()) { desk.act { desk.library.addTag(uids, typed) }; state.setTextAndPlaceCursorAtEnd("") } }
    Modal("Tags", close) {
        DialogPanel(if (notes.size == 1) "Tags" else "Tags of ${notes.size} notes", width = 380.dp, buttons = { PushButton("Done", emphasis = Emphasis.PRIMARY, onClick = close) }) {
            TextInput(state, "Add a tag and press Enter", Modifier.fillMaxWidth().focusRequester(focus), Glyph.TAG, height = 34.dp, onEnter = { add() })
            if (all.isEmpty()) Text("Tags gather notes from different folders. You can find them in the sidebar.", style = Type.body, color = c.muted)
            FlowRow(Modifier.heightIn(max = 220.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (tag in all.filter { it.contains(typed, ignoreCase = true) }) {
                    val on = notes.isNotEmpty() && notes.all { note -> note.tags.any { it.equals(tag, true) } }
                    Row(
                        Modifier.height(28.dp).pressable(RoundedCornerShape(14.dp), selected = on) { desk.act { if (on) desk.library.removeTag(uids, tag) else desk.library.addTag(uids, tag) } }
                            .border(1.dp, if (on) c.accent else c.line, RoundedCornerShape(14.dp)).padding(horizontal = 11.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (on) GlyphIcon(Glyph.CHECK, c.accent, size = 13.dp)
                        Text(tag, style = Type.medium, color = c.text)
                    }
                }
            }
        }
    }
}

// ---- passcode ----------------------------------------------------------------------------------------

@Composable
private fun PasscodeDialog(desk: Desk, dialog: DeskDialog.Passcode, close: () -> Unit) {
    val c = LocalColors.current
    val scope = rememberCoroutineScope()
    val stored = desk.settings.value.passcode
    val first = stored.isEmpty() || dialog.renew
    val code = rememberTextFieldState()
    val again = rememberTextFieldState()
    val focus = remember { FocusRequester() }
    val second = remember { FocusRequester() }
    var problem by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun finish() {
        val typed = code.text.toString()
        when {
            checking -> Unit
            first && typed.length < 4 -> problem = "Use at least 4 characters."
            first && again.text.isEmpty() -> second.requestFocus()
            first && again.text.toString() != typed -> problem = "The two do not match."
            else -> {
                checking = true
                scope.launch {
                    val right = withContext(Dispatchers.Default) { if (first) true else Passcode.matches(typed, stored) }
                    checking = false
                    if (!right) { problem = "That is not the passcode."; code.setTextAndPlaceCursorAtEnd(""); return@launch }
                    if (first) { val hash = withContext(Dispatchers.Default) { Passcode.hash(typed) }; desk.settings.update { copy(passcode = hash) } }
                    close()
                    dialog.then()
                }
            }
        }
    }
    Modal("Passcode", close) {
        DialogPanel(if (first) "Set a passcode" else "Locked note", dialog.reason, buttons = {
            PushButton("Cancel", onClick = close)
            PushButton(if (first) "Set passcode" else "Unlock", emphasis = Emphasis.PRIMARY, enabled = code.text.isNotEmpty() && !checking, onClick = { finish() })
        }) {
            SecretInput(code, "Passcode", focus, { finish() })
            if (first) {
                SecretInput(again, "Passcode once more", second, { finish() })
                Text("The passcode hides locked notes in this app. It does not encrypt them, and other devices keep a lock of their own.", style = Type.small, color = c.muted)
            }
            if (problem.isNotEmpty()) Text(problem, style = Type.small, color = c.danger)
        }
    }
}

@Composable
private fun SecretInput(state: TextFieldState, label: String, focus: FocusRequester, onEnter: () -> Unit) {
    val c = LocalColors.current
    BasicSecureTextField(
        state, Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = label }, textStyle = Type.body.copy(color = c.text), cursorBrush = SolidColor(c.accent),
        keyboardOptions = EnterActs, onKeyboardAction = KeyboardActionHandler { onEnter() },
        decorator = { field ->
            Box(Modifier.fillMaxWidth().height(34.dp).background(if (c.dark) c.rail else c.chrome, ControlShape).border(1.dp, c.line, ControlShape).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
                if (state.text.isEmpty()) Text(label, style = Type.body, color = c.faint)
                field()
            }
        },
    )
}
