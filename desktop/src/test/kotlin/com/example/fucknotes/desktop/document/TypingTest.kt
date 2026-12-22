package com.example.fucknotes.desktop.document

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.example.fucknotes.document.Align
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.Span
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.TableCell
import com.example.fucknotes.document.TableRow
import com.example.fucknotes.document.edit.DocPosition
import com.example.fucknotes.document.edit.DocSelection
import com.example.fucknotes.document.edit.EditState
import com.example.fucknotes.document.edit.formatAt
import com.example.fucknotes.document.edit.length
import com.example.fucknotes.document.edit.listNumbers
import com.example.fucknotes.document.pictures
import com.example.fucknotes.document.ui.ClipboardContent
import com.example.fucknotes.document.ui.PageRequest
import com.example.fucknotes.document.ui.engine.TypingField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The keyboard on the page, through the same text field and key events an app has. */
class TypingTest {
    @Test fun lettersReachTheDocumentAndTheAppHearsOfEachEdit() = desk(words("")) {
        type("Hi there")
        assertEquals(listOf("Hi there"), texts)
        assertEquals(DocPosition("b0", 8), caret)
        assertEquals(8, reported.size)
        assertEquals(document, reported.last())
        assertEquals(2, editing.stats.words)
    }

    @Test fun enterAndBackspaceSplitAndJoin() = desk(words("onetwo")) {
        click(at("b0", 3))
        press(Key.Enter)
        assertEquals(listOf("one", "two"), texts)
        press(Key.Backspace)
        assertEquals(listOf("onetwo"), texts)
        press(Key.Backspace)
        assertEquals(listOf("ontwo"), texts)
        press(Key.Delete)
        assertEquals(listOf("onwo"), texts)
    }

    @Test fun undoTakesBackOneWordAndAnAutoformatByItself() = desk(words("")) {
        type("first second")
        press(Key.Z, main = true)
        assertEquals("first ", texts.single())
        press(Key.Z, main = true)
        assertEquals("", texts.single())
        press(Key.Z, main = true, shift = true)
        assertEquals("first ", texts.single())
        press(Key.A, main = true); press(Key.Backspace)
        type("- ")
        assertEquals(ListKind.BULLET, (document.blocks[0] as Paragraph).format.list?.kind)
        press(Key.Z, main = true)
        assertEquals("- ", texts.single())
        assertNull((document.blocks[0] as Paragraph).format.list)
    }

    @Test fun aListGoesOnAndAnEmptyItemLeavesIt() = desk(words("")) {
        type("1. one\ntwo\n\nafter")
        val lists = document.blocks.map { (it as Paragraph).format.list?.kind }
        assertEquals(listOf("one", "two", "after"), texts)
        assertEquals(listOf(ListKind.NUMBER, ListKind.NUMBER, null), lists)
        assertEquals(listOf("1.", "2."), document.blocks.take(2).map { document.listNumbers()[it.id] })
    }

    @Test fun formattingBeforeTypingHoldsForWhatIsTyped() = desk(words("")) {
        type("a "); press(Key.B, main = true); type("bold"); press(Key.B, main = true); type(" c")
        val p = document.blocks.single() as Paragraph
        assertEquals("a bold c", p.text)
        assertEquals(listOf(Span(2, 6, CharFormat(bold = true))), p.spans)
    }

    @Test fun movingByWordLineAndDocument() = desk(words("one two three", "four five")) {
        click(at("b0", 0))
        press(Key.DirectionRight, alt = true); assertEquals(3, caret.offset)
        press(Key.DirectionRight, alt = true, shift = true); assertEquals(" two", editing.selection.text)
        press(Key.DirectionRight); assertEquals(DocPosition("b0", 7), caret)
        press(Key.DirectionRight, main = true); assertEquals(DocPosition("b0", 13), caret)
        press(Key.DirectionDown); assertEquals(DocPosition("b1", 9), caret)
        press(Key.DirectionUp); assertEquals(DocPosition("b0", 13), caret)
        press(Key.DirectionUp, main = true); assertEquals(DocPosition("b0", 0), caret)
        press(Key.DirectionDown, main = true, shift = true); assertEquals("one two three\nfour five", editing.selection.text)
        press(Key.Backspace); assertEquals(listOf(""), texts)
    }

