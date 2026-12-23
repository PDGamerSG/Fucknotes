package com.example.fucknotes.document.code

import com.example.fucknotes.document.Block
import com.example.fucknotes.document.BuiltInStyles
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.Span
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.edit.addSpan
import com.example.fucknotes.document.edit.forEachRun
import com.example.fucknotes.document.edit.mapFormat

/**
 * The document with the colours of its code stated in the text, for files other programs open. Our
 * own page never needs it: it colours code as it draws.
 */
internal fun RichDocument.withCodeColors(): RichDocument {
    val read = CodeBook().read(this)
    return if (read.isEmpty()) this else mapText { p -> read[p.id]?.let { p.colored(it) } ?: p }
}

/** Takes away what [withCodeColors] put in, so that a file read back is the document that was written. */
internal fun RichDocument.withoutCodeColors(): RichDocument = mapText { p ->
    if (p.format.style != BuiltInStyles.CODE || p.spans.none { CodeColors.isOne(it.format.color) }) p
    else p.mapFormat(0, p.text.length) { if (CodeColors.isOne(it.color)) it.copy(color = null) else it }
}

private fun Paragraph.colored(line: CodeLine): Paragraph {
    val out = ArrayList<Span>()
    var at = 0
    fun take(end: Int, color: Int?) {
        if (end > at) forEachRun(at, end) { from, to, own -> out.addSpan(from, to, if (color != null && own.takesColor()) own.copy(color = color) else own) }
        at = maxOf(at, end)
    }
    line.language.scan(text, line.state) { start, end, token -> take(start, null); take(end, CodeColors.of(token)) }
    take(text.length, null)
    return copy(spans = out)
}

private fun CharFormat.takesColor() = color == null && link == null && equation == null && footnote == null && field == null

/** Text and cells changed one paragraph at a time; what stays the same stays the same object. */
internal fun RichDocument.mapText(change: (Paragraph) -> Paragraph): RichDocument {
    var changed = false
    fun of(p: Paragraph) = change(p).also { if (it !== p) changed = true }
    val blocks = blocks.map { block: Block ->
        when (block) {
            is Paragraph -> of(block)
            is TableBlock -> block.copy(rows = block.rows.map { row -> row.copy(cells = row.cells.map { cell -> cell.copy(blocks = cell.blocks.map(::of)) }) })
            else -> block
        }
    }
    return if (changed) copy(blocks = blocks) else this
}
