package com.example.fucknotes.desktop.document

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.ui.ClipboardContent
import com.example.fucknotes.document.ui.DocumentCommand
import com.example.fucknotes.document.ui.engine.PlacedText
import org.junit.Assert.*
import org.junit.Test

/** Blocks of code as someone writes them: keys, the clipboard, the tools on the block, and the page. */
class CodeTest {
    private val Desk.styles get() = document.blocks.map { (it as Paragraph).format.style }
    private fun code(vararg lines: String, language: String? = null) = RichDocument(blocks = listOf(Paragraph("top", "Above")) +
        lines.mapIndexed { i, text -> Paragraph("c$i", text, format = ParagraphFormat("Code", code = language)) } + Paragraph("end", "Below"))
    private val Desk.placed get() = editing.layout!!.pages.flatMap { it.items }.filterIsInstance<PlacedText>()

    @Test fun typedFromBackticksToTheTextBelow() = desk(words("")) {
        type("```if a:\n")
        press(Key.Tab); type("b--c \"x\"\n")
        press(Key.Tab, shift = true); type("- d")
        assertEquals(listOf("if a:", "    b--c \"x\"", "- d", ""), texts)
        assertEquals(listOf("Code", "Code", "Code", "Normal"), styles)
        press(Key.Enter, main = true); type("Words")
        assertEquals(listOf("if a:", "    b--c \"x\"", "- d", "Words"), texts)
        press(Key.Eight, main = true, alt = true)
        assertEquals("Code", styles[4])
    }

    @Test fun oneUndoGivesTheBackticksBack() = desk(words("")) {
        type("```")
        assertEquals("Code", styles[0])
        press(Key.Z, main = true)
        assertEquals(listOf("```"), texts)
        assertEquals("Normal", styles[0])
    }

    @Test fun enterThreeTimesGoesOnBelow() = desk(code("a")) {
        click(at("c0", 1)); type("\n\n\nWords")
        assertEquals(listOf("Above", "a", "Words", "Below"), texts)
        assertEquals("Normal", styles[2])
    }

    @Test fun shiftEnterIsALineOfItsOwn() = desk(code("a")) {
        click(at("c0", 1)); press(Key.Enter, shift = true); type("b")
        assertEquals(listOf("Above", "a", "b", "Below"), texts)
    }

    @Test fun whatIsPastedIsLettersOnly() = desk(code("")) {
        click(at("c0", 0))
        host.clipboard = ClipboardContent("one\n  two", "<h1>one</h1><p><b>two</b></p>")
        press(Key.V, main = true); rest()
        assertEquals(listOf("Above", "one", "  two", "Below"), texts)
        assertEquals(listOf("Normal", "Code", "Code", "Normal"), styles)
        assertTrue((document.blocks[2] as Paragraph).spans.isEmpty())
    }

    @Test fun selectAllTakesTheBlockAndThenEverything() = desk(code("a", "b")) {
        click(at("c0", 0)); press(Key.A, main = true)
        assertEquals("a\nb", editing.selection.text)
        press(Key.A, main = true)
        assertEquals("Above\na\nb\nBelow", editing.selection.text)
    }

    @Test fun theToolsCopyAndChooseALanguage() = desk(code("npm install x", "ls -l")) {
        ui.onNodeWithTag("code-tools").assertDoesNotExist()
        val over = at("c1", 2)
        page.performMouseInput { moveTo(over) }; rest()
        ui.onNodeWithTag("code-tools").assertIsDisplayed()
        ui.onNodeWithText("Copy").performClick(); ui.waitForIdle()
        assertEquals(ClipboardContent("npm install x\nls -l"), host.clipboard)
        ui.onNodeWithText("Copied").assertIsDisplayed()
        ui.onNodeWithText("Bash", substring = true).performClick(); rest()
        ui.onNodeWithText("CSS").performClick(); rest()
        assertEquals(listOf(null, "css", "css", null), document.blocks.map { (it as Paragraph).format.code })
        // The click on the menu left the mouse outside the block; the tools come back with it.
        page.performMouseInput { moveTo(over) }; rest()
        ui.onNodeWithText("CSS", substring = true).assertIsDisplayed()
        press(Key.Z, main = true)
        assertEquals(document, editing.document); assertNull((document.blocks[1] as Paragraph).format.code)
    }

    @Test fun aReaderCanCopyButNotChange() = desk(code("ls -l", language = "bash"), readOnly = true) {
        val over = at("c0", 2)
        page.performMouseInput { moveTo(over) }; rest()
        ui.onNodeWithText("Bash").performClick(); rest()
        ui.onNodeWithText("Auto-detect", substring = true).assertDoesNotExist()
        editing.perform(DocumentCommand.CopyCode("c0")); rest()
        assertEquals("ls -l", host.clipboard?.text)
        editing.perform(DocumentCommand.ToggleCode); editing.perform(DocumentCommand.SetCodeLanguage(null, "c0"))
        assertEquals("bash", (document.blocks[1] as Paragraph).format.code)
    }

    @Test fun linesAreColouredAndStandInOneBox() = desk(code("/* a", "b */ val x", "val", language = "kotlin")) {
        val lines = placed.filter { it.code != null }
        assertEquals(listOf(true, false, false), lines.map { it.code!!.begins })
        assertEquals(listOf(false, false, true), lines.map { it.code!!.ends })
        assertEquals("one line right below the other", lines[0].y + lines[0].height, lines[1].y, 0.01f)
        val above = placed.first()
        assertTrue(lines[0].y - lines[0].code!!.above >= above.y + above.height + 6f)
        // Opening the comment changed how the lines below are read; closing it changes them back.
        assertEquals(1, editing.layout!!.numbering.code.getValue("c1").state)
        click(at("c0", 0)); press(Key.Delete); press(Key.Delete)
        assertEquals(0, editing.layout!!.numbering.code.getValue("c1").state)
    }

    @Test fun aLongBlockGoesOnInABoxOnTheNextPage() = desk(code(*Array(90) { "line $it" }, language = "text")) {
        val pages = editing.layout!!.pages
        assertTrue(pages.size > 1)
        for (page in pages.take(2)) {
            val lines = page.items.filterIsInstance<PlacedText>().filter { it.code != null }
            assertTrue(lines.first().code!!.begins); assertTrue(lines.last().code!!.ends)
            assertEquals(1, lines.count { it.code!!.begins }); assertEquals(1, lines.count { it.code!!.ends })
            assertTrue(lines.last().let { it.y + it.height + it.code!!.below } <= editing.layout!!.bodyBottom + 0.1f)
        }
        val shown = pages.flatMap { it.items }.filterIsInstance<PlacedText>().map { it.block.text }
        assertEquals(document.blocks.map { (it as Paragraph).text }, shown)
    }
}
