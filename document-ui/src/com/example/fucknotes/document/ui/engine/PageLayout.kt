package com.example.fucknotes.document.ui.engine

import com.example.fucknotes.document.Block
import com.example.fucknotes.document.ContentsBlock
import com.example.fucknotes.document.DividerBlock
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.PageBreakBlock
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.edit.Container
import com.example.fucknotes.document.edit.locate

/** Something standing on a page, in points from the page's top left corner. */
internal sealed interface Placed {
    val block: Block
    val x: Float
    val y: Float
    val height: Float
}

/**
 * The part of a box around code that one paragraph draws: the room above and below its lines, and
 * whether the box begins or ends there with its round corners.
 */
internal class CodeEdges(val above: Float, val below: Float, val begins: Boolean, val ends: Boolean) {
    companion object {
        /** Room at the sides, within the indents of the text. */
        const val SIDE = 14f
        /** The first line has the name of the language above it. */
        const val ABOVE = 18f
        const val BELOW = 12f
        /** On top of a page the box goes on to. */
        const val AGAIN = 8f
        const val IN_CELL = 6f
        /** Between the box and the lines of a table it is in or under. */
        const val FROM_LINES = 4f
        /** Between the box and the text after it. */
        const val GAP = 10f
    }
}

/** Lines `[from, to)` of a paragraph; [y] is the top of line [from]. */
internal class PlacedText(
    val layout: ParagraphLayout, val from: Int, val to: Int, override val x: Float, override val y: Float,
    /** Shading and borders run on into the paragraph above or below when it has the same. */
    val joinsAbove: Boolean = false, val joinsBelow: Boolean = false, val gapBelow: Float = 0f,
    /** Set for a line of code: the box around the block it is in. */
    val code: CodeEdges? = null,
) : Placed {
    override val block: Paragraph get() = layout.paragraph
    override val height: Float get() = layout.tops[to] - layout.tops[from]
    /** Where the paragraph's own top would be. */
    val origin: Float get() = y - layout.tops[from]
}

/** The part `[from, to)` of a table's height, below its repeated header when it goes on from a page before. */
internal class PlacedTable(val layout: TableLayout, val from: Float, val to: Float, override val x: Float, override val y: Float) : Placed {
    override val block: TableBlock get() = layout.table
    val repeated: Float get() = if (from > 0f && from >= layout.header) layout.header else 0f
    override val height: Float get() = repeated + to - from
    /** Adds to a height in the table to give a height on the page. */
    val origin: Float get() = y + repeated - from

    /** The text of the cells shown here, as if it stood on the page by itself. */
    fun texts(): List<Pair<CellLayout, PlacedText>> {
        val found = ArrayList<Pair<CellLayout, PlacedText>>()
        for (cell in layout.cells) {
            if (cell.bottom <= from || cell.top >= to) continue
            for (t in cell.texts) placed(t, from, to, origin, cell)?.let { found += cell to it }
        }
        return found
    }

    /** The repeated header; it is a picture of those rows, not a place to write. */
    fun headerTexts(): List<PlacedText> = if (repeated == 0f) emptyList() else
        layout.cells.filter { it.top < repeated }.flatMap { cell -> cell.texts.mapNotNull { placed(it, 0f, repeated, y, cell) } }

    private fun placed(t: CellText, top: Float, bottom: Float, origin: Float, cell: CellLayout): PlacedText? {
        val tops = t.layout.tops
        var first = 0
        while (first < t.layout.lineCount && t.y + (tops[first] + tops[first + 1]) / 2 < top) first++
        var last = first
        while (last < t.layout.lineCount && t.y + (tops[last] + tops[last + 1]) / 2 < bottom) last++
        if (first == last) return null
        val edges = t.code?.let { CodeEdges(if (first == 0) it.above else 0f, if (last == t.layout.lineCount) it.below else 0f, first == 0 && it.begins, last == t.layout.lineCount && it.ends) }
        return PlacedText(t.layout, first, last, x + cell.x + layout.table.cellPadding, origin + t.y + tops[first], joinsBelow = edges?.ends == false, code = edges)
    }
}

/** A picture; [x], [y] and the size are of the upright box around it, turned as it may be. */
internal class PlacedImage(override val block: ImageBlock, override val x: Float, override val y: Float, val width: Float, override val height: Float,
                           /** As shown, before turning. */ val shownWidth: Float, val shownHeight: Float, val caption: PlacedText?) : Placed

internal class PlacedRule(override val block: DividerBlock, override val x: Float, override val y: Float, val width: Float, override val height: Float) : Placed
internal class PlacedBreak(override val block: PageBreakBlock, override val x: Float, override val y: Float, val width: Float, override val height: Float) : Placed
internal class PlacedContents(val layout: ContentsLayout, val from: Int, val to: Int, override val x: Float, override val y: Float) : Placed {
    override val block: ContentsBlock get() = layout.block
    override val height: Float get() = layout.tops[to] - layout.tops[from]
}

/** Lines of a note at the foot of a page. */
internal class PlacedNote(val id: String, val number: Int, val text: PlacedText)

/** Where a page starts: a block, and the line or height in it to go on from. */
internal data class Cursor(val block: Int, val line: Int = 0, val offset: Float = 0f, val notes: List<NoteRest> = emptyList())
internal data class NoteRest(val id: String, val paragraph: Int, val line: Int)

/** One page. It does not know its number, so pages after an edit can move without being made again. */
internal class PageLayout(val items: List<Placed>, val notes: List<PlacedNote>, val notesTop: Float)

/**
 * The document in pages. While [rest] is set, the pages after the last are still being made. Built for
 * exactly [document]; an older layout can still answer for the blocks it shares with a newer document.
 */
internal class DocumentLayout(val document: RichDocument, val numbering: Numbering, val headings: List<Heading>, val pages: List<PageLayout>,
                              /** Where each page begins. */ val starts: List<Cursor>, val rest: Cursor?, val bodyTop: Float, val bodyBottom: Float) {
    val complete: Boolean get() = rest == null

    /** The first page each block of the body is on, -1 for blocks not laid out yet. */
    val pageOf: IntArray = IntArray(document.blocks.size) { -1 }.also { first ->
        var index = 0
        pages.forEachIndexed { p, page ->
            for (item in page.items) {
                var at = index
                while (at < first.size && document.blocks[at] !== item.block) at++
                if (at < first.size) { index = at; if (first[at] < 0) first[at] = p }
            }
        }
    }

    /** The page each heading is on, for tables of contents. */
    val headingPages: Map<String, Int> by lazy {
        val wanted = headings.mapTo(HashSet()) { it.block }
        document.blocks.indices.filter { document.blocks[it].id in wanted }.associate { document.blocks[it].id to pageOf[it] }
    }

    /** The page a block, or the table it is in, begins on; -1 when it is not laid out or not in the body. */
    fun pageOfBlock(id: String): Int {
        val at = document.locate(id) ?: return -1
        return when (val container = at.container) {
            Container.Body -> pageOf[at.index]
            is Container.Cell -> pageOf[container.table]
            else -> -1
        }
    }
}
