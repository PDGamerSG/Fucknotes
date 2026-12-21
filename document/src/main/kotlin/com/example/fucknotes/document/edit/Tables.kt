package com.example.fucknotes.document.edit

import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.TableCell
import com.example.fucknotes.document.TableRow
import com.example.fucknotes.document.VerticalAlign

private const val MIN_COLUMN = 18f

private class Here(val index: Int, val table: TableBlock, val grid: TableGrid, val range: CellRange)

/** The table of the caret with the selected cells, or the one cell the caret is in. */
private fun EditState.here(): Here? {
    val selected = document.selected(selection)
    val cell = document.locate(caret.block)?.container as? Container.Cell
    val whole = selected.parts.singleOrNull()?.takeIf { it.block is TableBlock }
    if (cell == null) {
        val table = whole?.block as? TableBlock ?: return null
        return Here(whole.at.index, table, TableGrid(table), CellRange(whole.at.index, 0, 0, table.rows.size - 1, table.columns.size - 1))
    }
    val table = document.blocks[cell.table] as TableBlock
    val grid = TableGrid(table)
    val entry = grid.entry(cell.row, cell.cell)
    return Here(cell.table, table, grid, selected.cells ?: grid.rectangle(cell.table, entry, entry))
}

private fun EditState.withTable(here: Here, table: TableBlock): EditState = copy(document = document.copy(blocks = document.blocks.replaced(here.index, table)))
private fun EditState.caretIn(cell: TableCell) = EditState(document, DocSelection(cell.start()))

/** An empty cell that looks like [model]. */
private fun like(model: TableCell?): TableCell = TableCell(shading = model?.shading, vertical = model?.vertical ?: VerticalAlign.TOP,
    blocks = listOf(Paragraph(format = model?.blocks?.first()?.format?.copy(list = null) ?: ParagraphFormat())))

fun EditState.insertTable(rows: Int, columns: Int): EditState {
    val width = document.setup.contentWidth / columns.coerceAtLeast(1)
    val table = TableBlock(columns = List(columns.coerceAtLeast(1)) { width }, rows = List(rows.coerceAtLeast(1)) { TableRow(List(columns.coerceAtLeast(1)) { TableCell() }) })
    return insertBlock(table).let { EditState(it.document, DocSelection(table.rows.first().cells.first().start())) }
}

fun EditState.insertRow(below: Boolean): EditState {
    val here = here() ?: return this
    val at = if (below) here.range.bottom + 1 else here.range.top
    val model = if (below) here.range.bottom else here.range.top
    val moved = here.grid.entries.map {
        when {
            it.row >= at -> it.copy(row = it.row + 1)
            it.bottom >= at -> it.copy(rowSpan = it.rowSpan + 1)
            else -> it
        }
    }
    val fresh = ArrayList<GridEntry>()
    var column = 0
    while (column < here.grid.columnCount) {
        val covering = moved.firstOrNull { at in it.row..it.bottom && column in it.column..it.right }
        if (covering != null) { column = covering.right + 1; continue }
        val above = here.grid.at(model, column)
        val span = if (above != null && above.column == column) above.columnSpan else 1
        fresh += GridEntry(like(above?.cell), at, column, 1, span)
        column += span
    }
    val rows = here.table.rows.toMutableList().apply { add(at, TableRow(emptyList(), here.table.rows[model].height, header = false)) }
    val state = withTable(here, TableGrid.toTable(here.table, here.table.columns, rows, moved + fresh))
    return fresh.firstOrNull()?.let { state.caretIn(it.cell) } ?: state
}

