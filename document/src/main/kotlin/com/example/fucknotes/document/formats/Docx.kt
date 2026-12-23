package com.example.fucknotes.document.formats

import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.code.withCodeColors
import com.example.fucknotes.document.formats.docx.DocxPackage
import com.example.fucknotes.document.formats.docx.DocxReader
import com.example.fucknotes.document.formats.docx.DocxWriter
import java.io.InputStream
import java.io.OutputStream

/** Word files. */
object Docx {
    /**
     * Reads a `.docx` from any program. Throws [UnreadableFile], with a sentence for the user, when it
     * is not one or cannot be opened safely; anything less becomes a warning. Does not close [input].
     */
    fun read(input: InputStream): ImportedDocument = DocxPackage.open(input).use { zip ->
        try {
            DocxReader(zip).read()
        } catch (e: UnreadableFile) {
            throw e
        } catch (e: StackOverflowError) {
            throw UnreadableFile("This file is too complex to open.", e)
        } catch (e: RuntimeException) {
            throw UnreadableFile("This file is damaged and cannot be opened.", e)
        }
    }

    /**
     * Writes a `.docx` and leaves [out] open. [media] gives a picture's bytes, asked for one at a time.
     * Word cannot show every format: a caller that can turn WebP into PNG should hand over the PNG.
     *
     * [pages] is the page each heading is on, by block id, for the table of contents; without it Word
     * fills the numbers in when it opens the file.
     */
    fun write(
        document: RichDocument, title: String, author: String, media: (sha256: String) -> ByteArray?, out: OutputStream,
        pages: Map<String, Int> = emptyMap(),
    ) = DocxWriter(document.withCodeColors(), title, author, media, pages).write(out)
}
