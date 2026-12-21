package com.example.fucknotes.document.edit

import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.Span
import com.example.fucknotes.document.TableBlock

/** Everything that must hold in any document, as a list of what does not. */
internal fun EditState.problems(): List<String> {
    val problems = ArrayList<String>()
    val ids = HashSet<String>()
    fun check(p: Paragraph) {
        if (!ids.add(p.id)) problems += "id twice ${p.id}"
        var end = 0
        var last: Span? = null
        for (span in p.spans) {
            if (span.start < end) problems += "overlap in ${p.spans}"
            if (span.end <= span.start || span.end > p.text.length) problems += "bad span $span in ${p.text.length}"
            if (span.format.isPlain) problems += "plain span"
            if (last != null && last.end == span.start && last.format == span.format) problems += "not joined"
            span.format.footnote?.let { if (it !in document.footnotes) problems += "note without words" }
            span.format.comment?.let { if (it !in document.comments) problems += "comment without words" }
            end = span.end
            last = span
        }
        if ('\r' in p.text) problems += "carriage return"
    }
    if (document.blocks.lastOrNull() !is Paragraph) problems += "no line at the end"
    for (block in document.blocks) {
        if (block is Paragraph) { check(block); continue }
        if (!ids.add(block.id)) problems += "id twice ${block.id}"
        if (block !is TableBlock) continue
        if (block.rows.isEmpty() || block.columns.isEmpty()) problems += "empty table"
        val taken = Array(block.rows.size) { IntArray(block.columns.size) }
        for (e in TableGrid(block).entries) {
            if (e.columnSpan != e.cell.columnSpan || e.rowSpan != e.cell.rowSpan) problems += "span sticks out"
            for (r in e.row..e.bottom) for (c in e.column..e.right) taken[r][c]++
        }
        if (taken.any { row -> row.any { it != 1 } }) problems += "grid ${taken.map { it.toList() }}"
        for (row in block.rows) for (cell in row.cells) { if (cell.blocks.isEmpty()) problems += "empty cell"; cell.blocks.forEach(::check) }
    }
    (document.header + document.footer + document.footnotes.values.flatten()).forEach(::check)
    for (end in listOf(selection.anchor, selection.focus)) {
        val at = document.locate(end.block)
        if (at == null) problems += "selection in nothing" else if (end.offset !in 0..at.block.length) problems += "offset ${end.offset} past ${at.block.length}"
    }
    return problems
}

internal fun state(vararg texts: String): EditState = EditState.open(RichDocument(blocks = texts.map { Paragraph(text = it) }))
internal fun EditState.texts(): List<String> = document.blocks.map { (it as? Paragraph)?.text ?: "<${it::class.simpleName}>" }
internal fun EditState.paragraph(index: Int) = document.blocks[index] as Paragraph
internal fun EditState.caretTo(block: Int, offset: Int) = copy(selection = DocSelection(DocPosition(document.blocks[block].id, offset)), pending = null)
internal fun EditState.select(from: Int, start: Int, to: Int, end: Int) =
    copy(selection = DocSelection(DocPosition(document.blocks[from].id, start), DocPosition(document.blocks[to].id, end)), pending = null)
internal fun EditState.type(text: String): EditState = text.fold(this) { s, c -> s.insertText(c.toString()).let { it.autoformatted(c) ?: it } }
internal fun EditState.table(): TableBlock = document.blocks.filterIsInstance<TableBlock>().first()
internal fun EditState.inCell(row: Int, cell: Int) = copy(selection = DocSelection(table().rows[row].cells[cell].start()), pending = null)
internal fun EditState.cells(r1: Int, c1: Int, r2: Int, c2: Int) = copy(selection = DocSelection(table().rows[r1].cells[c1].start(), table().rows[r2].cells[c2].end()), pending = null)
