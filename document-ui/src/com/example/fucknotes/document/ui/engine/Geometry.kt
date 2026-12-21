package com.example.fucknotes.document.ui.engine

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.example.fucknotes.document.Block
import com.example.fucknotes.document.BuiltInStyles
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.edit.CellRange
import com.example.fucknotes.document.edit.Container
import com.example.fucknotes.document.edit.DocPosition
import com.example.fucknotes.document.edit.Part
import com.example.fucknotes.document.edit.Selected
import com.example.fucknotes.document.edit.formatAt
import com.example.fucknotes.document.edit.length
import com.example.fucknotes.document.edit.locate
import com.example.fucknotes.document.edit.typingFormat
import com.example.fucknotes.document.ui.SelectionInfo

/** A caret on a page, in points. */
internal class CaretBox(val page: Int, val x: Float, val top: Float, val bottom: Float) {
    val rect: Rect get() = Rect(x, top, x, bottom)
}

/** What is under a point of a page. */
internal sealed interface Target {
    /** [over] is false beside or below the letters; [cell] is the cell it is in. */
    data class Text(val position: DocPosition, val over: Boolean, val look: CharFormat, val area: SelectionInfo.Area) : Target
    data class Check(val block: String) : Target
    data class Object(val block: Block, val box: Rect) : Target
    data class Entry(val heading: String) : Target
    data class Border(val table: String, val column: Int) : Target
}

/** Answers where things are on the pages, and what is where. All in points of a page. */
internal class Geometry(private val set: Typesetter, private val painter: PagePainter, val layout: DocumentLayout) {
    private val document get() = layout.document
    private val setup get() = document.setup

    /** The pieces a paragraph is in, page by page. [marginPage] says which page's header or footer is meant. */
    fun pieces(id: String, marginPage: Int): List<Pair<Int, PlacedText>> {
        val at = document.locate(id) ?: return emptyList()
        val found = ArrayList<Pair<Int, PlacedText>>()
        when (val container = at.container) {
            Container.Body -> eachItem(at.index) { page, item -> if (item is PlacedText) found += page to item }
            is Container.Cell -> eachItem(container.table) { page, item -> if (item is PlacedTable) for ((_, text) in item.texts()) if (text.block.id == id) found += page to text }
            Container.Header, Container.Footer -> {
                val page = marginPage.coerceIn(0, maxOf(layout.pages.size - 1, 0))
                painter.marginTexts(layout, page, container == Container.Header).filter { it.block.id == id }.forEach { found += page to it }
            }
            is Container.Footnote -> layout.pages.forEachIndexed { page, p -> for (note in p.notes) if (note.text.block.id == id) found += page to note.text }
        }
        return found
    }

    private inline fun eachItem(index: Int, action: (Int, Placed) -> Unit) {
        var page = layout.pageOf[index]
        if (page < 0) return
        val block = document.blocks[index]
        while (page < layout.pages.size) {
            var seen = false
            for (item in layout.pages[page].items) if (item.block === block) { action(page, item); seen = true }
            if (!seen) return
            page++
        }
    }

    fun caret(position: DocPosition, marginPage: Int): CaretBox? {
        for ((page, placed) in pieces(position.block, marginPage)) {
            val offset = position.offset.coerceAtMost(placed.layout.text.length)
            val line = placed.layout.lineOf(offset)
            if (line in placed.from until placed.to) return caretOn(page, placed, line, offset)
        }
        return null
    }

    private fun caretOn(page: Int, placed: PlacedText, line: Int, offset: Int): CaretBox {
        val layout = placed.layout
        val look = layout.base.with(layout.paragraph.typingFormat(offset))
        val metrics = set.shaper.metrics(look.font ?: BuiltInStyles.DEFAULT_FONT)
        val size = look.size ?: 11f
        val base = placed.origin + layout.baselines[line]
        return CaretBox(page, placed.x + layout.x(offset, line), base - metrics.ascent * size, base + metrics.descent * size)
    }

    /** The box of a picture, rule or other object, with its page. */
    fun placedObject(id: String): Pair<Int, Placed>? {
        val index = document.blocks.indexOfFirst { it.id == id }
        if (index < 0) return null
        eachItem(index) { page, item -> return page to item }
        return null
    }

