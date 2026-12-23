package com.example.fucknotes.document.formats

import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.code.withCodeColors
import com.example.fucknotes.document.formats.html.HtmlReader
import com.example.fucknotes.document.formats.html.HtmlWriter

/** HTML, for the clipboard and for export. */
object HtmlDocument {
    /**
     * Reads what browsers, mail, Word, Google Docs and Notes put on the clipboard. Never fails, runs
     * no scripts and fetches nothing: [media] may hand over the bytes of a picture the page only
     * names, such as the files Word leaves beside its clipboard text.
     */
    fun read(html: String, media: (source: String) -> ByteArray?): ImportedDocument = HtmlReader(html, media).read()

    fun read(html: String): ImportedDocument = read(html) { null }

    /** A whole page with inline styles and pictures as data, so it can be pasted, mailed or saved as it is. */
    fun write(document: RichDocument, media: (sha256: String) -> ByteArray? = { null }): String = HtmlWriter(document.withCodeColors(), media).write()
}