fun EditState.insertColumn(after: Boolean): EditState {
    val here = here() ?: return this
    val at = if (after) here.range.right + 1 else here.range.left
    val model = if (after) here.range.right else here.range.left
    val total = here.table.columns.sum()
    val added = here.table.columns.toMutableList().apply { add(at, here.table.columns[model]) }
    // The table keeps its width when it already fills the page.
    val room = maxOf(document.setup.contentWidth, total)
    val scale = if (added.sum() > room) room / added.sum() else 1f
    val moved = here.grid.entries.map {
        when {
            it.column >= at -> it.copy(column = it.column + 1)
            it.right >= at -> it.copy(columnSpan = it.columnSpan + 1)
            else -> it
        }
    }
    val fresh = ArrayList<GridEntry>()
    for (row in here.table.rows.indices) {
        if (moved.any { row in it.row..it.bottom && at in it.column..it.right }) continue
        fresh += GridEntry(like(here.grid.at(row, model)?.cell), row, at, 1, 1)
    }
    val state = withTable(here, TableGrid.toTable(here.table, added.map { it * scale }, here.table.rows, moved + fresh))
    return (fresh.firstOrNull { it.row >= here.range.top } ?: fresh.firstOrNull())?.let { state.caretIn(it.cell) } ?: state
}

fun EditState.deleteRows(): EditState {
    val here = here() ?: return this
    val top = here.range.top
    val bottom = here.range.bottom
    if (bottom - top + 1 >= here.table.rows.size) return deleteTable()
    val kept = here.grid.entries.mapNotNull { e ->
        val gone = maxOf(0, minOf(e.bottom, bottom) - maxOf(e.row, top) + 1)
        if (gone == e.rowSpan) null else e.copy(row = if (e.row > bottom) e.row - (bottom - top + 1) else minOf(e.row, top), rowSpan = e.rowSpan - gone)
    }
    val rows = here.table.rows.filterIndexed { r, _ -> r !in top..bottom }
    val table = TableGrid.toTable(here.table, here.table.columns, rows, kept)
    return withTable(here, table).caretIn(TableGrid(table).at(minOf(top, rows.size - 1), here.range.left)!!.cell)
}

fun EditState.deleteColumns(): EditState {
    val here = here() ?: return this
    val left = here.range.left
    val right = here.range.right
    if (right - left + 1 >= here.table.columns.size) return deleteTable()
    val kept = here.grid.entries.mapNotNull { e ->
        val gone = maxOf(0, minOf(e.right, right) - maxOf(e.column, left) + 1)
        if (gone == e.columnSpan) null else e.copy(column = if (e.column > right) e.column - (right - left + 1) else minOf(e.column, left), columnSpan = e.columnSpan - gone)
    }
    val columns = here.table.columns.filterIndexed { c, _ -> c !in left..right }
    val table = TableGrid.toTable(here.table, columns, here.table.rows, kept)
    return withTable(here, table).caretIn(TableGrid(table).at(here.range.top, minOf(left, columns.size - 1))!!.cell)
}

fun EditState.deleteTable(): EditState {
    val here = here() ?: return this
    val table = here.table
    return copy(selection = DocSelection(DocPosition(table.id, 0), DocPosition(table.id, 1))).deleteSelection()
}

/** The words of all of them end up in the first, empty cells leaving nothing. */
fun EditState.mergeCells(): EditState {
    val here = here() ?: return this
    val inside = here.grid.inside(here.range)
    if (inside.size < 2) return this
    val first = inside.first()
    val words = inside.flatMap { it.cell.blocks }.filter { it.text.isNotEmpty() }.ifEmpty { listOf(first.cell.blocks.first()) }
    val merged = GridEntry(first.cell.copy(blocks = words), here.range.top, here.range.left,
        here.range.bottom - here.range.top + 1, here.range.right - here.range.left + 1)
    val table = TableGrid.toTable(here.table, here.table.columns, here.table.rows, here.grid.entries.filter { it !in inside } + merged)
    return withTable(here, table).caretIn(merged.cell)
}

