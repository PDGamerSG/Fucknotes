package com.example.fucknotes.desktop.edit

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.placeCursorAtEnd
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import com.example.fucknotes.desktop.LocalColors
import com.example.fucknotes.desktop.ReaderAssets
import com.example.fucknotes.desktop.ReaderZoom
import com.example.fucknotes.desktop.interfaceFont
import com.example.fucknotes.desktop.library.NoteSession

/** A text note, written in place. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TextEditor(
    session: NoteSession, assets: ReaderAssets, zoom: ReaderZoom, night: Boolean, readOnly: Boolean, focus: FocusRequester, actions: AttachmentActions?,
) {
    val note by session.note.collectAsState()
    val generation by session.generation.collectAsState()
    val field = remember { TextFieldState(note.body) }
    /** The version [field] grew from. */
    var from by remember { mutableIntStateOf(session.generation.value) }
    /** Keeps [text]. False when another device's version came first, which is then the one to go on from. */
    fun keep(text: String): Boolean {
        if (session.edit(from) { it.copy(body = text) }) return true
        from = session.generation.value
        return false
    }
    fun refill() {
        from = session.generation.value
        val body = session.note.value.body
        if (body == field.text.toString()) return
        // The caret stays where it was as far as the new text allows. Undo ends here: a step further
        // back would take the other device's work away.
        field.edit {
            val was = selection
            replace(0, length, body)
            selection = TextRange(was.start.coerceAtMost(length), was.end.coerceAtMost(length))
        }
        field.undoState.clearHistory()
    }
    LaunchedEffect(generation) {
        refill()
        // Undo and redo do not pass through the transformation below.
        snapshotFlow { field.text.toString() }.collect { if (it != session.note.value.body && !keep(it)) refill() }
    }
    DisposableEffect(Unit) { onDispose { field.text.toString().let { if (it != session.note.value.body) keep(it) } } }
    LaunchedEffect(Unit) { if (note.body.isEmpty() && !readOnly) focus.requestFocus() }
    // Runs with the key itself, so every letter is in the note before the next one comes.
    val written = remember {
        InputTransformation {
            val text = toString()
            if (text != originalText.toString() && !keep(text)) replace(0, length, session.note.value.body)
        }
    }
    val colors = remember(note.colorArgb, night) { SheetColors(note, night) }
    val style = TextStyle(fontFamily = interfaceFont, color = colors.ink, fontSize = (15.5f * zoom.value).sp, lineHeight = (24.5f * zoom.value).sp)
    Sheet(note, night, assets, zoom, actions, onEmptyClick = {
        if (!readOnly) {
            // Below the last line is where the writing goes on.
            field.edit { placeCursorAtEnd() }
            focus.requestFocus()
        }
    }) {
        BasicTextField(
            field, Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = "Note text" },
            readOnly = readOnly, inputTransformation = written, textStyle = style, cursorBrush = SolidColor(LocalColors.current.accent),
            decorator = { text ->
                Box {
                    if (field.text.isEmpty() && note.media.isEmpty()) Text(if (readOnly) "This note is empty." else "Write something…", style = style, color = colors.ink.copy(alpha = 0.4f))
                    text()
                }
            },
        )
    }
}
