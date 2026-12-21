package com.example.fucknotes.data.document

import com.example.fucknotes.data.model.ChecklistItem
import com.example.fucknotes.document.Block
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.Comment
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.ListItem
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.Span
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.TableCell
import com.example.fucknotes.document.TableRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentMergeTest {
    private fun linked(id: String, link: String? = null, footnote: String? = null, comment: String? = null) =
        Paragraph(id = id, text = "text", spans = listOf(Span(0, 4, CharFormat(link = link, footnote = footnote, comment = comment))))

    @Test fun aDocumentMergedWithItsOwnCopyKeepsEveryLinkInsideItsHalf() {
        val document = RichDocument(
            blocks = listOf(
                linked("target"), linked("a", link = "#target"), linked("b", link = "https://example.com"),
                linked("c", footnote = "f1", comment = "c1"),
                TableBlock(id = "t", columns = listOf(100f), rows = listOf(TableRow(cells = listOf(TableCell(id = "cell", blocks = listOf(linked("in"))))))),
            ),
            footnotes = mapOf("f1" to listOf(Paragraph(id = "note", text = "the note"))),
            comments = mapOf("c1" to Comment(text = "why?")),
        )
        val merged = mergeDocuments(listOf(MergePart("One", document), MergePart("", document)))
        val ids = merged.blocks.map(Block::id)
        assertEquals(ids.size, ids.toSet().size)
        assertEquals("Only a named note gets a heading", 1 + 2 * document.blocks.size, merged.blocks.size)
        for (half in listOf(merged.blocks.subList(1, 6), merged.blocks.subList(6, 11))) {
            val texts = half.filterIsInstance<Paragraph>().map { it to it.spans.single().format }
            assertEquals("#" + texts[0].first.id, texts[1].second.link)
            assertEquals("https://example.com", texts[2].second.link)
            assertEquals("the note", merged.footnotes.getValue(texts[3].second.footnote!!).single().text)
            assertEquals("why?", merged.comments.getValue(texts[3].second.comment!!).text)
        }
        assertEquals(2, merged.footnotes.size)
    }

    @Test fun listsOfTwoNotesDoNotCountOnIntoEachOther() {
        val item = Paragraph(text = "x", format = ParagraphFormat(list = ListItem(ListKind.NUMBER, listId = "list")))
        val document = RichDocument(blocks = listOf(item, item.copy(id = "second")))
        val lists = mergeDocuments(listOf(MergePart("", document), MergePart("", document)))
            .blocks.map { (it as Paragraph).format.list!!.listId }
        assertEquals(lists[0], lists[1])
        assertEquals(lists[2], lists[3])
        assertNotEquals(lists[0], lists[2])
    }

    @Test fun blankMeansNothingWasPutIn() {
        assertTrue(RichDocument().isBlank())
        assertTrue(RichDocument(blocks = listOf(Paragraph(text = " "), Paragraph(format = ParagraphFormat("Title")))).isBlank())
        assertFalse(RichDocument(blocks = listOf(Paragraph(text = "a"))).isBlank())
        assertFalse(RichDocument(header = listOf(Paragraph(text = "a"))).isBlank())
        assertFalse(RichDocument(blocks = listOf(ImageBlock(sha256 = "s", extension = "png", width = 1f, height = 1f))).isBlank())
    }

    @Test fun otherNotesBecomeBlocks() {
        val list = documentOfChecklist(listOf(ChecklistItem("1", "milk", true), ChecklistItem("2", "tea", false)))
            .blocks.map { it as Paragraph }
        assertEquals(listOf(true, false), list.map { it.format.list!!.checked })
        assertEquals(listOf("a", "", "b"), documentOfWords("a\r\n\r\nb\n\n").blocks.map { (it as Paragraph).text })
    }
}
