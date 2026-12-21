package com.example.fucknotes.document.ui.engine

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.editableText
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.insertTextAtCursor
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setSelection
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.textSelectionRange
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Constraints
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.edit.DocPosition
import com.example.fucknotes.document.edit.DocSelection
import com.example.fucknotes.document.edit.length
import com.example.fucknotes.document.edit.locate
import com.example.fucknotes.document.edit.selectBlock
import kotlin.math.roundToInt

/** To a screen reader the desk is a text field with the paragraph of the caret in it. */
internal fun Modifier.deskSemantics(editing: Editing) = semantics {
    contentDescription = "Document"
    val state = editing.state
    val paragraph = state.document.locate(state.caret.block)?.block as? Paragraph
    editableText = AnnotatedString(paragraph?.text.orEmpty())
    val within = paragraph != null && state.selection.anchor.block == paragraph.id
    textSelectionRange = TextRange(if (within) state.selection.anchor.offset else 0, if (paragraph != null) state.caret.offset else 0)
    if (!editing.readOnly) insertTextAtCursor { editing.type(it.text); true }
    setSelection { start, end, _ ->
        if (paragraph == null || start !in 0..paragraph.text.length || end !in 0..paragraph.text.length) false
        else { editing.select(DocSelection(DocPosition(paragraph.id, start), DocPosition(paragraph.id, end))); true }
    }
    onClick("Edit") { editing.focusPage(); true }
}

private class Readable(val id: String, val page: Int, val box: Rect, val text: String, val heading: Boolean, val checked: Boolean?)

private fun Editing.readable(): List<Readable> {
    val shown = geometry ?: return emptyList()
    val found = ArrayList<Readable>()
    for (page in view.visible) {
        val sheet = shown.layout.pages.getOrNull(page) ?: continue
        fun add(text: PlacedText) {
            val p = text.block
            val words = p.text.replace(CharFormat.OBJECT, ' ')
            if (words.isBlank()) return
            val label = text.layout.key.label
            found += Readable(p.id, page, shown.box(text), if (label != null && text.from == 0) "$label $words" else words,
                shown.layout.document.style(p.format.style).outline > 0, p.format.list?.takeIf { it.kind == ListKind.CHECK }?.checked)
        }
        for (item in sheet.items) when (item) {
            is PlacedText -> add(item)
            is PlacedTable -> item.texts().forEach { add(it.second) }
            is PlacedImage -> found += Readable(item.block.id, page, shown.box(item), item.block.alt.ifBlank { item.block.caption.ifBlank { "Picture" } }, false, null)
            else -> Unit
        }
        for (note in sheet.notes) add(note.text)
    }
    return found
}

/** One silent element over each paragraph in sight, so that it can be read, found and gone to. */
@Composable
internal fun ReadableText(editing: Editing) {
    val items by remember(editing) { derivedStateOf { editing.readable() } }
    for (item in items) key(item.id, item.page) {
        Spacer(Modifier.layout { measurable, _ ->
            val scale = editing.view.scale
            val placed = measurable.measure(Constraints.fixed((item.box.width * scale).roundToInt().coerceAtLeast(1), (item.box.height * scale).roundToInt().coerceAtLeast(1)))
            layout(placed.width, placed.height) { editing.view.toScreen(item.page, item.box.left, item.box.top).let { placed.place(it.x.roundToInt(), it.y.roundToInt()) } }
        }.semantics {
            text = AnnotatedString(item.text)
            if (item.heading) heading()
            item.checked?.let { stateDescription = if (it) "Checked" else "Not checked" }
            selected = item.id in editing.covered.first
            onClick { editing.goToQuietly(item.id); true }
        })
    }
}

/** Puts the caret there without scrolling, as it is in sight. */
private fun Editing.goToQuietly(id: String) {
    val at = document.locate(id) ?: return
    if (at.block is Paragraph) select(DocSelection(DocPosition(id, 0)), reveal = false) else select(state.selectBlock(at.block), reveal = false)
    focusPage()
}
