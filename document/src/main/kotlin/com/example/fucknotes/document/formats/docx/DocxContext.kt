package com.example.fucknotes.document.formats.docx

import com.example.fucknotes.document.Block
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.Span
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.formats.ImportNotes

/** What all stories of one file (body, notes, headers) share while it is read. */
internal class DocxContext(val zip: DocxPackage, val notes: ImportNotes) {
    val theme = DocxTheme(zip.related("theme")?.xml)
    val formats = DocxFormats(theme)
    val styles = DocxStyles(zip.related("styles")?.xml, formats)
    val numbering = DocxNumbering(zip.related("numbering")?.xml, styles)
    val comments = DocxComments(zip)
    var contentWidth = 451f

    /** Bookmark name to the block it is in. */
    val bookmarks = HashMap<String, String>()
    /** Ids of notes in the order the text mentions them: "fn3", "en1". */
    val mentioned = LinkedHashSet<String>()

    /** Links inside the document name bookmarks until every block is known. */
    fun resolveLinks(document: RichDocument): RichDocument {
        fun span(span: Span): Span? {
            val link = span.format.link ?: return span
            if (!link.startsWith(PLACE)) return span
            val target = bookmarks[link.substring(PLACE.length)]
            val format = span.format.copy(link = target?.let { "#$it" })
            return if (format.isPlain) null else span.copy(format = format)
        }
        fun paragraph(p: Paragraph): Paragraph =
            if (p.spans.none { it.format.link?.startsWith(PLACE) == true }) p else p.copy(spans = p.spans.mapNotNull(::span))
        fun block(b: Block): Block = when (b) {
            is Paragraph -> paragraph(b)
            is TableBlock -> b.copy(rows = b.rows.map { row -> row.copy(cells = row.cells.map { cell -> cell.copy(blocks = cell.blocks.map(::paragraph)) }) })
            else -> b
        }
        return document.copy(
            blocks = foldCaptions(document.blocks).map(::block), header = document.header.map(::paragraph), footer = document.footer.map(::paragraph),
            footnotes = document.footnotes.mapValues { (_, note) -> note.map(::paragraph) },
        )
    }

    /** A plain caption right below a picture is the picture's own. */
    private fun foldCaptions(blocks: List<Block>): List<Block> {
        val out = ArrayList<Block>(blocks.size)
        for (block in blocks) {
            val picture = out.lastOrNull() as? ImageBlock
            if (picture != null && picture.caption.isEmpty() && block is Paragraph && block.text.isNotBlank() && block.spans.isEmpty() && block.format == CAPTION) {
                out[out.lastIndex] = picture.copy(caption = block.text)
                for (entry in bookmarks) if (entry.value == block.id) entry.setValue(picture.id)
            } else {
                out += block
            }
        }
        return out
    }

    companion object {
        /** Marks a link to a bookmark; no address can begin with it. */
        const val PLACE = "\u0000bookmark:"
        val CAPTION = com.example.fucknotes.document.ParagraphFormat("Caption")

        private val UNSAFE = listOf("javascript:", "vbscript:", "data:")

        fun safeLink(address: String?): String? =
            address?.trim()?.takeIf { it.isNotEmpty() && UNSAFE.none { bad -> it.startsWith(bad, ignoreCase = true) } }

        fun place(bookmark: String): String = PLACE + bookmark
        fun linkOnly(link: String?) = CharFormat(link = link)
    }
}
