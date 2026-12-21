package com.example.fucknotes.document.edit

import com.example.fucknotes.document.Block
import com.example.fucknotes.document.BuiltInStyles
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
import com.example.fucknotes.document.plainText

/** What a paste keeps of how the copied text looked. */
enum class PasteStyle {
    /** All of it. */
    SOURCE,
    /** Bold, italic, lists, tables, links and pictures, in the font, size and colour of the place it goes to. */
    MERGE,
    /** Only the words. */
    TEXT,
}

/** The selection as a document of its own, with the styles, notes and comments it uses. */
fun EditState.copySelection(): RichDocument? {
    if (selection.collapsed) return null
    val selected = document.selected(selection)
    val blocks: List<Block> = selected.cells?.let { listOf(cut(it)) } ?: selected.parts
        .filter { it.block is Paragraph || it.end > it.start }
        .map { part -> (part.block as? Paragraph)?.slice(part.start, part.end) ?: part.block }
    if (blocks.isEmpty()) return null
    val used = listOf(blocks).flatMap { it.paragraphsOnly() }
    val notes = used.flatMap { p -> p.spans.mapNotNull { it.format.footnote } }.toSet()
    val comments = used.flatMap { p -> p.spans.mapNotNull { it.format.comment } }.toSet()
    return RichDocument(setup = document.setup, blocks = blocks, styles = document.styles,
        footnotes = document.footnotes.filterKeys { it in notes }, comments = document.comments.filterKeys { it in comments })
}

private fun EditState.cut(range: CellRange): TableBlock {
    val table = document.blocks[range.table] as TableBlock
    val entries = TableGrid(table).inside(range).map { it.copy(row = it.row - range.top, column = it.column - range.left) }
    return TableGrid.toTable(table, table.columns.subList(range.left, range.right + 1), table.rows.subList(range.top, range.bottom + 1), entries)
}

/** The same content under new ids: ids must stay unique, and a note pasted twice is two notes. */
fun RichDocument.withFreshIds(): RichDocument {
    val notes = footnotes.keys.associateWith { newBlockId() }
    val remarks = comments.keys.associateWith { newBlockId() }
    val lists = HashMap<String, String>()
    fun fresh(p: Paragraph): Paragraph {
        val list = p.format.list
        val spans = if (p.spans.none { it.format.footnote != null || it.format.comment != null }) p.spans else p.spans.map { span ->
            span.copy(format = span.format.copy(footnote = span.format.footnote?.let(notes::get), comment = span.format.comment?.let(remarks::get)))
        }
        // The mark of a note whose words were not copied along has nothing to show.
        val lost = p.spans.indices.any { p.spans[it].format.footnote != null && spans[it].format.footnote == null }
        val made = p.copy(id = newBlockId(), spans = normalised(p.text.length, spans.filter { !it.format.isPlain }),
            format = if (list != null && list.listId.isNotEmpty()) p.format.copy(list = list.copy(listId = lists.getOrPut(list.listId) { newBlockId() })) else p.format)
        if (!lost) return made
        var clean = made
        for (i in clean.text.indices.reversed()) if (clean.text[i] == CharFormat.OBJECT && clean.formatAt(i).let { it.equation == null && it.field == null && it.footnote == null })
            clean = clean.replaceRange(i, i + 1, "", CharFormat.Plain)
        return clean
    }
    return copy(
        blocks = blocks.map { block ->
            when (block) {
                is Paragraph -> fresh(block)
                is TableBlock -> block.copy(id = newBlockId(), rows = block.rows.map { row ->
                    row.copy(cells = row.cells.map { it.copy(id = newBlockId(), blocks = it.blocks.map(::fresh)) })
                })
                is ImageBlock -> block.copy(id = newBlockId())
                is DividerBlock -> block.copy(id = newBlockId())
                is PageBreakBlock -> block.copy(id = newBlockId())
                is ContentsBlock -> block.copy(id = newBlockId())
            }
        },
        footnotes = footnotes.entries.associate { (id, note) -> notes.getValue(id) to note.map(::fresh) },
        comments = comments.mapKeys { remarks.getValue(it.key) },
    )
}