/** A merged cell comes apart again; a plain one becomes two side by side. */
fun EditState.splitCell(): EditState {
    val here = here() ?: return this
    val entry = here.grid.at(here.range.top, here.range.left) ?: return this
    if (entry.rowSpan > 1 || entry.columnSpan > 1) {
        val rest = here.grid.entries.filter { it !== entry }
        val single = entry.copy(rowSpan = 1, columnSpan = 1)
        val fresh = (entry.row..entry.bottom).flatMap { r -> (entry.column..entry.right).map { c -> r to c } }.drop(1)
            .map { (r, c) -> GridEntry(like(entry.cell), r, c, 1, 1) }
        return withTable(here, TableGrid.toTable(here.table, here.table.columns, here.table.rows, rest + single + fresh)).caretIn(entry.cell)
    }
    val half = here.table.columns[entry.column] / 2
    val columns = here.table.columns.replaced(entry.column, half).toMutableList().apply { add(entry.column, half) }
    val moved = here.grid.entries.map {
        when {
            it === entry -> it
            it.column > entry.column -> it.copy(column = it.column + 1)
            it.right >= entry.column -> it.copy(columnSpan = it.columnSpan + 1)
            else -> it
        }
    } + GridEntry(like(entry.cell), entry.row, entry.column + 1, 1, 1)
    return withTable(here, TableGrid.toTable(here.table, columns, here.table.rows, moved)).caretIn(entry.cell)
}

/** The first rows down to the caret repeat on every page, or stop repeating. */
fun EditState.toggleHeaderRow(): EditState {
    val here = here() ?: return this
    val on = !here.table.rows[here.range.top].header
    val last = if (on) here.range.bottom else here.range.top - 1
    return withTable(here, here.table.copy(rows = here.table.rows.mapIndexed { r, row -> if (row.header == (r <= last)) row else row.copy(header = r <= last) }))
}

fun EditState.evenColumns(): EditState {
    val here = here() ?: return this
    val range = if (here.range.left == here.range.right) here.table.columns.indices else here.range.left..here.range.right
    val width = range.sumOf { here.table.columns[it].toDouble() }.toFloat() / range.count()
    return withTable(here, here.table.copy(columns = here.table.columns.mapIndexed { i, w -> if (i in range) width else w }))
}

fun EditState.fitTableToPage(): EditState {
    val here = here() ?: return this
    val scale = document.setup.contentWidth / here.table.columns.sum()
    return withTable(here, here.table.copy(columns = here.table.columns.map { it * scale }))
}

fun EditState.setTableBorders(on: Boolean): EditState {
    val here = here() ?: return this
    return withTable(here, here.table.copy(borderWidth = if (on) 0.5f else 0f))
}

fun EditState.shadeCells(color: Int?): EditState {
    val here = here() ?: return this
    val inside = here.grid.inside(here.range).toSet()
    val entries = here.grid.entries.map { if (it in inside) it.copy(cell = it.cell.copy(shading = color)) else it }
    return withTable(here, TableGrid.toTable(here.table, here.table.columns, here.table.rows, entries))
}

/** Moves the border after [column] by [by] points: the neighbour gives, or at the right edge the table grows. */
fun EditState.resizeColumn(tableId: String, column: Int, by: Float): EditState {
    val index = document.blocks.indexOfFirst { it.id == tableId }
    val table = document.blocks.getOrNull(index) as? TableBlock ?: return this
    val columns = table.columns.toMutableList()
    if (column !in columns.indices) return this
    val next = column + 1
    val least = MIN_COLUMN - columns[column]
    val most = if (next < columns.size) columns[next] - MIN_COLUMN else document.setup.width - table.columns.sum()
    val shift = by.coerceIn(minOf(least, 0f), maxOf(most, 0f))
    columns[column] += shift
    if (next < columns.size) columns[next] -= shift
    return copy(document = document.copy(blocks = document.blocks.replaced(index, table.copy(columns = columns))))
}

/** Deletes the words of the cells and leaves the cells. */
internal fun EditState.emptyCells(range: CellRange): EditState {
    val table = document.blocks[range.table] as TableBlock
    val grid = TableGrid(table)
    val inside = grid.inside(range).toSet()
    val entries = grid.entries.map { e ->
        if (e !in inside) e else e.copy(cell = e.cell.copy(blocks = listOf(e.cell.blocks.first().let { it.copy(text = "", spans = emptyList()) })))
    }
    val emptied = TableGrid.toTable(table, table.columns, table.rows, entries)
    return EditState(document.copy(blocks = document.blocks.replaced(range.table, emptied)), DocSelection(inside.first().cell.start()))
        .pruned(inside.flatMap { it.cell.blocks })
}