    @Test fun theKeysOfWindows() = desk(words("one two three"), host = TestHost(isMac = false)) {
        click(at("b0", 0))
        press(Key.DirectionRight, main = true); assertEquals(4, caret.offset)
        press(Key.Delete, main = true); assertEquals("one three", texts.single())
        press(Key.MoveEnd); assertEquals(9, caret.offset)
        press(Key.MoveHome, shift = true); assertEquals("one three", editing.selection.text)
        press(Key.E, main = true); assertEquals(Align.CENTER, editing.selection.paragraph.align)
        press(Key.One, main = true, alt = true); assertEquals("Heading 1", editing.selection.paragraph.style)
        press(Key.H, main = true); assertEquals(PageRequest.Find(replace = true), editing.request)
    }

    @Test fun tabWalksTheTableAndAddsARow() = desk(RichDocument(blocks = listOf(TableBlock("t", listOf(100f, 100f), listOf(TableRow(List(2) { TableCell(blocks = listOf(Paragraph("c$it"))) }))), Paragraph("after")))) {
        click(at("c0", 0))
        type("a"); press(Key.Tab); type("b"); press(Key.Tab); type("c")
        val table = document.blocks[0] as TableBlock
        assertEquals(2, table.rows.size)
        assertEquals(listOf("a", "b", "c", ""), table.rows.flatMap { r -> r.cells.map { it.blocks.single().text } })
        press(Key.Tab, shift = true); assertEquals("b", editing.selection.text)
    }

    @Test fun composingTextReplacesItself() = desk(words("ab")) {
        // What an input method does: it writes a draft into the field, then writes over it.
        val field = TypingField(editing)
        editing.select(DocSelection(DocPosition("b0", 1)))
        field.follow(); field.shown()
        fun compose(draft: String, done: Boolean) = field.changed(TextFieldValue("\na" + draft + "b", TextRange(2 + draft.length), if (done) null else TextRange(2, 2 + draft.length)))
        compose("n", false); compose("ni", false); compose("你", false)
        assertNotNull(field.value.composition)
        compose("你好", true)
        assertEquals("a你好b", texts.single())
        // Backspace of a touch keyboard at the start of a paragraph takes the line feed before it.
        editing.commit(EditState(words("x", "y"), DocSelection(DocPosition("b1", 0))))
        field.follow(); field.shown()
        field.changed(TextFieldValue("y", TextRange(0)))
        assertEquals(listOf("xy"), texts)
        assertEquals(TextRange(2), field.value.selection)
    }

    @Test fun keysFasterThanTheScreenLandWhereTheCaretIs() = desk(words("one", "two")) {
        // The platform edits its own copy of the field, which hears of the document only at the next frame.
        val field = TypingField(editing)
        editing.select(DocSelection(DocPosition("b0", 3)))
        field.follow(); field.shown()
        fun platform(text: String) = field.changed(TextFieldValue(text, TextRange(text.length)))
        platform("\none\n"); platform("\none\ns"); platform("\none\nse")
        assertEquals(listOf("one", "se", "two"), texts)
        platform("\none\ns"); platform("\none\n"); platform("\none")
        assertEquals(listOf("one", "two"), texts)
        // An arrow key moved the caret in the document only.
        field.follow(); field.shown()
        editing.select(DocSelection(DocPosition("b1", 1)))
        field.follow()
        platform("\none!")
        assertEquals(listOf("one", "t!wo"), texts)
    }

