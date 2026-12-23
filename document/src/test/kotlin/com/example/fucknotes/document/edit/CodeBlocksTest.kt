package com.example.fucknotes.document.edit

import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import org.junit.Assert.*
import org.junit.Test

class CodeBlocksTest {
    private fun EditState.styles() = document.blocks.map { (it as Paragraph).format.style }
    /** A block of code between two lines of text. */
    private fun code(vararg lines: String) = state("above", *lines, "below").let { s -> s.select(1, 0, lines.size, lines.last().length).toggleCodeBlock() }

    @Test fun anEmptyLineBecomesCodeWithTextBelow() {
        val s = state("").caretTo(0, 0).toggleCodeBlock()
        assertEquals(listOf("Code", "Normal"), s.styles())
        assertEquals(s.paragraph(0).id, s.caret.block)
        val back = s.toggleCodeBlock()
        assertEquals(listOf("Normal", "Normal"), back.styles())
    }

    @Test fun codeGoesUnderALineWithWords() {
        val s = state("words", "more").caretTo(0, 2).toggleCodeBlock().insertText("x")
        assertEquals(listOf("words", "x", "more"), s.texts())
        assertEquals(listOf("Normal", "Code", "Normal"), s.styles())
    }

    @Test fun selectedLinesLoseTheirLooks() {
        val s = state("a", "b").select(0, 0, 1, 1).toggleBold().toggleCodeBlock()
        assertEquals(listOf("Code", "Code", "Normal"), s.styles())
        assertTrue(s.paragraph(0).spans.isEmpty())
        assertEquals(CharFormat.Plain, s.insertText("x").paragraph(0).formatAt(0))
    }

    @Test fun threeBackticksBeginCode() {
        assertEquals(listOf("Code", "Normal"), state("").caretTo(0, 0).insertText("``").insertText("`").autoformatted('`')!!.styles())
        val before = state("ls -l").caretTo(0, 0).insertText("```").autoformatted('`')!!
        assertEquals(listOf("ls -l", ""), before.texts())
        assertNull(state("a").caretTo(0, 1).insertText("```").autoformatted('`'))
        assertNull(code("x").caretTo(1, 0).insertText("```").autoformatted('`'))
    }

    @Test fun enterKeepsTheMargin() {
        val s = code("if a:", "    b").caretTo(2, 5).enterInCode()
        assertEquals(listOf("above", "if a:", "    b", "    ", "below"), s.texts())
        assertEquals(4, s.caret.offset)
        assertEquals("Code", s.paragraph(3).format.style)
    }

    @Test fun enterOnTwoEmptyLastLinesLeaves() {
        val s = code("a").caretTo(1, 1).enterInCode().enterInCode().enterInCode()
        assertEquals(listOf("above", "a", "", "below"), s.texts())
        assertEquals(listOf("Normal", "Code", "Normal", "Normal"), s.styles())
        assertEquals(s.paragraph(2).id, s.caret.block)
        // Not in the middle of a block, where empty lines are part of the code.
        assertEquals(6, code("a", "", "", "b").caretTo(3, 0).enterInCode().texts().count { true } - 1)
    }

    @Test fun leavingUsesAnEmptyLineThatIsThere() {
        val s = state("", "").caretTo(0, 0).toggleCodeBlock().insertText("a")
        val out = s.leaveCodeBlock()
        assertEquals(listOf("a", ""), out.texts())
        assertEquals(out.paragraph(1).id, out.caret.block)
        assertEquals(listOf("above", "a", "", "below"), code("a").caretTo(1, 0).leaveCodeBlock().texts())
    }

    @Test fun tabGoesToTheNextStopAndMovesSelectedLines() {
        assertEquals("ab  c", code("abc").caretTo(1, 2).indentCode(1).paragraph(1).text)
        val s = code("a", "", "  b", "c").select(1, 0, 4, 0).indentCode(1)
        assertEquals(listOf("above", "    a", "", "      b", "c", "below"), s.texts())
        assertEquals(listOf("above", "a", "", "  b", "c", "below"), s.indentCode(-1).texts())
        val out = code("      b").caretTo(1, 7).indentCode(-1)
        assertEquals("  b", out.paragraph(1).text)
        assertEquals(3, out.caret.offset)
    }

    @Test fun backspaceTakesAStopAndThenTheBlock() {
        assertEquals("    b", code("      b").caretTo(1, 6).deleteBackward().paragraph(1).text)
        assertEquals("a b", code("a  b").caretTo(1, 3).deleteBackward().paragraph(1).text)
        val s = code("a", "b").caretTo(1, 0).deleteBackward()
        assertEquals(listOf("Normal", "Normal", "Code", "Normal"), s.styles())
        assertEquals(listOf("above", "ab", "below"), code("a", "b").caretTo(2, 0).deleteBackward().texts())
    }

    @Test fun aLanguageIsForTheWholeBlockAndParts() {
        val s = code("a", "b", "c").caretTo(2, 0).setCodeLanguage("sh")
        assertEquals(listOf(null, "bash", "bash", "bash", null), (0..4).map { s.paragraph(it).format.code })
        assertEquals("bash", s.caretTo(1, 1).enterInCode().commonParagraph().code)
        assertEquals("a\nb\nc", s.document.codeBlock(s.paragraph(2).id)!!.text)
        val mixed = s.copy(document = s.document.withBlock(s.document.locate(s.paragraph(3).id)!!, s.paragraph(3).copy(format = ParagraphFormat("Code", code = "go"))))
        assertEquals("a\nb", mixed.document.codeBlock(s.paragraph(1).id)!!.text)
        assertEquals("c", mixed.document.codeBlock(s.paragraph(3).id)!!.text)
    }

    @Test fun selectingAllTakesTheBlockFirst() {
        val s = code("a", "bc").caretTo(1, 0).selectCodeBlock()!!
        assertEquals("a\nbc", s.selectedText())
        assertNull(s.selectCodeBlock())
        assertNull(state("a").caretTo(0, 0).selectCodeBlock())
    }
}
