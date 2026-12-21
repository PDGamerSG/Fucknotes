package com.example.fucknotes.desktop.document.toolbar

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.example.fucknotes.document.Align
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.Field
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.TableCell
import com.example.fucknotes.document.TableRow
import com.example.fucknotes.document.ui.TablePosition
import com.example.fucknotes.document.ui.panels.NumberStyle
import com.example.fucknotes.document.ui.panels.cellAt
import com.example.fucknotes.document.ui.panels.completeAddress
import com.example.fucknotes.document.ui.panels.hex
import com.example.fucknotes.document.ui.panels.hsv
import com.example.fucknotes.document.ui.panels.insertPiece
import com.example.fucknotes.document.ui.panels.pageNumber
import com.example.fucknotes.document.ui.panels.parseHex
import com.example.fucknotes.document.ui.panels.placedComments
import com.example.fucknotes.document.ui.panels.readableEquation
import com.example.fucknotes.document.ui.panels.withPageNumber
import com.example.fucknotes.document.ui.toolbar.fitTools
import com.example.fucknotes.document.ui.toolbar.number
import com.example.fucknotes.document.ui.toolbar.step
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolbarLogicTest {
    @Test fun theLeastNeededToolsLeaveFirst() {
        val widths = List(5) { 30f }
        val groups = listOf("a", "a", "b", "b", "c")
        fun fit(room: Float) = fitTools(widths, listOf(9, 2, 5, 5, 7), groups, 10f, room, 20f).sorted()
        assertEquals("150 of tools and two lines", listOf(0, 1, 2, 3, 4), fit(170f))
        assertEquals(listOf(0, 2, 3, 4), fit(169f))
        assertEquals("the rightmost of equals", listOf(0, 2, 4), fit(159f))
        assertEquals(listOf(0), fit(60f))
        assertEquals(emptyList<Int>(), fit(10f))
    }

    @Test fun whatStaysAlwaysFits() {
        val widths = listOf(130f, 140f, 98f, 32f, 32f, 49f, 32f, 49f, 49f, 32f)
        val groups = listOf("a", "b", "b", "c", "c", "c", "c", "d", "d", "d")
        for (room in 40..700) {
            val kept = fitTools(widths, listOf(10, 9, 9, 8, 8, 7, 5, 6, 6, 1), groups, 13f, room.toFloat(), 32f).sorted()
            val used = kept.sumOf { widths[it].toDouble() } + kept.zipWithNext().count { (a, b) -> groups[a] != groups[b] } * 13 + if (kept.size < widths.size) 32 else 0
            assertTrue("$room: $used", used <= room)
        }
    }

    @Test fun numbersReadShort() {
        assertEquals("11", number(11f)); assertEquals("10.5", number(10.5f)); assertEquals("1.15", number(1.15f)); assertEquals("-0.05", number(-0.05f)); assertEquals("0", number(-0.001f))
    }

    @Test fun zoomStepsToRoundTenths() {
        assertEquals(1.1f, step(1f, 1), 0.001f); assertEquals(0.9f, step(1f, -1), 0.001f); assertEquals(1.3f, step(1.234f, 1), 0.001f)
        assertEquals(1.2f, step(1.234f, -1), 0.001f); assertEquals(5f, step(5f, 1), 0f); assertEquals(0.25f, step(0.3f, -1), 0.001f)
    }

    @Test fun coloursSurviveTheirNumbers() {
        assertEquals("0A00FF", hex(0xFF0A00FF.toInt())); assertEquals(0xFF0A00FF.toInt(), parseHex("#0a00ff")); assertEquals(0xFFAABBCC.toInt(), parseHex("abc"))
        assertNull(parseHex("12345")); assertNull(parseHex("zzzzzz"))
        assertArrayEquals(floatArrayOf(120f, 1f, 1f), hsv(0xFF00FF00.toInt()), 0.01f)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f), hsv(0xFF000000.toInt()), 0.01f)
    }

    @Test fun addressesAreCompleted() {
        assertEquals("https://example.com", completeAddress(" example.com ")); assertEquals("mailto:me@example.com", completeAddress("me@example.com"))
        assertEquals("http://a.b/c", completeAddress("http://a.b/c")); assertEquals("https://localhost:8080/x", completeAddress("localhost:8080/x"))
        assertEquals("tel:123", completeAddress("tel:123")); assertEquals("#b1", completeAddress("#b1")); assertEquals("", completeAddress("  "))
    }

    @Test fun equationsReadAsALine() {
        assertEquals("√(b²−4ac)", readableEquation("\\sqrt{b^2-4ac}")); assertEquals("(a+b)/2", readableEquation("\\frac{a+b}{2}"))
        assertEquals("∑ᵢ₌₁ⁿxᵢ", readableEquation("\\sum_{i=1}^{n}x_i")); assertEquals("α ≤ β", readableEquation("\\alpha \\le \\beta"))
        // Every half-typed step of a long one must be read without an error.
        val long = "\\left( \\frac{\\sqrt[3]{x_{ij}^2}}{\\begin{bmatrix} a & b \\\\ c \\end{bmatrix}} \\right) \\vec{v} \\text{if} \\"
        for (length in 0..long.length) readableEquation(long.take(length))
    }

    @Test fun aPieceTakesTheSelectionIntoItsBraces() {
        val whole = insertPiece(TextFieldValue("a+b", TextRange(0, 3)), "\\frac{}{}")
        assertEquals("\\frac{a+b}{}", whole.text); assertEquals("the caret waits in the empty pair", TextRange(11), whole.selection)
        assertEquals("x\\pm ", insertPiece(TextFieldValue("x", TextRange(1)), "\\pm ").text)
    }

    @Test fun pageNumbersKeepWhatTheFooterSays() {
        val number = pageNumber(NumberStyle.PAGE_OF, Align.CENTER)
        assertEquals("Page ${CharFormat.OBJECT} of ${CharFormat.OBJECT}", number.text)
        assertEquals(listOf(Field.PAGE, Field.PAGES), number.spans.map { it.format.field })
        assertTrue(number.spans.all { number.text.substring(it.start, it.end) == "${CharFormat.OBJECT}" })
        val words = Paragraph(text = "Draft")
        assertEquals(listOf(number), withPageNumber(listOf(Paragraph()), number))
        assertEquals(listOf(words, number), withPageNumber(listOf(words), number))
        assertEquals("the old one is replaced", listOf(words, number), withPageNumber(listOf(words, pageNumber(NumberStyle.PLAIN, Align.END)), number))
        assertEquals(listOf(words), withPageNumber(listOf(words, number), null))
    }

    @Test fun aMergedCellIsFoundFromEveryPlaceItCovers() {
        fun cell(shade: Int, across: Int = 1, down: Int = 1) = TableCell(columnSpan = across, rowSpan = down, shading = shade)
        val table = TableBlock(columns = listOf(1f, 1f, 1f), rows = listOf(TableRow(listOf(cell(1, 2, 2), cell(2))), TableRow(listOf(cell(3))), TableRow(listOf(cell(4), cell(5), cell(6)))))
        val shades = (0..2).map { row -> (0..2).map { cellAt(TablePosition(table, row, it))?.shading } }
        assertEquals(listOf(listOf(1, 1, 2), listOf(1, 1, 3), listOf(4, 5, 6)), shades)
    }

    @Test fun commentsComeInReadingOrderWithTheirWords() {
        val document = sampleDocument()
        val placed = document.copy(comments = document.comments + ("lost" to com.example.fucknotes.document.Comment(text = "gone"))).placedComments()
        assertEquals(listOf("c0", "lost"), placed.map { it.id })
        assertEquals("were read at th", placed[0].words); assertEquals(INTRO, placed[0].blockId); assertNull(placed[1].blockId)
    }
}
