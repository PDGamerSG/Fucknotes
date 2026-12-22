package com.example.fucknotes.data.document

import com.example.fucknotes.document.ListItem
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.newBlockId
import com.example.fucknotes.data.model.ChecklistItem

/** Nothing has been put in this document: only empty paragraphs, whatever they are styled as. */
internal fun RichDocument.isBlank(): Boolean =
    (blocks + header + footer).all { it is Paragraph && it.text.isBlank() }

/** Plain words as a document, one paragraph for each line. */
internal fun documentOfWords(words: String): RichDocument =
    RichDocument(blocks = words.trimEnd().lines().map { Paragraph(text = it.trimEnd('\r')) })

internal fun documentOfChecklist(items: List<ChecklistItem>): RichDocument {
    val list = newBlockId()
    return RichDocument(blocks = items.map {
        Paragraph(text = it.text, format = ParagraphFormat(list = ListItem(ListKind.CHECK, listId = list, checked = it.checked)))
    }.ifEmpty { listOf(Paragraph()) })
}
