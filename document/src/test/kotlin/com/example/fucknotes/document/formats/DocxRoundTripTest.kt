package com.example.fucknotes.document.formats

import com.example.fucknotes.document.*
import com.example.fucknotes.document.CharFormat.Companion.OBJECT
import org.junit.Assert.*
import org.junit.Test

class DocxRoundTripTest {
    private val media = (1..3).associate { seed -> picture(seed = seed).let { sha256(it) to it } }

    private fun check(document: RichDocument, message: String = "") {
        val back = document.docx(media = media).readDocx()
        val expected = document.canonical()
        val actual = back.document.canonical()
        // Block by block first: one difference in a long document must be readable.
        for (i in expected.blocks.indices) assertEquals("$message block $i", expected.blocks[i], actual.blocks.getOrNull(i))
        assertEquals(message, expected, actual)
        assertEquals(message, emptyList<String>(), back.warnings)
        assertEquals(document.pictures().map { it.sha256 }.toSet(), back.media.keys)
        for ((sha, bytes) in back.media) assertArrayEquals(media[sha], bytes.bytes)
    }

    @Test fun anEmptyDocument() = check(RichDocument())

    @Test fun everyRandomDocumentComesBack() { for (seed in 1..150) check(RandomDocument(seed, media).build(), "seed $seed") }

    @Test fun everyBuiltInStyleStaysTheAppsOwn() {
        val document = RichDocument(blocks = BuiltInStyles.all.map { Paragraph(text = it.name, format = ParagraphFormat(it.name)) })
        val back = document.docx().readDocx().document
        assertEquals(emptyMap<String, NamedStyle>(), back.styles)
        assertEquals(document.blocks.map { (it as Paragraph).format }, back.blocks.map { (it as Paragraph).format })
    }

    @Test fun aChangedNormalComesBack() {
        val normal = BuiltInStyles.normal.copy(char = BuiltInStyles.normal.char.copy(font = "Inter", size = 13f, color = 0xFF112233.toInt()),
            paragraph = BuiltInStyles.normal.paragraph.copy(align = Align.JUSTIFY, spaceAfter = 0f, indentStart = 12f))
        check(RichDocument(styles = mapOf("Normal" to normal), blocks = listOf(Paragraph(text = "Changed"), Paragraph(text = "Head", format = ParagraphFormat("Heading 2")))))
    }

    @Test fun linksToBlocksFindThemAgain() {
        val target = Paragraph(id = "aaaa-1", text = "Target", format = ParagraphFormat("Heading 1"))
        val table = TableBlock(id = "bbbb-2", columns = listOf(100f), rows = listOf(TableRow(listOf(TableCell(blocks = listOf(Paragraph(id = "cccc-3", text = "In a cell")))))))
        val image = ImageBlock(id = "dddd-4", sha256 = media.keys.first(), extension = "png", width = 90f, height = 60f, caption = "A picture")
        fun to(id: String) = Paragraph(text = "go", spans = listOf(Span(0, 2, CharFormat(link = "#$id"))))
        check(RichDocument(blocks = listOf(to("aaaa-1"), target, to("cccc-3"), table, to("dddd-4"), image)))
    }

    @Test fun aListThatStartsAgainAndOneThatGoesOn() {
        fun item(list: String, level: Int, start: Int? = null) = Paragraph(text = "x", format = ParagraphFormat(list = ListItem(ListKind.NUMBER, level, list, startAt = start)))
        check(RichDocument(blocks = listOf(item("a", 0), item("a", 1), item("b", 0, 5), item("a", 0), item("b", 0), item("a", 0, 1), item("a", 1, 3), item("a", 1))))
    }

    @Test fun aPictureWithoutBytesLeavesItsWords() {
        val document = RichDocument(blocks = listOf(ImageBlock(sha256 = "00", extension = "png", width = 10f, height = 10f, alt = "A red kite", caption = "Figure 1")))
        assertEquals("[A red kite]\nFigure 1", document.docx().readDocx().document.plainText())
    }

    @Test fun aCaptionStaysWithAFloatingPicture() {
        val image = ImageBlock(sha256 = media.keys.first(), extension = "png", width = 90f, height = 60f, wrap = ImageWrap.SQUARE_END, caption = "Beside the text")
        check(RichDocument(blocks = listOf(image, Paragraph(text = "Text"), image.copy(id = "x", caption = ""), image.copy(id = "y", caption = ""), Paragraph(), image.copy(id = "z", caption = ""))))
    }

    @Test fun titleAndAwkwardCharactersSurvive() {
        val text = "tab\there\nnew line  two spaces & <tags> \u0001\u0008 half \uD83D done \uFFFE"
        val back = RichDocument(blocks = listOf(Paragraph(text = text))).docx(title = "A \"title\" & <more>").readDocx()
        assertEquals("A \"title\" & <more>", back.title)
        assertEquals("tab\there\nnew line  two spaces & <tags>  half \uFFFD done ", (back.document.blocks[0] as Paragraph).text)
    }

    @Test fun damagedDocumentsAreStillWritten() {
        // Spans out of place, rows with too few and too many cells, spans beyond the grid.
        val broken = RichDocument(blocks = listOf(
            Paragraph(text = "abc", spans = listOf(Span(2, 99, CharFormat(bold = true)), Span(-4, 1, CharFormat(italic = true)))),
            TableBlock(columns = listOf(50f, 50f), rows = listOf(TableRow(emptyList()), TableRow(List(5) { TableCell(columnSpan = 9, rowSpan = 9) }), TableRow(listOf(TableCell(blocks = emptyList()))))),
            Paragraph(text = "$OBJECT$OBJECT", spans = listOf(Span(0, 2, CharFormat(field = Field.PAGE)))),
            Paragraph(text = "link", spans = listOf(Span(0, 4, CharFormat(link = "http://a b/ü|%zz\"")))),
        ))
        val back = broken.docx().readDocx()
        assertTrue(back.document.plainText().startsWith("abc"))
        assertEquals(2, (back.document.blocks[2] as Paragraph).text.length)
        assertEquals("http://a%20b/%C3%BC%7C%25zz%22", (back.document.blocks[3] as Paragraph).spans[0].format.link)
    }

    @Test fun unknownLatexStaysReadable() {
        val back = RichDocument(blocks = listOf(Paragraph(text = "$OBJECT", spans = listOf(Span(0, 1, CharFormat(equation = "\\tikz{x}")))))).docx().readDocx()
        assertEquals("\\tikz{x}", back.document.plainText())
    }
}
