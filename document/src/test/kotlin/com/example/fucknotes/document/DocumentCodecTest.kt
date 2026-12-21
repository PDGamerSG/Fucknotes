package com.example.fucknotes.document

import org.junit.Assert.*
import org.junit.Test

class DocumentCodecTest {
    private val sample = RichDocument(
        blocks = listOf(
            Paragraph(text = "Heading", format = ParagraphFormat("Heading 1")),
            Paragraph(text = "Some bold words", spans = listOf(Span(5, 9, CharFormat(bold = true, size = 14f)))),
            TableBlock(columns = listOf(100f, 100f), rows = listOf(TableRow(listOf(
                TableCell(blocks = listOf(Paragraph(text = "a"))), TableCell(blocks = listOf(Paragraph(text = "b"))))))),
            ImageBlock(sha256 = "ab", extension = "png", width = 100f, height = 50f, caption = "Figure"),
            PageBreakBlock(), DividerBlock(), ContentsBlock(),
        ),
        footer = listOf(Paragraph(text = CharFormat.OBJECT.toString(), spans = listOf(Span(0, 1, CharFormat(field = Field.PAGE))))),
    )

    @Test fun everythingComesBack() = assertEquals(sample, DocumentCodec.decode(DocumentCodec.encode(sample)))

    @Test fun blankTextIsAnEmptyDocument() = assertEquals("", DocumentCodec.decode("").plainText())

    @Test fun plainTextReadsLikeThePage() = assertEquals("Heading\nSome bold words\na\tb\nFigure", sample.plainText())

    @Test fun aNewerDocumentIsRefusedEvenWithUnknownBlocks() {
        assertThrows(NewerDocument::class.java) { DocumentCodec.decode("""{"version":99,"blocks":[{"t":"hologram","id":"x"}]}""") }
    }

    @Test fun aHeadingResolvesThroughNormal() {
        val heading = sample.blocks[0] as Paragraph
        assertEquals(20f, sample.baseChar(heading).size)
        assertEquals(BuiltInStyles.DEFAULT_FONT, sample.baseChar(heading).font)
        assertEquals(1.15f, sample.resolved(heading).lineSpacing)
        assertEquals("Heading 1", sample.resolved(heading).style)
    }
}
