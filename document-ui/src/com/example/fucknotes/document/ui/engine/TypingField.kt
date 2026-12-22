package com.example.fucknotes.document.ui.engine

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.edit.DocPosition
import com.example.fucknotes.document.edit.DocSelection
import com.example.fucknotes.document.edit.EditKind
import com.example.fucknotes.document.edit.deleteRange
import com.example.fucknotes.document.edit.deleteSelection
import com.example.fucknotes.document.edit.insertText
import com.example.fucknotes.document.edit.length
import com.example.fucknotes.document.edit.locate

/**
 * The platform's keyboard writes into an ordinary text field nobody sees, holding the paragraph of
 * the caret; what it changes there is made a change of the document. That way composing Chinese,
 * dead keys, autocorrect, dictation and keyboards on glass all work as in any other field.
 *
 * The text starts with a line feed that is not in the document. Backspace at the start of a paragraph
 * deletes it, which is how a touch keyboard's Backspace there is noticed at all, and to a keyboard
 * deciding on capitals it looks like what it is: the start of a line.
 */
internal class TypingField(private val editing: Editing) {
    /** What the field shows. The keyboard's composition lives in here and nowhere else. */
    var value by mutableStateOf(TextFieldValue())
        private set
    private var focused = false
    /** What was selected before the field last let go of its own selection. */
    private var released: DocSelection? = null
    private var block: String? = null

    /**
     * What the platform still has in its own copy of the field while a new [value] has not reached
     * it, which takes until the next frame. A key pressed before then is an edit of that copy, so it
     * is compared with it, and put where the caret is by now.
     */
    private var behind: TextFieldValue? = null
        set(new) { field = new; if (new != null) corrections++ }

    /** Read by the field on the screen, so that a frame follows even when [value] comes out as it was. */
    var corrections by mutableIntStateOf(0)
        private set

    /** The platform now holds [value]. */
    fun shown() { behind = null }

    /** The selection is not inside one paragraph: a picture, cells, or several paragraphs. */
    private val across: Boolean get() = editing.state.selection.let { it.anchor.block != it.focus.block } || paragraph == null
    private val paragraph: Paragraph? get() = editing.state.document.locate(editing.state.caret.block)?.block as? Paragraph

    private fun expected(): TextFieldValue {
        if (across) return TextFieldValue(LEAD + " ", TextRange(1, 2))
        val selection = editing.state.selection
        return TextFieldValue(LEAD + paragraph!!.text, TextRange(selection.anchor.offset + 1, selection.focus.offset + 1))
    }

    /** Brings the field up to date after the document changed some other way. */
    fun follow() {
        val wanted = expected()
        if (editing.state.caret.block != block || wanted.text != value.text || wanted.selection != value.selection) {
            if (behind == null) behind = value
            value = wanted
        }
        block = editing.state.caret.block
    }

    /**
     * A text field that loses the focus lets go of its selection, and says so just before or just
     * after. The document's selection stays: a form or a menu is about to use it.
     */
    fun focus(now: Boolean) {
        focused = now
        if (!now) released?.let(editing::select)
        released = null
    }

    /** A frame has passed, so a selection let go of before it was the keyboard's wish. */
    fun settled() { released = null }

    fun changed(next: TextFieldValue) {
        if (editing.readOnly) return
        val late = behind != null
        val old = behind ?: value
        if (late) behind = next
        if (next.text == old.text) {
            if (late || !focused) return
            value = next
            released = editing.state.selection.takeIf { !it.collapsed && next.selection.collapsed }
            // The keyboard moved the cursor, as by a swipe over its space bar.
            if (next.selection != old.selection && !across) {
                val length = paragraph?.text?.length ?: 0
                fun place(at: Int) = DocPosition(editing.state.caret.block, (at - 1).coerceIn(0, length))
                editing.select(DocSelection(place(next.selection.start), place(next.selection.end)))
                follow()
            }
            return
        }
        // What is behind the cursor did not change; what is before it is compared from the start.
        val cursor = next.selection.end
        val tail = (next.text.length - cursor).let { if (it <= old.text.length && old.text.regionMatches(old.text.length - it, next.text, cursor, it)) it else commonEnd(old.text, next.text) }
        var head = 0
        val most = minOf(old.text.length, next.text.length) - tail
        while (head < most && old.text[head] == next.text[head]) head++
        apply(old, late, head, old.text.length - tail, next.text.substring(head, next.text.length - tail))
        // Kept as the keyboard has it whenever it is right, so that composing goes on.
        val wanted = expected()
        block = editing.state.caret.block
        val right = wanted.text == next.text && wanted.selection == next.selection
        value = if (right) next else wanted
        behind = if (right) null else next
    }

    private fun commonEnd(a: String, b: String): Int {
        var n = 0
        while (n < minOf(a.length, b.length) && a[a.length - 1 - n] == b[b.length - 1 - n]) n++
        return n
    }

    private fun apply(old: TextFieldValue, late: Boolean, start: Int, end: Int, inserted: String) {
        if (across) {
            if (inserted.isEmpty()) editing.erase(forward = false) else write(inserted)
            return
        }
        val text = paragraph!!.text
        // Before the field is told about the last change, only the distance to the caret holds.
        val shift = if (!late && old.text.length == text.length + 1 && old.text.regionMatches(1, text, 0, text.length)) -1 else editing.state.caret.offset - old.selection.end
        val from = (start + shift).coerceIn(0, text.length)
        val to = (end + shift).coerceIn(from, text.length)
        if (start == 0 && end > 0) {
            if (to > from) editing.commit(editing.state.deleteRange(DocPosition(editing.state.caret.block, from), DocPosition(editing.state.caret.block, to)))
            if (inserted.isEmpty()) { if (end == 1) { editing.select(DocSelection(DocPosition(editing.state.caret.block, 0))); editing.erase(forward = false) } } else write(inserted.removePrefix(LEAD))
            return
        }
        if (late && inserted.isEmpty() && to == from) { editing.erase(forward = false); return }
        if (to > from) {
            val range = DocSelection(DocPosition(editing.state.caret.block, from), DocPosition(editing.state.caret.block, to))
            if (inserted.isEmpty()) { editing.commit(editing.state.copy(selection = range).deleteSelection(), if (editing.state.selection.collapsed) EditKind.ERASING else EditKind.OTHER); return }
            if (range != editing.state.selection) editing.commit(editing.state.copy(selection = range).insertText(inserted), EditKind.TYPING) else write(inserted)
            return
        }
        if (editing.state.caret.offset != from) editing.select(DocSelection(DocPosition(editing.state.caret.block, from)))
        write(inserted)
    }

    private fun write(text: String) {
        text.split('\n').forEachIndexed { i, line ->
            if (i > 0) editing.enter()
            if (line.isNotEmpty()) editing.type(line)
        }
    }

    private companion object { const val LEAD = "\n" }
}
