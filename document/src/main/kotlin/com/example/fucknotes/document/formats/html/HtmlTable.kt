package com.example.fucknotes.document.formats.html

import com.example.fucknotes.document.Align
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphBorder
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.TableCell
import com.example.fucknotes.document.TableRow
import com.example.fucknotes.document.VerticalAlign
import com.example.fucknotes.document.formats.hundredths

/** Puts the cells of an HTML table onto a grid and gives its columns a width. */
internal class HtmlTable(private val css: Css, private val room: Float, private val borderOf: (Map<String, String>) -> ParagraphBorder?) {
    class Row(val node: HtmlNode, val group: HtmlNode?, val cells: List<HtmlNode>) {
        val isHeader: Boolean get() = group?.tag == "thead" || cells.isNotEmpty() && cells.all { it.tag == "th" }
    }

    private class Placed(val column: Int, val span: Int, val node: HtmlNode, val style: Map<String, String>)

    fun read(node: HtmlNode, style: Map<String, String>, rows: List<Row>, content: (HtmlNode, Map<String, String>) -> List<Paragraph>): TableBlock {
        val placed = place(rows)
        val columns = placed.flatten().maxOf { it.column + it.span }
        val open = IntArray(columns)
        val out = rows.mapIndexed { r, row ->
            val cells = ArrayList<Pair<Int, TableCell>>()
            val rowStyle = css.of(row.node)
            val groupStyle = row.group?.let(css::of).orEmpty()
            for (cell in placed[r]) {
                val rowSpan = (cell.node.attr("rowspan")?.toIntOrNull() ?: 1).let { if (it == 0) rows.size - r else it }.coerceIn(1, rows.size - r)
                for (c in cell.column until cell.column + cell.span) open[c] = r + rowSpan
                cells += cell.column to TableCell(
                    blocks = content(cell.node, cell.style).ifEmpty { listOf(Paragraph()) },
                    columnSpan = cell.span, rowSpan = rowSpan,
                    shading = sequenceOf(cell.style, rowStyle, groupStyle, style).mapNotNull { Css.color(it["background-color"] ?: it["background"]) }
                        .firstOrNull { it != 0 }?.takeIf { it != -1 } ?: Css.color(cell.node.attr("bgcolor") ?: row.node.attr("bgcolor")),
                    vertical = when (cell.style["vertical-align"] ?: cell.node.attr("valign")) {
                        "middle" -> VerticalAlign.MIDDLE
                        "bottom" -> VerticalAlign.BOTTOM
                        else -> VerticalAlign.TOP
                    },
                )
            }
            // Places no cell of the page fills.
            for (c in 0 until columns) if (open[c] <= r) { open[c] = r + 1; cells += c to TableCell() }
            TableRow(cells.sortedBy { it.first }.map { it.second }, Css.length(rowStyle["height"])?.coerceIn(0f, 2000f) ?: 0f, row.isHeader && (r == 0 || rows[r - 1].isHeader))
        }
        val cellStyles = placed.flatten().map { it.style }
        val line = borderOf(style) ?: cellStyles.firstNotNullOfOrNull(borderOf)
        // A table that says nothing about lines gets thin ones, or its cells would run into each other.
        val without = line == null && (node.attr("border") == "0" || (cellStyles + style).any { it["border"]?.let { b -> b.startsWith("none") || b.startsWith("0") } == true })
        val padding = cellStyles.firstNotNullOfOrNull { Css.length(it["padding-left"]) ?: it["padding"]?.split(' ')?.let { p -> Css.length(p.getOrNull(1) ?: p[0]) } }
        val centred = style["margin-left"] == "auto" && style["margin-right"] == "auto"
        return TableBlock(
            columns = widths(node, style, placed, columns), rows = out,
            borderColor = line?.color ?: 0xFF000000.toInt(), borderWidth = if (without) 0f else line?.width ?: 0.5f,
            align = if (centred || node.attr("align") == "center") Align.CENTER else if (style["margin-left"] == "auto" || node.attr("align") == "right") Align.END else Align.START,
            cellPadding = padding?.coerceIn(0f, 72f) ?: 5.4f,
        )
    }

    private fun place(rows: List<Row>): List<List<Placed>> {
        val until = IntArray(MAX_COLUMNS)
        return rows.mapIndexed { r, row ->
            var column = 0
            row.cells.mapNotNull { cell ->
                while (column < MAX_COLUMNS && until[column] > r) column++
                if (column >= MAX_COLUMNS) return@mapNotNull null
                var span = 1
                val wanted = (cell.attr("colspan")?.toIntOrNull() ?: 1).coerceIn(1, MAX_COLUMNS - column)
                while (span < wanted && until[column + span] <= r) span++
                val down = (cell.attr("rowspan")?.toIntOrNull() ?: 1).let { if (it == 0) rows.size else it.coerceIn(1, rows.size) }
                for (c in column until column + span) until[c] = r + down
                Placed(column, span, cell, css.of(cell)).also { column += span }
            }
        }
    }

    private fun widths(node: HtmlNode, style: Map<String, String>, placed: List<List<Placed>>, count: Int): List<Float> {
        val widths = FloatArray(count)
        fun measure(css: Map<String, String>, attribute: String?): Float? =
            Css.length(css["width"], room) ?: attribute?.let { if (it.endsWith("%")) Css.length(it, room) else it.toFloatOrNull()?.times(0.75f) }
        var column = 0
        for (col in node.descendants().filter { it.tag == "col" }) {
            val width = measure(css.of(col), col.attr("width"))
            repeat((col.attr("span")?.toIntOrNull() ?: 1).coerceIn(1, MAX_COLUMNS)) { if (column < count) widths[column++] = width ?: 0f }
        }
        for (row in placed) for (cell in row) if (cell.span == 1 && widths[cell.column] <= 0f) widths[cell.column] = measure(cell.style, cell.node.attr("width")) ?: 0f
        val whole = measure(style, node.attr("width"))?.coerceAtMost(room)
        val unknown = widths.indices.filter { widths[it] <= 0f }
        if (unknown.isNotEmpty()) {
            // Columns without a width share the room by how much they have to say.
            val words = FloatArray(count) { MIN_WORDS }
            for (row in placed) for (cell in row) if (cell.span == 1) words[cell.column] = maxOf(words[cell.column], cell.node.plainText().trim().length.toFloat().coerceAtMost(MAX_WORDS))
            val left = ((whole ?: room) - widths.sum()).coerceAtLeast(unknown.size * MIN_COLUMN)
            val all = unknown.sumOf { words[it].toDouble() }.toFloat()
            for (i in unknown) widths[i] = left * words[i] / all
        }
        val sum = widths.sum()
        val scale = if (sum > room * 1.001f) room / sum else 1f
        return widths.map { hundredths(maxOf(it * scale, 4f)) }
    }

    companion object {
        private const val MAX_COLUMNS = 63
        private const val MIN_COLUMN = 24f
        private const val MIN_WORDS = 6f
        private const val MAX_WORDS = 40f

        fun rows(table: HtmlNode): List<Row> {
            val out = ArrayList<Row>()
            fun row(node: HtmlNode, group: HtmlNode?) { out += Row(node, group, node.children.filter { it.tag == "td" || it.tag == "th" }) }
            for (child in table.children) when (child.tag) {
                "tr" -> row(child, null)
                "thead", "tbody", "tfoot" -> for (inner in child.children) if (inner.tag == "tr") row(inner, child)
            }
            return out.filter { it.cells.isNotEmpty() }
        }
    }
}
