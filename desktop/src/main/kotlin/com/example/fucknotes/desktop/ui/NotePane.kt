package com.example.fucknotes.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.fucknotes.desktop.Glyph
import com.example.fucknotes.desktop.GlyphIcon
import com.example.fucknotes.desktop.LocalColors
import com.example.fucknotes.desktop.LocalMagnification
import com.example.fucknotes.desktop.NoteHead
import com.example.fucknotes.desktop.ReaderAssets
import com.example.fucknotes.desktop.Type
import com.example.fucknotes.desktop.edit.AttachmentActions
import com.example.fucknotes.desktop.edit.ChecklistEditor
import com.example.fucknotes.desktop.edit.DesktopDocumentHost
import com.example.fucknotes.desktop.edit.DocumentPane
import com.example.fucknotes.desktop.edit.InkPane
import com.example.fucknotes.desktop.edit.TextEditor
import com.example.fucknotes.desktop.files.FileDialogs
import com.example.fucknotes.desktop.files.NoteFiles
import com.example.fucknotes.desktop.isInk
import com.example.fucknotes.desktop.library.NoteSession
import com.example.fucknotes.desktop.library.Place
import com.example.fucknotes.desktop.library.folderPath
import com.example.fucknotes.desktop.night
import com.example.fucknotes.document.ui.DocumentController
import com.example.fucknotes.sync.MediaRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.nameWithoutExtension
import kotlin.math.roundToInt

/** Everything the editors share for as long as a library is open. */
internal class Workbench(val desk: Desk, val assets: ReaderAssets, val dialogs: FileDialogs, val files: NoteFiles, val author: String)

/** Tabs stay alive for a while after the user has turned to another one, so their undo and their place survive. */
private const val LIVE_TABS = 4

@Composable
internal fun NotePanes(bench: Workbench, shell: ShellActions, modifier: Modifier = Modifier) {
    val desk = bench.desk
    val c = LocalColors.current
    val front = desk.current
    val recent = remember { mutableStateListOf<Int>() }
    LaunchedEffect(front?.id) { front?.let { recent.remove(it.id); recent.add(0, it.id); while (recent.size > LIVE_TABS) recent.removeAt(recent.lastIndex) } }
    Box(modifier.background(c.desk)) {
        if (front == null) return@Box Empty(
            "No note open", "Pick one from the list, or start something new.", Glyph.NOTE, Modifier.fillMaxSize(),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PushButton("New document", glyph = Glyph.DOCUMENT, emphasis = Emphasis.PRIMARY) { desk.create("DOCUMENT") }
                PushButton("New notebook", glyph = Glyph.NOTEBOOK) { desk.dialog = DeskDialog.NewPaper(canvas = false) }
            }
        }
        for (tab in desk.tabs) if (tab.id == front.id || tab.id in recent) key(tab.id, tab.uid) {
            val shown = tab.id == front.id
            // A tab in the back is measured but not placed: it takes no clicks and costs no drawing.
            Box(Modifier.fillMaxSize().layout { measurable, constraints ->
                val pane = measurable.measure(constraints)
                layout(pane.width, pane.height) { if (shown) pane.place(0, 0) }
            }) { NotePane(bench, shell, tab, shown) }
        }
    }
}

@Composable
private fun NotePane(bench: Workbench, shell: ShellActions, tab: Tab, front: Boolean) {
    val desk = bench.desk
    val head = desk.head(tab.uid) ?: return
    if (!desk.canRead(head)) {
        Column(Modifier.fillMaxSize()) {
            NoteBar(bench, shell, head, null, front)
            if (desk.canUnlock(head)) Empty("This note is locked", "", Glyph.LOCK, Modifier.weight(1f).fillMaxWidth()) {
                PushButton("Unlock", glyph = Glyph.UNLOCK, emphasis = Emphasis.PRIMARY) { desk.unlock(head.uid) }
            } else Empty("This note is locked", "It was locked on another device. Open it there, or take its lock off to read it here.", Glyph.LOCK, Modifier.weight(1f).fillMaxWidth())
        }
        return
    }
    val session by produceState<NoteSession?>(null, tab.uid) {
        val opened = withContext(NonCancellable) { desk.library.open(tab.uid) } ?: return@produceState
        value = opened
        try { awaitCancellation() } finally { desk.release(tab.uid) }
    }
    Column(Modifier.fillMaxSize()) {
        NoteBar(bench, shell, head, session, front)
        session?.let { Editor(bench, it, tab, head, front) }
    }
}

