package com.example.fucknotes.data.document

import com.example.fucknotes.document.Block
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ContentsBlock
import com.example.fucknotes.document.DividerBlock
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.PageBreakBlock
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.newBlockId

/** One note on its way into a merged document. */
internal class MergePart(val title: String, val document: RichDocument)

/**
 * Several notes after each other as one document, each under its own title.
 *
 * The page and its header and footer are the first note's. A style two notes define differently is
 * also the first one's: the alternative is a list full of near-identical styles.
 */
internal fun mergeDocuments(parts: List<MergePart>): RichDocument {
    val fresh = parts.map { it.title to it.document.withFreshIds() }
    return fresh.first().second.copy(
        blocks = fresh.flatMap { (title, document) ->
            val heading = if (title.isBlank()) emptyList() else listOf(Paragraph(text = title, format = ParagraphFormat("Heading 1")))
            heading + document.blocks
        },
        styles = fresh.asReversed().fold(emptyMap()) { all, (_, document) -> all + document.styles },
        footnotes = fresh.fold(emptyMap()) { all, (_, document) -> all + document.footnotes },
        comments = fresh.fold(emptyMap()) { all, (_, document) -> all + document.comments },
    )
}

/**
 * The same document under new ids, so a note can be merged with its own copy. Everything that
 * names an id follows: links to a place, footnotes, comments, and lists that count on.
 */
internal fun RichDocument.withFreshIds(): RichDocument {
    val ids = HashMap<String, String>()
    fun fresh(id: String) = if (id.isEmpty()) id else ids.getOrPut(id) { newBlockId() }
    fun CharFormat.renamed() = if (link?.startsWith("#") != true && footnote == null && comment == null) this else copy(
        link = link?.let { if (it.startsWith("#")) "#" + fresh(it.drop(1)) else it },
        footnote = footnote?.let(::fresh), comment = comment?.let(::fresh),
    )
    fun Paragraph.renamed() = copy(
        id = fresh(id), spans = spans.map { it.copy(format = it.format.renamed()) },
        format = format.list?.let { format.copy(list = it.copy(listId = fresh(it.listId))) } ?: format,
    )
    fun Block.renamed(): Block = when (this) {
        is Paragraph -> renamed()
        is TableBlock -> copy(id = fresh(id), rows = rows.map { row ->
            row.copy(cells = row.cells.map { cell -> cell.copy(id = fresh(cell.id), blocks = cell.blocks.map { it.renamed() }) })
        })
        is ImageBlock -> copy(id = fresh(id))
        is DividerBlock -> copy(id = fresh(id))
        is PageBreakBlock -> copy(id = fresh(id))
        is ContentsBlock -> copy(id = fresh(id))
    }
    return copy(
        blocks = blocks.map { it.renamed() },
        header = header.map { it.renamed() }, footer = footer.map { it.renamed() },
        footnotes = footnotes.map { (id, text) -> fresh(id) to text.map { it.renamed() } }.toMap(),
        comments = comments.mapKeys { (id, _) -> fresh(id) },
    )
}
