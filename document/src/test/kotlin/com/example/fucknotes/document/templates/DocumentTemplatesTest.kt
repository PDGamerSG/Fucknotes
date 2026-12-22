package com.example.fucknotes.document.templates

import com.example.fucknotes.document.Block
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.DocumentCodec
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.plainText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentTemplatesTest {
    private fun RichDocument.paragraphs(): List<Paragraph> = header + footer + blocks.flatMap {
        when (it) {
            is Paragraph -> listOf(it)
            is TableBlock -> it.rows.flatMap { row -> row.cells.flatMap { cell -> cell.blocks } }
            else -> emptyList()
        }
    }

    @Test fun everyTemplateIsAValidDocumentThatSurvivesStorage() {
        assertEquals(DocumentTemplates.all.size, DocumentTemplates.all.map { it.id }.toSet().size)
        for (template in DocumentTemplates.all) {
            val document = template.create()
            assertEquals(template.id, document, DocumentCodec.decode(DocumentCodec.encode(document)))
            for (paragraph in document.paragraphs()) {
                assertTrue("${template.id}: ${paragraph.format.style}", document.style(paragraph.format.style).name == paragraph.format.style)
                var end = 0
                for (span in paragraph.spans) {
                    assertTrue(span.start >= end && span.start < span.end && span.end <= paragraph.text.length)
                    end = span.end
                }
                // An object character without its field would print as a box.
                paragraph.text.forEachIndexed { i, c ->
                    if (c == CharFormat.OBJECT) assertNotNull(paragraph.spans.first { i in it.start until it.end }.format.field)
                }
            }
        }
    }

    @Test fun tablesFillThePageExactly() {
        for (template in DocumentTemplates.all) {
            val document = template.create()
            document.blocks.filterIsInstance<TableBlock>().forEach { table ->
                assertEquals(document.setup.contentWidth, table.columns.sum(), 0.1f)
                assertTrue(table.rows.all { it.cells.size == table.columns.size })
            }
        }
    }

    @Test fun twoFromTheSameTemplateShareNoIds() {
        for (template in DocumentTemplates.all) {
            val ids = listOf(template.create(), template.create()).flatMap { it.blocks }.map(Block::id)
            assertEquals(template.id, ids.size, ids.toSet().size)
        }
    }

    @Test fun onlyTheBlankOneIsEmpty() {
        assertEquals("", DocumentTemplates.blank.create().plainText())
        assertTrue(DocumentTemplates.all.drop(1).all { it.create().plainText().isNotBlank() })
        assertEquals("blank", DocumentTemplates.byId("gone").id)
    }
}