@Composable
private fun Editor(bench: Workbench, session: NoteSession, tab: Tab, head: NoteHead, front: Boolean) {
    val desk = bench.desk
    val scope = rememberCoroutineScope()
    val night = head.night(LocalColors.current.dark)
    val readOnly = head.deletedAt != null
    val zoom = desk.zoom(tab)
    val focus = remember { FocusRequester() }
    var document by remember { mutableStateOf<DocumentController?>(null) }
    val host = remember(session) {
        if (head.type != "DOCUMENT") null
        else DesktopDocumentHost(desk.library.store, scope, bench.dialogs, session.note.value.title, bench.author, { desk.say(it, problem = true) })
    }
    val magnification = LocalMagnification.current
    if (front) {
        LaunchedEffect(document, magnification) { magnification.collect { by -> document?.let { it.setZoom(it.zoom * by) } ?: zoom.change(by) } }
        DisposableEffect(document) {
            val editor = object : OpenEditor {
                override val headingPages: Map<String, Int> get() = document?.outline.orEmpty().associate { it.blockId to it.page }
                override fun take(pictures: List<Path>): Boolean {
                    val document = document
                    when {
                        readOnly -> return false
                        document != null && host != null -> desk.act { for (path in pictures) host.keep(withContext(Dispatchers.IO) { Files.readAllBytes(path) }, path.nameWithoutExtension)?.let(document::perform) }
                        head.type == "TEXT" || head.type == "CHECKLIST" -> desk.act { bench.files.attach(session, pictures) }
                        else -> return false
                    }
                    return true
                }
                override fun zoom(by: Float?) {
                    val document = document
                    if (document != null) document.setZoom(if (by == null) 1f else document.zoom * by)
                    else if (by == null) zoom.reset() else zoom.change(by)
                }
            }
            desk.editor = editor
            onDispose { if (desk.editor === editor) desk.editor = null }
        }
    }
    val actions = remember(session) {
        object : AttachmentActions {
            override fun remove(ref: MediaRef) = session.edit { note -> note.copy(media = note.media - ref) }
            override fun play(ref: MediaRef) { desk.act { bench.files.play(ref) } }
        }
    }.takeUnless { readOnly }
    if (readOnly) TrashBanner(desk, head.uid)
    when {
        head.isInk -> InkPane(session, bench.assets, zoom, night, readOnly, Modifier.fillMaxSize())
        host != null -> DocumentPane(session, host, night, readOnly) { document = it }
        head.type == "CHECKLIST" -> ChecklistEditor(session, bench.assets, zoom, night, readOnly, actions)
        else -> TextEditor(session, bench.assets, zoom, night, readOnly, focus, actions)
    }
}

