package com.example.fucknotes.desktop.edit

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.sp
import com.example.fucknotes.desktop.LocalColors
import com.example.fucknotes.desktop.ReaderAssets
import com.example.fucknotes.desktop.ReaderZoom
import com.example.fucknotes.desktop.interfaceFont
import com.example.fucknotes.desktop.library.NoteSession

/** A text note, written in place. */
@Composable
internal fun TextEditor(
    session: NoteSession, assets: ReaderAssets, zoom: ReaderZoom, night: Boolean, readOnly: Boolean, focus: FocusRequester, actions: AttachmentActions?,
) {
    val note by session.note.collectAsState()
    val generation by session.generation.collectAsState()
    var field by remember { mutableStateOf(TextFieldValue(note.body)) }
    /** The version [field] grew from. */
    var from by remember { mutableIntStateOf(session.generation.value) }
    fun refill() {
        from = session.generation.value
        val body = session.note.value.body
        // The caret stays where it was as far as the new text allows.
        if (body != field.text) field = TextFieldValue(body, TextRange(field.selection.start.coerceAtMost(body.length), field.selection.end.coerceAtMost(body.length)))
    }
    LaunchedEffect(generation) { refill() }
    LaunchedEffect(Unit) { if (note.body.isEmpty() && !readOnly) focus.requestFocus() }
    val colors = remember(note.colorArgb, night) { SheetColors(note, night) }
    val style = TextStyle(fontFamily = interfaceFont, color = colors.ink, fontSize = (15.5f * zoom.value).sp, lineHeight = (24.5f * zoom.value).sp)
    Sheet(note, night, assets, zoom, actions, onEmptyClick = { if (!readOnly) focus.requestFocus() }) {
        BasicTextField(
            field,
            onValueChange = { next ->
                if (next.text == field.text || session.edit(from) { it.copy(body = next.text) }) field = next else refill()
            },
            Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = "Note text" },
            readOnly = readOnly, textStyle = style, cursorBrush = SolidColor(LocalColors.current.accent),
            decorationBox = { text ->
                Box {
                    if (field.text.isEmpty() && note.media.isEmpty()) Text(if (readOnly) "This note is empty." else "Write something…", style = style, color = colors.ink.copy(alpha = 0.4f))
                    text()
                }
            },
        )
    }
}
