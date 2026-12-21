package com.example.fucknotes.document.formats.docx

import com.example.fucknotes.document.Align
import com.example.fucknotes.document.Block
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ContentsBlock
import com.example.fucknotes.document.DividerBlock
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.PageBreakBlock
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphBorder
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.TableCell
import com.example.fucknotes.document.TableRow
import com.example.fucknotes.document.VerticalAlign
import com.example.fucknotes.document.formats.TextBuilder
import com.example.fucknotes.document.formats.XmlNode
import com.example.fucknotes.document.formats.hundredths

/** Reads one table: Word's merged cells into spans, and the look of its style into the cells. */
internal class DocxTable(
    private val context: DocxContext,
    private val part: DocxPart,
    private val story: (XmlNode, CellLayer) -> List<Block>,
) {
    /** What the table's style asks for in one kind of row or column. */
    private class Look(val shading: Int?, val char: CharFormat, val paragraph: ParagraphFormat)

    private class Open(val row: Int, val cell: Int, val span: Int)

    /** The table, and after it the pictures its cells held. */
    fun read(node: XmlNode): List<Block> {
        val tblPr = node.child("w:tblPr")
        val chain = context.styles.chain(tblPr?.child("w:tblStyle")?.attr("w:val") ?: context.styles.defaultTable)
        /** The nearest statement of a table property: the table's own, then its style's. */
        fun property(name: String): XmlNode? =
            tblPr?.child(name) ?: chain.lastOrNull { it.path("w:tblPr", name) != null }?.path("w:tblPr", name)

        val rowNodes = ArrayList<XmlNode>()
        collectRows(node, rowNodes)
        val widths = columnWidths(node, tblPr, rowNodes)
        val count = widths.size
        val looks = looks(chain, tblPr?.child("w:tblLook"))
        val spilled = ArrayList<ImageBlock>()
        val rows = ArrayList<ArrayList<TableCell>>()
        val out = ArrayList<TableRow>()
        val open = arrayOfNulls<Open>(count)

        rowNodes.forEachIndexed { r, rowNode ->
            val trPr = rowNode.child("w:trPr")
            val cells = ArrayList<TableCell>()
            rows += cells
            var column = 0
            fun blank(span: Int) {
                if (span <= 0) return
                for (c in column until column + span) open[c] = null
                cells += TableCell(columnSpan = span)
                column += span
            }
            blank((trPr?.child("w:gridBefore")?.int("w:val") ?: 0).coerceIn(0, count))
            for (cellNode in cellsOf(rowNode)) {
                if (column >= count) break
                val tcPr = cellNode.child("w:tcPr")
                val span = (tcPr?.child("w:gridSpan")?.int("w:val") ?: 1).coerceIn(1, count - column)
                val merge = tcPr?.child("w:vMerge")
                val continues = merge != null && merge.attr("w:val") != "restart"
                val above = open[column]
                val look = looks.at(r, column, span, rowNodes.size, count)
                if (continues && above != null && above.span == span) {
                    val master = rows[above.row][above.cell]
                    // Such a cell should be empty; if a program left text in it, the text is kept.
                    val left = flatten(story(cellNode, look.layer()), spilled).filter { it.text.isNotEmpty() }
                    rows[above.row][above.cell] = master.copy(rowSpan = r - above.row + 1, blocks = master.blocks + left)
                    column += span
                    continue
                }
                val shade = tcPr?.child("w:shd")?.let(context.formats::shading)
                for (c in column until column + span) open[c] = null
                if (merge != null && !continues) open[column] = Open(r, cells.size, span)
                cells += TableCell(
                    blocks = flatten(story(cellNode, look.layer()), spilled).ifEmpty { listOf(Paragraph()) },
                    columnSpan = span,
                    shading = if (shade == 0) null else shade ?: look.shading,
                    vertical = when (tcPr?.child("w:vAlign")?.attr("w:val")) {
                        "center", "both" -> VerticalAlign.MIDDLE
                        "bottom" -> VerticalAlign.BOTTOM
                        else -> VerticalAlign.TOP
                    },
                )
                column += span
            }
            blank(count - column)
            val height = trPr?.child("w:trHeight")
            out += TableRow(emptyList(), twips(height?.attr("w:val"))?.coerceIn(0f, 2000f) ?: 0f, trPr?.child("w:tblHeader")?.on() == true)
        }
        if (out.isEmpty()) return emptyList()
        val line = border(tblPr, chain, rowNodes)
        val table = TableBlock(
            columns = widths,
            rows = out.mapIndexed { i, row -> row.copy(cells = rows[i]) },
            borderColor = line?.first ?: 0xFF000000.toInt(),
            borderWidth = line?.second ?: 0f,
            align = DocxFormats.align(property("w:jc")?.attr("w:val")).let { if (it == null || it == Align.JUSTIFY) Align.START else it },
            cellPadding = property("w:tblCellMar")?.let { twips((it.child("w:left") ?: it.child("w:start"))?.attr("w:w")) } ?: 0f,
        )
        if (spilled.isNotEmpty()) context.notes.warn("Pictures inside table cells were moved below the table.")
        return listOf(table) + spilled
    }

    private fun collectRows(node: XmlNode, into: MutableList<XmlNode>) {
        for (child in node.children) when (child.name) {
            "w:tr" -> if (child.path("w:trPr", "w:del") == null) into += child
            "w:sdt" -> child.child("w:sdtContent")?.let { collectRows(it, into) }
            "w:customXml", "w:ins", "w:moveTo" -> collectRows(child, into)
        }
    }

    private fun cellsOf(row: XmlNode): List<XmlNode> = row.children.flatMap { child ->
        when (child.name) {
            "w:tc" -> listOf(child)
            "w:sdt" -> child.child("w:sdtContent")?.let(::cellsOf).orEmpty()
            "w:customXml" -> cellsOf(child)
            else -> emptyList()
        }
    }

    private fun columnWidths(node: XmlNode, tblPr: XmlNode?, rows: List<XmlNode>): List<Float> {
        fun span(cell: XmlNode) = (cell.path("w:tcPr", "w:gridSpan")?.int("w:val") ?: 1).coerceIn(1, MAX_COLUMNS)
        val grid = node.child("w:tblGrid")?.children?.filter { it.name == "w:gridCol" }?.map { twips(it.attr("w:w")) ?: 0f }.orEmpty()
        val needed = rows.maxOfOrNull { row -> (row.path("w:trPr", "w:gridBefore")?.int("w:val") ?: 0).coerceIn(0, MAX_COLUMNS) + cellsOf(row).sumOf(::span) } ?: 1
        val count = maxOf(grid.size, needed).coerceIn(1, MAX_COLUMNS)
        val widths = FloatArray(count) { grid.getOrElse(it) { 0f }.coerceAtLeast(0f) }
        // Some programs leave the grid blank and write widths on the cells only.
        if (widths.any { it <= 0f }) {
            for (row in rows) {
                var column = (row.path("w:trPr", "w:gridBefore")?.int("w:val") ?: 0).coerceAtLeast(0)
                for (cell in cellsOf(row)) {
                    val wide = span(cell)
                    val tcW = cell.path("w:tcPr", "w:tcW")
                    if (wide == 1 && column < count && widths[column] <= 0f && tcW?.attr("w:type").let { it == null || it == "dxa" }) widths[column] = twips(tcW?.attr("w:w")) ?: 0f
                    column += wide
                }
            }
        }
        val known = widths.filter { it > 0f }
        val room = context.contentWidth
        if (known.size < count) {
            val rest = ((room - known.sum()) / (count - known.size)).coerceAtLeast(MIN_COLUMN)
            for (i in widths.indices) if (widths[i] <= 0f) widths[i] = rest
        }
        // A width in fiftieths of a percent of the page, whatever the grid says.
        val tblW = tblPr?.child("w:tblW")
        val share = when {
            tblW?.attr("w:type") != "pct" -> null
            tblW.attr("w:w").orEmpty().endsWith("%") -> tblW.attr("w:w")!!.dropLast(1).toFloatOrNull()?.div(100f)
            else -> tblW.attr("w:w")?.toFloatOrNull()?.div(5000f)
        }
        val scale = if (share != null && share in 0.05f..2f) room * share / widths.sum() else 1f
        return widths.map { hundredths(maxOf(MIN_COLUMN, it * scale)) }
    }

    /** Colour and width of the lines, or null for a table without any. */
    private fun border(tblPr: XmlNode?, chain: List<XmlNode>, rows: List<XmlNode>): Pair<Int, Float>? {
        fun line(borders: XmlNode?): XmlNode? = SIDES.firstNotNullOfOrNull { side -> borders?.child(side)?.takeIf(context.formats::drawn) }
        val own = tblPr?.child("w:tblBorders")
        val stated = line(own)
            ?: if (own != null && own.children.isNotEmpty()) null else chain.asReversed().firstNotNullOfOrNull { line(it.path("w:tblPr", "w:tblBorders")) }
        // Some programs draw the lines cell by cell.
        val found = stated ?: rows.asSequence().flatMap { cellsOf(it).asSequence() }.firstNotNullOfOrNull { line(it.path("w:tcPr", "w:tcBorders")) }
        return found?.let { context.formats.lineColor(it) to context.formats.lineWidth(it) }
    }

    // Table styles

    private inner class Looks(private val byKind: Map<String, Look>, private val whole: Look, private val flags: Set<String>) {
        fun at(row: Int, column: Int, span: Int, rows: Int, columns: Int): Look {
            if (byKind.isEmpty()) return whole
            val body = row - if ("firstRow" in flags) 1 else 0
            val across = column - if ("firstColumn" in flags) 1 else 0
            val kinds = buildList {
                if ("noVBand" !in flags) add(if (across % 2 == 0) "band1Vert" else "band2Vert")
                if ("noHBand" !in flags) add(if (body % 2 == 0) "band1Horz" else "band2Horz")
                if ("lastColumn" in flags && column + span == columns) add("lastCol")
                if ("firstColumn" in flags && column == 0) add("firstCol")
                if ("lastRow" in flags && row == rows - 1) add("lastRow")
                if ("firstRow" in flags && row == 0) add("firstRow")
            }
            return kinds.mapNotNull(byKind::get).fold(whole) { a, b -> Look(b.shading ?: a.shading, a.char.with(b.char), a.paragraph.with(b.paragraph)) }
        }
    }

    private fun Look.layer() = CellLayer(char, paragraph)

    private fun looks(chain: List<XmlNode>, tblLook: XmlNode?): Looks {
        fun look(node: XmlNode?) = Look(
            node?.path("w:tcPr", "w:shd")?.let(context.formats::shading)?.takeIf { it != 0 },
            context.formats.char(node?.child("w:rPr")), context.formats.paragraph(node?.child("w:pPr")) { context.styles.normal.char.size!! },
        )
        fun over(a: Look, b: Look) = Look(b.shading ?: a.shading, a.char.with(b.char), a.paragraph.with(b.paragraph))
        val none = Look(null, CharFormat.Plain, ParagraphFormat())
        val whole = chain.fold(none) { all, node -> over(all, look(node)) }
        val parts = HashMap<String, Look>()
        for (node in chain) node.each("w:tblStylePr") { part ->
            val kind = part.attr("w:type") ?: return@each
            parts[kind] = over(parts[kind] ?: none, look(part))
        }
        // Newer files spell the options out, older ones pack them into a number.
        val bits = tblLook?.attr("w:val")?.toIntOrNull(16) ?: 0x04A0
        val flags = buildSet {
            for ((name, bit) in FLAGS) if (tblLook?.attr("w:$name")?.let { it == "1" || it == "true" || it == "on" } ?: (bits and bit != 0)) add(name)
        }
        return Looks(parts, whole, flags)
    }

    private companion object {
        const val MAX_COLUMNS = 63
        const val MIN_COLUMN = 4f
        val SIDES = listOf("w:insideH", "w:insideV", "w:top", "w:left", "w:start", "w:bottom", "w:right", "w:end")
        val FLAGS = mapOf("firstRow" to 0x20, "lastRow" to 0x40, "firstColumn" to 0x80, "lastColumn" to 0x100, "noHBand" to 0x200, "noVBand" to 0x400)
    }
}

/** Blocks for a place that holds paragraphs only. Tables become lines of text; pictures go to [pictures]. */
internal fun flatten(blocks: List<Block>, pictures: MutableList<ImageBlock>): List<Paragraph> = blocks.flatMap { block ->
    when (block) {
        is Paragraph -> listOf(block)
        is TableBlock -> block.rows.map { row ->
            val line = TextBuilder()
            row.cells.forEachIndexed { i, cell ->
                if (i > 0) line.append("\t", CharFormat.Plain)
                cell.blocks.forEachIndexed { j, paragraph -> if (j > 0) line.append(" ", CharFormat.Plain); line.append(paragraph) }
            }
            line.build()
        }
        is ImageBlock -> { pictures += block; emptyList() }
        is DividerBlock -> listOf(Paragraph(format = ParagraphFormat(border = ParagraphBorder(block.color, block.thickness, bottom = true))))
        is PageBreakBlock, is ContentsBlock -> emptyList()
    }
}
