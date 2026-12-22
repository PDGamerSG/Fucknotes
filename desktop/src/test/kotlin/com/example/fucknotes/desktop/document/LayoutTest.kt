package com.example.fucknotes.desktop.document

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.text.font.createFontFamilyResolver
import com.example.fucknotes.desktop.document.toolbar.testFonts
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.PageBreakBlock
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.Span
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.TableCell
import com.example.fucknotes.document.TableRow
import com.example.fucknotes.document.edit.DocPosition
import com.example.fucknotes.document.edit.DocSelection
import com.example.fucknotes.document.edit.EditState
import com.example.fucknotes.document.edit.deleteRange
import com.example.fucknotes.document.edit.insertBlock
import com.example.fucknotes.document.edit.insertText
import com.example.fucknotes.document.edit.splitParagraph
import com.example.fucknotes.document.ui.engine.DocumentLayout
import com.example.fucknotes.document.ui.engine.LayoutEngine
import com.example.fucknotes.document.ui.engine.PlacedTable
import com.example.fucknotes.document.ui.engine.PlacedText
import com.example.fucknotes.document.ui.engine.Shaper
import com.example.fucknotes.document.ui.engine.Typesetter
import com.example.fucknotes.document.ui.layOutPages
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where things end up on the pages. */
class LayoutTest {
    private fun pages(document: RichDocument): DocumentLayout {
        ImageComposeScene(1, 1).close()
        val typesetter = Typesetter(Shaper(createFontFamilyResolver(), testFonts) { "Title" })
        return LayoutEngine(typesetter).layOut(document, null).also { assertTrue(it.complete) }
    }
    private fun prose(id: String, sentences: Int, format: ParagraphFormat = ParagraphFormat()) = Paragraph(id, List(sentences) { PROSE.substringBefore('.') + "." }.joinToString(" "), format = format)

    @Test fun nothingStandsOutsideTheMarginsAndEveryLineIsThereOnce() {
        val layout = pages(longDocument(20_000))
        assertTrue(layout.pages.size > 30)
        val lines = HashMap<String, Int>()
        for (page in layout.pages) for (item in page.items) {
            assertTrue(item.y >= layout.bodyTop - 0.1f && item.y + item.height <= layout.bodyBottom + 0.1f)
            if (item is PlacedText) { assertEquals(lines[item.block.id] ?: 0, item.from); lines[item.block.id] = item.to }
        }
        for (page in layout.pages) for (item in page.items) if (item is PlacedText) assertEquals(item.layout.lineCount, lines[item.block.id])
    }

    @Test fun noSingleLineIsLeftBehindOrSentAhead() {
        val layout = pages(RichDocument(blocks = List(80) { prose("p$it", 3 + it % 4) }))
        for (page in layout.pages) for (item in page.items) if (item is PlacedText && item.layout.lineCount > 3) {
            if (item.to < item.layout.lineCount) { assertTrue(item.to - item.from >= 2); assertTrue(item.layout.lineCount - item.to >= 2) }
        }
    }

    @Test fun boldWordsDoNotChangeTheLineHeightOfLargeText() {
        val large = CharFormat(size = 24f)
        fun height(vararg spans: Span) = (pages(RichDocument(blocks = listOf(prose("p", 3).copy(spans = spans.toList())))).pages[0].items.single() as PlacedText).layout.let { it.tops[1] - it.tops[0] }
        val length = prose("p", 3).text.length
        assertEquals(height(Span(0, length, large)), height(Span(0, 5, large), Span(5, 20, large.copy(bold = true)), Span(20, length, large)), 0.01f)
    }

    @Test fun aHeadingStaysWithItsText() {
        // Every length of the text before it puts the heading at another height, the bottom among them.
        for (n in 30..42) {
            val layout = pages(RichDocument(blocks = List(n) { Paragraph("p$it", "line") } + Paragraph("h", "Heading", format = ParagraphFormat("Heading 1")) + prose("t", 8)))
            assertEquals("after $n lines", layout.pageOfBlock("h"), layout.pageOfBlock("t"))
        }
    }

    @Test fun pageBreaksHeaderRowsAndFootnotes() {
        val table = TableBlock("t", listOf(200f, 200f), listOf(TableRow(List(2) { TableCell(blocks = listOf(Paragraph(text = "Head"))) }, header = true)) + List(80) { TableRow(List(2) { c -> TableCell(blocks = listOf(Paragraph(text = "row $it $c"))) }) })
        val note = Paragraph("f", "Words\uFFFC", listOf(Span(5, 6, CharFormat(footnote = "n"))))
        val layout = pages(RichDocument(blocks = listOf(Paragraph("a", "first"), PageBreakBlock("b"), note, table, Paragraph("z", "last")), footnotes = mapOf("n" to listOf(Paragraph("nn", "The note.")))))
        assertEquals(1, layout.pageOfBlock("f"))
        assertEquals(1, layout.pages[1].notes.size)
        assertTrue(layout.pages[0].notes.isEmpty())
        val parts = layout.pages.flatMap { it.items }.filterIsInstance<PlacedTable>()
        assertTrue(parts.size >= 2)
        // The heading of the table is drawn again on each page after the first.
        assertTrue(parts.drop(1).all { part -> part.headerTexts().count { it.block.text == "Head" } == 2 })
    }

    @Test fun anEditLaysOutTheSameAsStartingAfresh() {
        val document = longDocument(12_000)
        ImageComposeScene(1, 1).close()
        val engine = LayoutEngine(Typesetter(Shaper(createFontFamilyResolver(), testFonts) { "" }))
        var layout = engine.layOut(document, null)
        var state = EditState.open(document)
        fun edit(next: EditState) { state = next; layout = engine.layOut(next.document, layout) }
        edit(state.copy(selection = DocSelection(DocPosition("p20", 5))).insertText("some words more ".repeat(20)))
        edit(state.splitParagraph())
        edit(state.copy(selection = DocSelection(DocPosition("p3", 0))).insertBlock(PageBreakBlock("br")))
        edit(state.deleteRange(DocPosition("p40", 3), DocPosition("p52", 2)))
        val fresh = pages(state.document)
        fun outline(l: DocumentLayout) = l.pages.map { p -> p.items.map { Triple(it.block.id, it.y, it.height) } }
        assertEquals(outline(fresh), outline(layout))
    }

    @Test fun pagesForPrintHaveLinksAndNumbers() = runBlocking {
        ImageComposeScene(1, 1).close()
        val pages = layOutPages(richSample(), TestHost(), createFontFamilyResolver())
        assertTrue(pages.count >= 3)
        val links = (0 until pages.count).flatMap { pages.links(it) }
        assertTrue(links.any { it.address == "https://example.com/tides" })
        assertTrue(links.any { it.address == "#h1" })
        assertTrue(links.all { it.right > it.left && it.bottom > it.top })
    }
}
