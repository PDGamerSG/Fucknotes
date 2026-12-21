package com.example.fucknotes.document.formats

import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.plainText
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

// Stand-ins with the signatures of the doc-formats piece. Delete this file when that piece is merged.

class ImportedDocument(val document: RichDocument, val media: Map<String, MediaBytes>, val title: String?, val warnings: List<String>)

class MediaBytes(val extension: String, val bytes: ByteArray)

object Docx {
    fun read(input: InputStream): ImportedDocument = throw IOException("Word files are not part of this build.")
    fun write(
        document: RichDocument, title: String, author: String, media: (sha256: String) -> ByteArray?, out: OutputStream,
        pages: Map<String, Int> = emptyMap(),
    ): Unit = throw IOException("Word files are not part of this build.")
}

object HtmlDocument {
    fun read(html: String, media: (source: String) -> ByteArray?): ImportedDocument = plain(html.replace(Regex("<[^>]*>"), " "))
    fun write(document: RichDocument, media: (sha256: String) -> ByteArray? = { null }): String = "<pre>${document.plainText()}</pre>"
}

object MarkdownDocument {
    fun read(text: String, media: (source: String) -> ByteArray?): ImportedDocument = plain(text)
    fun write(document: RichDocument, picture: (ImageBlock) -> String): String = document.plainText()
}

private fun plain(text: String) =
    ImportedDocument(RichDocument(blocks = text.lines().map { Paragraph(text = it) }), emptyMap(), null, emptyList())
