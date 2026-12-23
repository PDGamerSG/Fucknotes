package com.example.fucknotes.document.ui.engine

import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.VerticalAlign
import com.example.fucknotes.document.code.sameCode
import com.example.fucknotes.document.edit.GridEntry
import com.example.fucknotes.document.edit.TableGrid
import com.example.fucknotes.document.edit.isCode

/** A paragraph of a cell, [y] from the top of the table. */
internal class CellText(val layout: ParagraphLayout, val y: Float, val code: CodeEdges? = null)

internal class CellLayout(val entry: GridEntry, val x: Float, val width: Float, val top: Float, val bottom: Float, val texts: List<CellText>)

/** A whole table in points; pages show slices of it. */
internal class TableLayout(
    val table: TableBlock, val grid: TableGrid, val numbering: Numbering, val columns: FloatArray, val rows: FloatArray, val cells: List<CellLayout>,
) {
    val width: Float get() = columns.last()
    val height: Float get() = rows.last()
    /** The rows repeated on top of every page, as a height; none when they would fill the page. */
    val header: Float = rows[table.rows.takeWhile { it.header }.size.let { if (it == table.rows.size) 0 else it }]
    val notes: List<Pair<Float, String>> = cells.flatMap { cell -> cell.texts.flatMap { t -> t.layout.notes.map { (line, id) -> t.y + t.layout.tops[line] to id } } }

    private val cuttable = BooleanArray(rows.size) { r -> grid.entries.none { it.row < r && it.bottom >= r } }

    /** The last row edge no lower than [available] below [from]; [from] itself when not one row fits. */
    fun breakAfter(from: Float, available: Float): Float {
        if (height <= from + available + EDGE) return height
        return rows.indices.lastOrNull { cuttable[it] && rows[it] > from + EDGE && rows[it] <= from + available + EDGE }?.let { rows[it] } ?: from
    }

    /** For a row higher than a page: the lowest place that cuts through no line of text. */
    fun breakInside(from: Float, available: Float): Float {
        val limit = from + available
        val lines = cells.flatMap { cell -> cell.texts.flatMap { t -> (0 until t.layout.lineCount).map { t.y + t.layout.tops[it] to t.y + t.layout.tops[it + 1] } } }
        val candidates = (rows.asList() + lines.map { it.second }).filter { it > from + EDGE && it <= limit + EDGE }.sortedDescending()
        return candidates.firstOrNull { y -> lines.none { it.first < y - EDGE && it.second > y + EDGE } } ?: limit
    }

    private companion object { const val EDGE = 0.01f }
}

internal fun Typesetter.layOutTable(document: RichDocument, table: TableBlock, numbering: Numbering): TableLayout {
    val grid = TableGrid(table)
    val columns = FloatArray(table.columns.size + 1)
    for (i in table.columns.indices) columns[i + 1] = columns[i] + maxOf(table.columns[i], 6f)
    val pad = table.cellPadding
    class Draft(val entry: GridEntry, val texts: List<CellText>, val height: Float)
    val drafts = grid.entries.map { entry ->
        val width = maxOf(columns[entry.right + 1] - columns[entry.column] - pad * 2, 6f)
        var y = 0f
        val texts = entry.cell.blocks.mapIndexed { i, p ->
            val layout = paragraph(document, p, width, CELL, numbering)
            val code = if (!p.isCode) null else {
                val begins = i == 0 || !sameCode(entry.cell.blocks[i - 1], p)
                val ends = i == entry.cell.blocks.size - 1 || !sameCode(p, entry.cell.blocks[i + 1])
                CodeEdges(if (begins) CodeEdges.IN_CELL else 0f, if (ends) CodeEdges.IN_CELL else 0f, begins, ends)
            }
            y += (layout.format.spaceBefore ?: 0f) + (code?.above ?: 0f) + if (code?.begins == true) CodeEdges.FROM_LINES else 0f
            CellText(layout, y, code).also { y += layout.height + (code?.below ?: 0f) + (layout.format.spaceAfter ?: 0f) + if (code?.ends == true) CodeEdges.FROM_LINES else 0f }
        }
        Draft(entry, texts, y + table.borderWidth)
    }
    val rows = FloatArray(table.rows.size + 1)
    for (r in table.rows.indices) {
        var height = maxOf(table.rows[r].height, 4f)
        for (d in drafts) if (d.entry.bottom == r) height = maxOf(height, d.height - (rows[r] - rows[d.entry.row]))
        rows[r + 1] = rows[r] + height
    }
    val cells = drafts.map { d ->
        val top = rows[d.entry.row]
        val bottom = rows[d.entry.bottom + 1]
        val spare = maxOf(0f, bottom - top - d.height)
        val shift = top + table.borderWidth / 2 + when (d.entry.cell.vertical) {
            VerticalAlign.TOP -> 0f
            VerticalAlign.MIDDLE -> spare / 2
            VerticalAlign.BOTTOM -> spare
        }
        CellLayout(d.entry, columns[d.entry.column], columns[d.entry.right + 1] - columns[d.entry.column], top, bottom, d.texts.map { CellText(it.layout, it.y + shift, it.code) })
    }
    return TableLayout(table, grid, numbering, columns, rows, cells)
}
