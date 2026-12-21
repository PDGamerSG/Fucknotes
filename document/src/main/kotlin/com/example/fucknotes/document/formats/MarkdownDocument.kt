package com.example.fucknotes.document.formats

import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.formats.markdown.MarkdownReader
import com.example.fucknotes.document.formats.markdown.MarkdownWriter

/** Markdown as GitHub has it: tables, task lists, footnotes, alerts and formulas included. */
object MarkdownDocument {
    /** Never fails. [media] may hand over the bytes of a picture by the path or address the text gives. */
    fun read(text: String, media: (source: String) -> ByteArray?): ImportedDocument = MarkdownReader(text, media).read()

    fun read(text: String): ImportedDocument = read(text) { null }

    /** [picture] is where the text says a picture lies; the caller puts the file there. */
    fun write(document: RichDocument, picture: (ImageBlock) -> String): String = MarkdownWriter(document, picture).write()

    fun write(document: RichDocument): String = write(document) { "${it.sha256}.${it.extension}" }
}
