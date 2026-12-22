package com.example.fucknotes.document.edit

import com.example.fucknotes.document.Block
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.TableBlock

/**
 * A place in the text: a block's id and an offset in it. Paragraphs in table cells, the header, the
 * footer and footnotes have ids of their own, so one id is a full path. A block that is not a
 * paragraph has two places: 0 before it and 1 after it.
 */
data class DocPosition(val block: String, val offset: Int)

/** [focus] is the end that moves with Shift and the mouse. */
data class DocSelection(val anchor: DocPosition, val focus: DocPosition) {
    constructor(caret: DocPosition) : this(caret, caret)
    val collapsed: Boolean get() = anchor == focus
}

/** The lists of blocks a document is made of. */
sealed interface Container {
    data object Body : Container
    data object Header : Container
    data object Footer : Container
    data class Footnote(val id: String) : Container
    /** [table] is the index of the table in the body, [cell] an index into the row's cells. */
    data class Cell(val table: Int, val row: Int, val cell: Int) : Container
}

/** Where a block is right now. */
data class Location(val container: Container, val index: Int, val block: Block)

fun RichDocument.locate(id: String): Location? {
    for (i in blocks.indices) if (blocks[i].id == id) return Location(Container.Body, i, blocks[i])
    for (i in blocks.indices) {
        val table = blocks[i] as? TableBlock ?: continue
        table.rows.forEachIndexed { r, row ->
            row.cells.forEachIndexed { c, cell ->
                cell.blocks.forEachIndexed { p, paragraph -> if (paragraph.id == id) return Location(Container.Cell(i, r, c), p, paragraph) }
            }
        }
    }
    fun search(container: Container, paragraphs: List<Paragraph>): Location? {
        val at = paragraphs.indexOfFirst { it.id == id }
        return if (at < 0) null else Location(container, at, paragraphs[at])
    }
    search(Container.Header, header)?.let { return it }
    search(Container.Footer, footer)?.let { return it }
    for ((key, note) in footnotes) search(Container.Footnote(key), note)?.let { return it }
    return null
}

fun RichDocument.contents(container: Container): List<Block> = when (container) {
    Container.Body -> blocks
    Container.Header -> header
    Container.Footer -> footer
    is Container.Footnote -> footnotes[container.id].orEmpty()
    is Container.Cell -> (blocks[container.table] as TableBlock).rows[container.row].cells[container.cell].blocks
}

/** The document with one of its lists replaced. Only the body holds anything but paragraphs. */
fun RichDocument.withContents(container: Container, items: List<Block>): RichDocument = when (container) {
    Container.Body -> copy(blocks = items)
    Container.Header -> copy(header = items.paragraphsOnly())
    Container.Footer -> copy(footer = items.paragraphsOnly())
    is Container.Footnote -> copy(footnotes = footnotes + (container.id to items.paragraphsOnly()))
    is Container.Cell -> {
        val table = blocks[container.table] as TableBlock
        val row = table.rows[container.row]
        val cells = row.cells.replaced(container.cell, row.cells[container.cell].copy(blocks = items.paragraphsOnly()))
        copy(blocks = blocks.replaced(container.table, table.copy(rows = table.rows.replaced(container.row, row.copy(cells = cells)))))
    }
}

fun RichDocument.withBlock(at: Location, block: Block): RichDocument =
    if (block === at.block) this else withContents(at.container, contents(at.container).replaced(at.index, block))

/** Tables become their cells' paragraphs; anything else without words is left out. */
internal fun List<Block>.paragraphsOnly(): List<Paragraph> {
    if (all { it is Paragraph }) {
        @Suppress("UNCHECKED_CAST")
        return this as List<Paragraph>
    }
    return flatMap { block ->
        when (block) {
            is Paragraph -> listOf(block)
            is TableBlock -> block.rows.flatMap { row -> row.cells.flatMap { it.blocks } }
            else -> emptyList()
        }
    }
}

internal fun <T> List<T>.replaced(index: Int, item: T): List<T> = ArrayList(this).also { it[index] = item }
internal fun <T> List<T>.splice(from: Int, to: Int, items: List<T>): List<T> =
    ArrayList<T>(size + items.size).also { it.addAll(subList(0, from)); it.addAll(items); it.addAll(subList(to, size)) }

/** The highest offset in a block. */
val Block.length: Int get() = if (this is Paragraph) text.length else 1

/** Reading order of two places, or null when they are in areas a selection cannot span. */
internal fun compare(a: Location, aOffset: Int, b: Location, bOffset: Int): Int? {
    fun area(c: Container) = if (c is Container.Cell) Container.Body else c
    if (area(a.container) != area(b.container)) return null
    fun path(l: Location) = when (val c = l.container) {
        is Container.Cell -> intArrayOf(c.table, c.row, c.cell, l.index)
        else -> intArrayOf(l.index, -1, -1, -1)
    }
    val left = path(a)
    val right = path(b)
    for (i in left.indices) if (left[i] != right[i]) return left[i].compareTo(right[i])
    return aOffset.compareTo(bOffset)
}