    @Test fun enterLeavesTheKeyboardItsText() = desk(words("")) {
        val field = TypingField(editing)
        field.follow(); field.shown()
        // A field that gets another text than the keyboard has makes a touch keyboard start over and lose keys.
        fun keeps(text: String) { field.changed(TextFieldValue(text, TextRange(text.length))); field.follow(); assertEquals(text, field.value.text) }
        keeps("\nAbc"); keeps("\nAbc\n"); keeps("\nAbc\n-"); keeps("\nAbc\n- "); keeps("\nAbc\n- one"); keeps("\nAbc\n- one\n")
        assertEquals(listOf("Abc", "one", ""), texts)
        assertEquals(listOf(null, ListKind.BULLET, ListKind.BULLET), document.blocks.map { (it as Paragraph).format.list?.kind })
        // Backspace in an empty item ends the list first, and only then goes back up.
        keeps("\nAbc\n- one")
        assertNull((document.blocks[2] as Paragraph).format.list)
        field.changed(TextFieldValue("\nAbc\n- on", TextRange(9)))
        assertEquals(listOf("Abc", "one"), texts)
        assertEquals(DocPosition(document.blocks[1].id, 3), caret)
    }

    @Test fun aKeyboardDeletesWordsAcrossALineEnd() = desk(words("")) {
        val field = TypingField(editing)
        field.follow(); field.shown()
        fun key(text: String) { field.changed(TextFieldValue(text, TextRange(text.length))); field.follow(); field.shown() }
        key("\none two"); key("\none two\n"); key("\none two\nx"); key("\none ")
        assertEquals(listOf("one "), texts)
        key("\none more")
        assertEquals(listOf("one more"), texts)
    }

    @Test fun backspaceInAnEmptyDocumentLeavesTheFieldReady() = desk(words("")) {
        press(Key.Backspace)
        type("x")
        assertEquals(listOf("x"), texts)
    }

    @Test fun readOnlyKeepsTheWords() = desk(words("safe"), readOnly = true) {
        click(at("b0", 2)); type("x"); press(Key.Backspace); press(Key.B, main = true); press(Key.Enter)
        assertEquals(listOf("safe"), texts)
        press(Key.A, main = true); press(Key.C, main = true)
        ui.waitForIdle()
        assertEquals("safe", host.clipboard?.text)
        assertTrue(reported.isEmpty())
    }

    @Test fun copyAndPasteKeepsTheFormattingAndTheChipTakesItAway() = desk(RichDocument(blocks = listOf(Paragraph("b0", "bold", listOf(Span(0, 4, CharFormat(bold = true)))), Paragraph("b1")))) {
        click(at("b0", 1), times = 2)
        press(Key.C, main = true)
        click(at("b1", 0))
        press(Key.V, main = true)
        assertTrue((document.blocks[1] as Paragraph).formatAt(1).bold == true)
        ui.onNodeWithText("Paste options").performClick()
        ui.onNodeWithText("Keep text only").performClick()
        ui.waitForIdle()
        val pasted = document.blocks[1] as Paragraph
        assertEquals("bold", pasted.text)
        assertTrue(pasted.spans.isEmpty())
        press(Key.Z, main = true)
        assertEquals(listOf("bold", ""), texts)
    }

    @Test fun webContentIsPastedAndCopied() = desk(words("start ")) {
        val dot = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg=="
        host.clipboard = ClipboardContent("ignored", "<h1>Title</h1><p>some <b>bold</b> words</p><ul><li>one</li><li>two</li></ul><table border=1><tr><td>depth</td><td>2 m</td></tr></table><img src=\"data:image/png;base64,$dot\">")
        press(Key.DirectionDown, main = true)
        press(Key.V, main = true)
        rest()
        assertEquals(listOf("start Title", "some bold words", "one", "two"), texts.take(4))
        val bold = document.blocks.filterIsInstance<Paragraph>()[1].spans.single { it.format.bold == true }
        assertEquals("bold", "some bold words".substring(bold.start, bold.end))
        assertTrue(document.blocks.any { it is TableBlock })
        assertEquals(host.stored.keys, document.pictures().map { it.sha256 }.toSet())
        assertEquals(1, host.stored.size)

        press(Key.A, main = true); press(Key.C, main = true)
        rest()
        val html = checkNotNull(host.clipboard?.html)
        assertTrue(html, "bold" in html && "<table" in html && "<li" in html)
    }
}
