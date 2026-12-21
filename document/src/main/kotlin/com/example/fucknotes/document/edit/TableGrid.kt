package com.example.fucknotes.document.edit

import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.TableCell
import com.example.fucknotes.document.TableRow

/** A cell with the grid position it starts at, and where it is stored. */
data class GridEntry(
    val cell: TableCell, val row: Int, val column: Int, val rowSpan: Int, val columnSpan: Int,
    val sourceRow: Int = row, val sourceCell: Int = 0,
) {
    val bottom: Int get() = row + rowSpan - 1
    val right: Int get() = column + columnSpan - 1
}

/**
 * A table with every cell at its grid position. Rows store only the cells that start in them, so
 * anything about columns, spans or rectangles is worked out here and written back with [toTable].
 */
class TableGrid(val table: TableBlock, val entries: List<GridEntry> = place(table)) {
    val rowCount: Int get() = table.rows.size
    val columnCount: Int get() = table.columns.size

    fun entry(sourceRow: Int, sourceCell: Int): GridEntry = entries.first { it.sourceRow == sourceRow && it.sourceCell == sourceCell }
    fun at(row: Int, column: Int): GridEntry? = entries.firstOrNull { row in it.row..it.bottom && column in it.column..it.right }

    /** Grown until no cell sticks out of it. */
    fun rectangle(tableIndex: Int, a: GridEntry, b: GridEntry): CellRange {
        var range = CellRange(tableIndex, minOf(a.row, b.row), minOf(a.column, b.column), maxOf(a.bottom, b.bottom), maxOf(a.right, b.right))
        while (true) {
            val touched = inside(range)
            val grown = CellRange(tableIndex, minOf(range.top, touched.minOf { it.row }), minOf(range.left, touched.minOf { it.column }),
                maxOf(range.bottom, touched.maxOf { it.bottom }), maxOf(range.right, touched.maxOf { it.right }))
            if (grown == range) return range
            range = grown
        }
    }

    fun inside(range: CellRange): List<GridEntry> = entries.filter {
        it.row <= range.bottom && it.bottom >= range.top && it.column <= range.right && it.right >= range.left
    }

    companion object {
        private fun place(table: TableBlock): List<GridEntry> {
            val columns = table.columns.size
            val taken = Array(table.rows.size) { BooleanArray(columns) }
            val entries = ArrayList<GridEntry>()
            table.rows.forEachIndexed { r, row ->
                var column = 0
                row.cells.forEachIndexed { c, cell ->
                    while (column < columns && taken[r][column]) column++
                    // A cell too many for the grid still gets an entry, so its words are never lost sight of.
                    val start = column.coerceAtMost(maxOf(columns - 1, 0))
                    val width = cell.columnSpan.coerceIn(1, maxOf(columns - start, 1))
                    val height = cell.rowSpan.coerceIn(1, table.rows.size - r)
                    for (y in r until r + height) for (x in start until minOf(start + width, columns)) taken[y][x] = true
                    entries += GridEntry(cell, r, start, height, width, r, c)
                    column = start + width
                }
            }
            return entries
        }

        /** The rows for [entries], filling any hole with an empty cell. */
        fun toTable(table: TableBlock, columns: List<Float>, rows: List<TableRow>, entries: List<GridEntry>): TableBlock {
            val taken = Array(rows.size) { BooleanArray(columns.size) }
            for (e in entries) for (y in e.row..e.bottom) for (x in e.column..e.right) taken[y][x] = true
            val filled = entries + rows.indices.flatMap { r ->
                columns.indices.filter { !taken[r][it] }.map { GridEntry(TableCell(), r, it, 1, 1) }
            }
            return table.copy(columns = columns, rows = rows.mapIndexed { r, row ->
                val cells = filled.filter { it.row == r }.sortedBy { it.column }
                    .map { if (it.cell.rowSpan == it.rowSpan && it.cell.columnSpan == it.columnSpan) it.cell else it.cell.copy(rowSpan = it.rowSpan, columnSpan = it.columnSpan) }
                if (cells.size == row.cells.size && cells.indices.all { cells[it] === row.cells[it] }) row else row.copy(cells = cells)
            })
        }
    }
}