/** Part of one block that a selection covers. */
data class Part(val at: Location, val start: Int, val end: Int) {
    val block: Block get() = at.block
    val whole: Boolean get() = start == 0 && end == block.length
}

/** A rectangle of table cells, in grid coordinates, both ends included. */
data class CellRange(val table: Int, val top: Int, val left: Int, val bottom: Int, val right: Int)

/** What a selection covers, in reading order. [cells] is set when it is a rectangle of cells. */
data class Selected(val parts: List<Part>, val cells: CellRange? = null)

/**
 * Inside one list of blocks: the stretch between the two ends. Across cells of one table: the
 * rectangle of cells. From the body into a table: the whole table, as half a table is not a thing
 * that can be cut or moved.
 */
fun RichDocument.selected(selection: DocSelection): Selected {
    val a = locate(selection.anchor.block) ?: return Selected(emptyList())
    val f = locate(selection.focus.block) ?: return Selected(emptyList())
    val order = compare(a, selection.anchor.offset, f, selection.focus.offset)
        ?: return Selected(listOf(Part(f, clamp(f, selection.focus.offset), clamp(f, selection.focus.offset))))
    val (first, from) = if (order <= 0) a to selection.anchor.offset else f to selection.focus.offset
    val (last, to) = if (order <= 0) f to selection.focus.offset else a to selection.anchor.offset
    if (first.container == last.container) return Selected(between(first.container, first.index, clamp(first, from), last.index, clamp(last, to)))
    val firstCell = first.container as? Container.Cell
    val lastCell = last.container as? Container.Cell
    if (firstCell != null && lastCell != null && firstCell.table == lastCell.table) return cellsBetween(firstCell, lastCell)
    return Selected(between(Container.Body, firstCell?.table ?: first.index, if (firstCell != null) 0 else clamp(first, from),
        lastCell?.table ?: last.index, if (lastCell != null) 1 else clamp(last, to)))
}

private fun clamp(at: Location, offset: Int) = offset.coerceIn(0, at.block.length)

private fun RichDocument.between(container: Container, first: Int, from: Int, last: Int, to: Int): List<Part> {
    val items = contents(container)
    return (first..last).map { i ->
        Part(Location(container, i, items[i]), if (i == first) from else 0, if (i == last) to else items[i].length)
    }
}

private fun RichDocument.cellsBetween(a: Container.Cell, b: Container.Cell): Selected {
    val grid = TableGrid(blocks[a.table] as TableBlock)
    val range = grid.rectangle(a.table, grid.entry(a.row, a.cell), grid.entry(b.row, b.cell))
    return Selected(grid.inside(range).flatMap { entry -> wholeCell(a.table, entry) }, range)
}

internal fun wholeCell(table: Int, entry: GridEntry): List<Part> = entry.cell.blocks.mapIndexed { p, paragraph ->
    Part(Location(Container.Cell(table, entry.sourceRow, entry.sourceCell), p, paragraph), 0, paragraph.text.length)
}

/** The same with every table opened up into the paragraphs of its cells, and only paragraphs. */
fun Selected.paragraphs(): List<Part> = parts.flatMap { part ->
    when (val block = part.block) {
        is Paragraph -> listOf(part)
        is TableBlock -> TableGrid(block).entries.flatMap { wholeCell(part.at.index, it) }
        else -> emptyList()
    }
}

/** The ends of the selection in reading order. */
fun RichDocument.ordered(selection: DocSelection): Pair<DocPosition, DocPosition> {
    if (selection.anchor.block == selection.focus.block) {
        return if (selection.anchor.offset <= selection.focus.offset) selection.anchor to selection.focus else selection.focus to selection.anchor
    }
    val a = locate(selection.anchor.block)
    val f = locate(selection.focus.block)
    val order = if (a == null || f == null) 0 else compare(a, selection.anchor.offset, f, selection.focus.offset) ?: 0
    return if (order <= 0) selection.anchor to selection.focus else selection.focus to selection.anchor
}

/** Every paragraph anywhere in the document with where it is: body and cells first, in reading order. */
inline fun RichDocument.forEachParagraph(action: (Container, Int, Paragraph) -> Unit) {
    blocks.forEachIndexed { i, block ->
        when (block) {
            is Paragraph -> action(Container.Body, i, block)
            is TableBlock -> block.rows.forEachIndexed { r, row ->
                row.cells.forEachIndexed { c, cell -> cell.blocks.forEachIndexed { p, paragraph -> action(Container.Cell(i, r, c), p, paragraph) } }
            }
            else -> Unit
        }
    }
    header.forEachIndexed { i, paragraph -> action(Container.Header, i, paragraph) }
    footer.forEachIndexed { i, paragraph -> action(Container.Footer, i, paragraph) }
    for ((id, note) in footnotes) note.forEachIndexed { i, paragraph -> action(Container.Footnote(id), i, paragraph) }
}