@Composable
private fun TrashBanner(desk: Desk, uid: String) {
    val c = LocalColors.current
    Row(Modifier.fillMaxWidth().background(c.selected).padding(horizontal = 18.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlyphIcon(Glyph.TRASH, c.muted, size = 15.dp)
        Text("This note is in the Trash. Restore it to make changes.", Modifier.weight(1f), style = Type.body, color = c.text)
        PushButton("Restore") { desk.restore(setOf(uid)) }
        PushButton("Delete for good", emphasis = Emphasis.QUIET) { desk.deleteForever(setOf(uid)) }
    }
}

/** The title, where the note lives, and what can be done to it. */
@Composable
private fun NoteBar(bench: Workbench, shell: ShellActions, head: NoteHead, session: NoteSession?, front: Boolean) {
    val desk = bench.desk
    val c = LocalColors.current
    var menu by remember { mutableStateOf(false) }
    var export by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().height(44.dp).background(c.chrome).padding(start = 16.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (session != null && head.deletedAt == null) TitleField(session, Modifier.weight(1f, fill = false))
            else Text(head.title.ifBlank { "Untitled" }, style = Type.heading, color = c.text, maxLines = 1)
            val path = folderPath(desk.index.folders, head.folderUid)
            if (path.isNotEmpty() && desk.place !is Place.Folder) Text(path.joinToString(" / "),
                Modifier.widthIn(max = 200.dp).pressable { head.folderUid?.let { desk.go(Place.Folder(it)) } }.padding(horizontal = 6.dp, vertical = 2.dp), style = Type.small, color = c.faint, maxLines = 1)
            if (session != null) SavedState(session)
        }
        if (session != null && front && head.type != "DOCUMENT" && !head.isInk) {
            val zoom = desk.current?.let(desk::zoom)
            if (zoom != null && zoom.value != 1f) Text("${(zoom.value * 100).roundToInt()}%", Modifier.pressable(label = "Actual size") { zoom.reset() }.padding(horizontal = 8.dp, vertical = 4.dp), style = Type.small, color = c.muted)
        }
        if (head.deletedAt == null) {
            if (session != null && (head.type == "TEXT" || head.type == "CHECKLIST")) IconButton(Glyph.IMAGE, "Add pictures") { desk.act { bench.files.attachPictures(session) } }
            IconButton(if (head.pinned) Glyph.PIN_OFF else Glyph.PIN, if (head.pinned) "Unpin" else "Pin to top", selected = head.pinned) { desk.pin(setOf(head.uid), !head.pinned) }
            Box {
                IconButton(Glyph.EXPORT, "Save as PDF, export or print", enabled = session != null, selected = export) { export = true }
                Menu(export, { export = false }, exportFormats(head.type).map { format -> MenuItem.Action(format.label) { shell.export(head.uid, format) } } +
                    MenuItem.Line + MenuItem.Action("Print…", Glyph.PRINT, Shortcut(Key.P, "P").label) { shell.print(head.uid) }, alignEnd = true)
            }
        }
        Box {
            IconButton(Glyph.MORE, "More", selected = menu) { menu = true }
            Menu(menu, { menu = false }, if (menu) listOf(MenuItem.Header("Edited ${longDate(head.updatedAt)}")) + noteEntries(desk, shell, setOf(head.uid)).asMenu() else emptyList(), alignEnd = true)
        }
    }
    Divider()
}

/** Said only when it matters: for a moment while something is unsaved for long, and when saving fails. */
@Composable
private fun SavedState(session: NoteSession) {
    val c = LocalColors.current
    val failure by session.failure.collectAsState()
    if (failure != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        GlyphIcon(Glyph.ALERT, c.danger, size = 14.dp)
        Text("Not saved, trying again: $failure", style = Type.small, color = c.danger, maxLines = 1)
    }
}

@Composable
private fun TitleField(session: NoteSession, modifier: Modifier) {
    val c = LocalColors.current
    val note by session.note.collectAsState()
    val field = remember(session) { TextFieldState(note.title) }
    // Renamed elsewhere: in a dialog, or on another device.
    LaunchedEffect(session, note.title) { session.note.value.title.let { if (it != field.text.toString()) field.setTextAndPlaceCursorAtEnd(it) } }
    // Undo and redo do not pass through the transformation below.
    LaunchedEffect(session) { snapshotFlow { field.text.toString() }.collect { text -> session.edit { it.copy(title = text) } } }
    val written = remember(session) {
        InputTransformation {
            val text = toString().replace('\n', ' ')
            if (text != toString()) replace(0, length, text)
            if (text != originalText.toString()) session.edit { it.copy(title = text) }
        }
    }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    BasicTextField(
        field,
        modifier.width(androidx.compose.foundation.layout.IntrinsicSize.Max).widthIn(min = 120.dp).onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown && (it.key == Key.Enter || it.key == Key.Escape)) { focus.clearFocus(); true } else false
        }.semantics { contentDescription = "Title" },
        inputTransformation = written, lineLimits = TextFieldLineLimits.SingleLine, textStyle = Type.heading.copy(color = c.text), cursorBrush = SolidColor(c.accent),
        decorator = { shown -> Box { if (field.text.isEmpty()) Text("Untitled", style = Type.heading, color = c.faint); shown() } },
    )
    Spacer(Modifier.width(1.dp))
}