    fun box(item: Placed): Rect = when (item) {
        is PlacedImage -> Rect(item.x, item.y, item.x + item.width, item.y + item.height)
        is PlacedTable -> Rect(item.x, item.y, item.x + item.layout.width, item.y + item.height)
        is PlacedContents -> Rect(item.x, item.y, item.x + item.layout.width, item.y + item.height)
        is PlacedRule -> Rect(item.x, item.y, item.x + item.width, item.y + item.height)
        is PlacedBreak -> Rect(item.x, item.y, item.x + item.width, item.y + item.height)
        is PlacedText -> Rect(item.x, item.y, item.x + item.layout.key.width, item.y + item.height)
    }

    /** Which area a point belongs to: the margins above and below the text are the header and footer. */
    fun areaAt(page: Int, y: Float): SelectionInfo.Area = when {
        layout.pages.getOrNull(page)?.let { it.notes.isNotEmpty() && y >= it.notesTop && y < layout.bodyBottom + 4f } == true -> SelectionInfo.Area.FOOTNOTE
        y < layout.bodyTop - 4f -> SelectionInfo.Area.HEADER
        y > layout.bodyBottom + 4f -> SelectionInfo.Area.FOOTER
        else -> SelectionInfo.Area.BODY
    }

    /** What is at a point, looking only in [area]. Beside everything it is the nearest text. */
    fun hit(page: Int, x: Float, y: Float, area: SelectionInfo.Area, reach: Float = 3f): Target? {
        val shown = layout.pages.getOrNull(page) ?: return null
        when (area) {
            SelectionInfo.Area.HEADER, SelectionInfo.Area.FOOTER -> return nearest(painter.marginTexts(layout, page, area == SelectionInfo.Area.HEADER), x, y, area)
            SelectionInfo.Area.FOOTNOTE -> return nearest(shown.notes.map { it.text }, x, y, area)
            SelectionInfo.Area.BODY -> Unit
        }
        if (shown.items.isEmpty()) return null
        for (item in shown.items) if (item is PlacedImage && box(item).contains(Offset(x, y))) return Target.Object(item.block, box(item))
        for (item in shown.items) if (item is PlacedTable) border(item, x, y, reach)?.let { return it }
        val item = shown.items.minBy { distance(it, x, y) }
        return when (item) {
            is PlacedText -> onText(item, x, y, area)
            is PlacedTable -> inTable(item, x, y)
            is PlacedContents -> {
                val line = (item.from until item.to).lastOrNull { item.layout.tops[it] - item.layout.tops[item.from] + item.y <= y } ?: item.from
                if (line > 0 && box(item).contains(Offset(x, y))) Target.Entry(item.layout.headings[line - 1].block) else Target.Object(item.block, box(item))
            }
            else -> Target.Object(item.block, box(item))
        }
    }

    private fun distance(item: Placed, x: Float, y: Float): Float {
        val r = box(item)
        val down = if (y < r.top) r.top - y else if (y > r.bottom) y - r.bottom else 0f
        // Text beside a picture is on the same height as the picture; the side decides.
        val across = if (item is PlacedImage) (if (x < r.left) r.left - x else if (x > r.right) x - r.right else 0f) + 0.1f else 0f
        return down * 10f + across
    }

    private fun nearest(texts: List<PlacedText>, x: Float, y: Float, area: SelectionInfo.Area): Target? =
        texts.minByOrNull { if (y < it.y) it.y - y else maxOf(0f, y - it.y - it.height) }?.let { onText(it, x, y, area) }

    private fun inTable(item: PlacedTable, x: Float, y: Float): Target? {
        val texts = item.texts()
        // Nearest cell first, then nearest paragraph in it; a point on the repeated header means the row under it.
        return texts.minByOrNull { (cell, text) ->
            val left = item.x + cell.x
            val across = if (x < left) left - x else maxOf(0f, x - left - cell.width)
            val top = item.origin + maxOf(cell.top, item.from)
            val bottom = item.origin + minOf(cell.bottom, item.to)
            val down = if (y < top) top - y else maxOf(0f, y - bottom)
            val inner = if (y < text.y) text.y - y else maxOf(0f, y - text.y - text.height)
            (across + down) * 1000f + inner
        }?.let { onText(it.second, x, y, SelectionInfo.Area.BODY) }
    }