fun EditState.paste(source: RichDocument, style: PasteStyle): EditState {
    if (style == PasteStyle.TEXT) return insertText(source.plainText())
    val state = ready()
    val at = state.document.locate(state.caret.block) ?: return this
    val here = at.block as Paragraph
    val look = (state.pending ?: here.typingFormat(state.caret.offset)).copy(link = null, comment = null)
    var fragment = source.repaired().let { fixed ->
        // The empty line that keeps a table from ending a document is not part of what was copied.
        if (fixed.blocks.size > source.blocks.size) fixed.copy(blocks = fixed.blocks.dropLast(1)) else fixed
    }.withFreshIds()
    if (style == PasteStyle.MERGE) fragment = fragment.merged(look)
    val document = state.document.copy(
        styles = fragment.styles.filterKeys { it !in state.document.styles && it !in BuiltInStyles.byName } + state.document.styles,
        footnotes = state.document.footnotes + fragment.footnotes, comments = state.document.comments + fragment.comments)
    val ready = EditState(document, state.selection)
    val cell = at.container as? Container.Cell
    val table = fragment.blocks.singleOrNull() as? TableBlock
    if (cell != null && table != null) return ready.fillCells(cell, table)
    val items = if (at.container == Container.Body) fragment.blocks else fragment.blocks.paragraphsOnly()
    if (items.isEmpty()) return state
    return ready.insertBlocks(at, here, items)
}

private fun EditState.insertBlocks(at: Location, here: Paragraph, items: List<Block>): EditState {
    val head = here.slice(0, caret.offset)
    val tail = here.slice(caret.offset, here.text.length)
    val first = items.first()
    if (items.size == 1 && first is Paragraph) {
        // Some words go into the paragraph; a paragraph on an empty line brings its own format.
        val joined = if (here.text.isEmpty()) first.copy(id = here.id, format = if (first.format == ParagraphFormat()) here.format else first.format) else head.plus(first).plus(tail)
        return caretAt(document.withBlock(at, joined), here.id, caret.offset + first.text.length)
    }
    val result = ArrayList<Block>(items)
    if (first is Paragraph) result[0] = if (head.text.isEmpty()) first.copy(id = here.id) else head.plus(first)
    else if (head.text.isNotEmpty()) result.add(0, head)
    val last = result.last()
    val end: DocPosition
    if (last is Paragraph) {
        end = DocPosition(last.id, last.text.length)
        if (tail.text.isNotEmpty()) result[result.size - 1] = last.plus(tail).copy(format = here.format)
    } else {
        val next = tail.copy(id = newBlockId())
        end = DocPosition(next.id, 0)
        result += next
    }
    return EditState(replaceBlocks(at.container, at.index, at.index + 1, result), DocSelection(end))
}

/** Copied cells pasted into a table go into its cells from the caret on, with new rows where they run out. */
private fun EditState.fillCells(cell: Container.Cell, from: TableBlock): EditState {
    var state = this
    val source = TableGrid(from)
    val start = TableGrid(document.blocks[cell.table] as TableBlock).entry(cell.row, cell.cell)
    while (true) {
        val table = state.document.blocks[cell.table] as TableBlock
        if (table.rows.size >= start.row + from.rows.size) break
        state = state.copy(selection = DocSelection(table.rows.last().cells.last().end())).insertRow(below = true)
    }
    val table = state.document.blocks[cell.table] as TableBlock
    val grid = TableGrid(table)
    var last = start.cell
    val filled = grid.entries.map { e ->
        val given = source.entries.firstOrNull { it.row == e.row - start.row && it.column == e.column - start.column } ?: return@map e
        e.copy(cell = e.cell.copy(blocks = given.cell.blocks, shading = given.cell.shading ?: e.cell.shading)).also { last = it.cell }
    }
    val done = TableGrid.toTable(table, table.columns, table.rows, filled)
    return EditState(state.document.copy(blocks = state.document.blocks.replaced(cell.table, done)), DocSelection(last.end()))
}

/** Structure and emphasis stay; font, size and colour become those of [look]. */
private fun RichDocument.merged(look: CharFormat): RichDocument {
    fun merge(p: Paragraph): Paragraph = p.mapFormat(0, p.text.length) {
        CharFormat(it.bold ?: look.bold, it.italic ?: look.italic, it.underline ?: look.underline, it.strike ?: look.strike, look.font, look.size, look.color,
            look.highlight, it.script, look.letterSpacing, look.caps, it.link, it.footnote, it.comment, it.equation, it.field)
    }.withFormat(ParagraphFormat(if (p.format.style in BuiltInStyles.byName) p.format.style else BuiltInStyles.NORMAL, align = p.format.align, list = p.format.list))
    return copy(blocks = blocks.map { block ->
        when (block) {
            is Paragraph -> merge(block)
            is TableBlock -> block.copy(rows = block.rows.map { row -> row.copy(cells = row.cells.map { it.copy(blocks = it.blocks.map(::merge)) }) })
            else -> block
        }
    }, footnotes = footnotes.mapValues { (_, note) -> note.map(::merge) })
}