    private fun onText(placed: PlacedText, x: Float, y: Float, area: SelectionInfo.Area): Target {
        val layout = placed.layout
        if (layout.paragraph.format.list?.kind == ListKind.CHECK) markerBox(placed)?.let { if (it.inflate(4f).contains(Offset(x, y))) return Target.Check(layout.paragraph.id) }
        val line = layout.lineAt(y - placed.origin).coerceIn(placed.from, placed.to - 1)
        val offset = layout.offsetAt(x - placed.x, line)
        val right = placed.x + layout.x(layout.visibleEnd(line), line)
        val left = placed.x + layout.x(layout.lineStart(line), line)
        val over = x in minOf(left, right) - 1f..maxOf(left, right) + 1f && y >= placed.y && y <= placed.y + placed.height
        // The character under the point, which is the one before the caret in its right half.
        val under = if (offset > 0 && layout.x(offset, line) > x - placed.x) offset - 1 else offset
        val look = if (over && under < layout.text.length) layout.paragraph.formatAt(under) else CharFormat.Plain
        return Target.Text(DocPosition(layout.paragraph.id, offset), over, look, area)
    }

    /** A column edge that is really there at this height. */
    private fun border(item: PlacedTable, x: Float, y: Float, reach: Float): Target.Border? {
        if (y < item.y || y > item.y + item.height) return null
        val inside = if (y < item.y + item.repeated) y - item.y else y - item.origin
        val cell = item.layout.cells.firstOrNull { inside >= it.top && inside < it.bottom && kotlin.math.abs(item.x + it.x + it.width - x) <= reach } ?: return null
        return Target.Border(item.block.id, cell.entry.right)
    }

    /** What the selection covers on one page. [parts] is every covered block by its id. */
    fun selectionOn(page: Int, parts: Map<String, Part>, cells: CellRange?, marginPage: Int): List<Rect> {
        val shown = layout.pages.getOrNull(page) ?: return emptyList()
        val rects = ArrayList<Rect>()
        for (item in shown.items) when (item) {
            is PlacedText -> parts[item.block.id]?.let { rects.cover(item, it) }
            is PlacedTable -> {
                val whole = parts[item.block.id]
                if (whole != null || cells != null && document.blocks.getOrNull(cells.table)?.id == item.block.id) {
                    for (cell in item.layout.cells) {
                        val inside = whole != null || cell.entry.row <= cells!!.bottom && cell.entry.bottom >= cells.top && cell.entry.column <= cells.right && cell.entry.right >= cells.left
                        if (!inside || cell.bottom <= item.from || cell.top >= item.to) continue
                        rects += Rect(item.x + cell.x, item.origin + maxOf(cell.top, item.from), item.x + cell.x + cell.width, item.origin + minOf(cell.bottom, item.to))
                    }
                } else if (parts.isNotEmpty()) for ((_, text) in item.texts()) parts[text.block.id]?.let { rects.cover(text, it) }
            }
            else -> parts[item.block.id]?.let { if (it.end > it.start) rects += box(item) }
        }
        for (note in shown.notes) parts[note.text.block.id]?.let { rects.cover(note.text, it) }
        if (page == marginPage) for (header in listOf(true, false)) for (text in painter.marginTexts(layout, page, header)) parts[text.block.id]?.let { rects.cover(text, it) }
        return rects
    }

    private fun MutableList<Rect>.cover(placed: PlacedText, part: Part) {
        val layout = placed.layout
        val end = part.end.coerceAtMost(layout.text.length)
        // The end of a paragraph shows as a bit of selection when it goes on into the next.
        val more = part.goesOn
        for (line in placed.from until placed.to) {
            val from = maxOf(part.start, layout.lineStart(line))
            val lineEnd = layout.lineEnd(line)
            if (from > end || part.start > lineEnd || from == lineEnd && line + 1 < layout.lineCount) continue
            val top = placed.origin + layout.tops[line]
            val bottom = placed.origin + layout.tops[line + 1]
            val last = line == layout.lineCount - 1
            layout.forEachPiece(line, from, minOf(end, lineEnd)) { a, b -> add(Rect(placed.x + a, top, placed.x + b, bottom)) }
            if (last && more) { val x = placed.x + layout.x(layout.text.length, line); add(Rect(x, top, x + 4f, bottom)) }
        }
    }
}

/** The selection goes past the end of this paragraph. Set where parts are collected. */
internal val Part.goesOn: Boolean get() = end > block.length

/** The covered blocks by id, each paragraph but the last reaching one past its end. */
internal fun Selected.byBlock(): Map<String, Part> {
    val map = HashMap<String, Part>(parts.size * 2)
    parts.forEachIndexed { i, part -> map[part.block.id] = if (i < parts.size - 1 && part.block is Paragraph) part.copy(end = part.block.length + 1) else part }
    return map
}
