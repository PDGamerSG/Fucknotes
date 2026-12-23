package com.example.fucknotes.document.ui.engine

import com.example.fucknotes.document.Align
import com.example.fucknotes.document.ContentsBlock
import com.example.fucknotes.document.DividerBlock
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.ImageWrap
import com.example.fucknotes.document.PageBreakBlock
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.code.sameCode
import com.example.fucknotes.document.edit.Container
import com.example.fucknotes.document.edit.NO_COLOR
import com.example.fucknotes.document.edit.isCode
import com.example.fucknotes.document.edit.shown
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private const val EPSILON = 0.05f
private const val NOTE_GAP = 8f
private const val WRAP_GAP = 9f
private const val CAPTION_GAP = 4f
private const val OBJECT_AFTER = 8f
private const val RULE_HEIGHT = 12f
private const val BREAK_HEIGHT = 14f

/**
 * Fills pages with blocks, one page at a time from any [Cursor], so an edit can start at its page and
 * stop as soon as the pages after it fall as they did before.
 */
internal class Paginator(private val set: Typesetter, private val document: RichDocument, private val numbering: Numbering, private val headings: List<Heading>) {
    private val setup = document.setup
    private val blocks = document.blocks
    private val left = setup.marginLeft
    private val width = maxOf(setup.contentWidth, 36f)
    val top = maxOf(setup.marginTop, margin(document.header, setup.headerDistance))
    val bottom = maxOf(setup.height - maxOf(setup.marginBottom, margin(document.footer, setup.footerDistance)), top + 72f)

    /** A tall header or footer pushes the text away from the edge. */
    private fun margin(paragraphs: List<Paragraph>, distance: Float): Float {
        if (paragraphs.isEmpty()) return 0f
        return distance + paragraphs.sumOf { p ->
            val l = set.paragraph(document, p, width, Container.Header, numbering, fields = FieldValues(1, 1))
            (l.height + (l.format.spaceBefore ?: 0f) + (l.format.spaceAfter ?: 0f)).toDouble()
        }.toFloat()
    }

    private fun layout(index: Int, beside: Beside? = null): ParagraphLayout = set.paragraph(document, blocks[index] as Paragraph, width, Container.Body, numbering, beside)

    /** The page from [start], and where the next one starts; null after the last. */
    fun page(start: Cursor): Pair<PageLayout, Cursor?> = Filling(start).run()

    private inner class Filling(private val start: Cursor) {
        private val items = ArrayList<Placed>()
        private var y = top
        /** Space asked for below the last thing, given only if something follows. */
        private var after = 0f
        private var pictureStart = 0f
        private var pictureEnd = 0f
        private var pictureBottom = 0f
        private val foot = Foot()

        fun run(): Pair<PageLayout, Cursor?> {
            for (rest in start.notes) foot.add(rest.id, rest.paragraph, rest.line, (bottom - top) / 2)
            var i = start.block
            var line = start.line
            var offset = start.offset
            var next: Cursor? = null
            while (i < blocks.size) {
                next = when (val block = blocks[i]) {
                    is Paragraph -> text(i, line)
                    is TableBlock -> table(i, block, offset)
                    is ImageBlock -> image(i, block)
                    is ContentsBlock -> contents(i, block, line)
                    is DividerBlock -> rule(i, block)
                    is PageBreakBlock -> {
                        settle()
                        items += PlacedBreak(block, left, minOf(y, bottom - BREAK_HEIGHT), width, BREAK_HEIGHT)
                        Cursor(i + 1)
                    }
                }
                if (next != null) break
                i++
                line = 0
                offset = 0f
            }
            if (next != null) closeBox()
            // Notes too long for this page need another, even after the last word.
            if (next == null && foot.rest.isNotEmpty()) next = Cursor(blocks.size)
            val page = PageLayout(items, foot.placed(), foot.top)
            return page to next?.copy(notes = foot.rest)?.takeIf { it.block < blocks.size || it.notes.isNotEmpty() }
        }

        /** The page ends between two lines of code: the box on it ends with it. */
        private fun closeBox() {
            val last = items.lastOrNull() as? PlacedText ?: return
            val code = last.code?.takeIf { !it.ends } ?: return
            items[items.size - 1] = PlacedText(last.layout, last.from, last.to, last.x, last.y, last.joinsAbove, false, 0f, CodeEdges(code.above, CodeEdges.BELOW, code.begins, true))
        }

        /** Below the last block, and below a picture text flowed beside. */
        private fun settle() { y = maxOf(y + after, pictureBottom); after = 0f; pictureBottom = 0f }

        private fun text(i: Int, line: Int): Cursor? {
            var layout = layout(i)
            val format = layout.format
            val own = blocks[i] as Paragraph
            val code = own.isCode
            if (line == 0 && format.pageBreakBefore == true && (items.isNotEmpty())) return Cursor(i)
            val previous = (blocks.getOrNull(i - 1) as? Paragraph)?.takeIf { items.isNotEmpty() && line == 0 }
            val tight = previous != null && sameList(previous, blocks[i] as Paragraph)
            val before = when {
                line > 0 || tight -> 0f
                // Word drops the space on top of a page unless the page was asked for.
                items.isEmpty() && i > 0 && blocks[i - 1] !is PageBreakBlock && format.pageBreakBefore != true -> 0f
                else -> format.spaceBefore ?: 0f
            }
            val gap = (if (tight) 0f else after) + before
            // A box around code begins here, or begins again on top of a page.
            val opens = code && !(previous != null && sameCode(previous, own))
            val above = if (!opens) 0f else if (line > 0 || i > 0 && sameCode(blocks[i - 1], own)) CodeEdges.AGAIN else CodeEdges.ABOVE
            val below = if (code) CodeEdges.BELOW else 0f
            val clear = if (opens && items.isNotEmpty()) maxOf(gap, CodeEdges.FROM_LINES * 2) else gap
            var from = y + clear + above
            if (code && line == 0) from = maxOf(from, pictureBottom + above)
            else if (pictureBottom > from + EPSILON && line == 0) {
                layout = layout(i, Beside(pictureStart, pictureEnd, pictureBottom - from))
                // Too little room beside the picture: the words go under it.
                if (layout.segments[0].width >= width - EPSILON) { from = maxOf(from, pictureBottom); layout = layout(i) }
            }
            if (line == 0 && format.keepWithNext == true && items.isNotEmpty() && !leadFits(i, from)) return Cursor(i)
            val count = layout.lineCount
            // Every line of code leaves room for the end of its box, should the page end after it.
            val room = bottom - from + layout.tops[line] - below
            var end = line
            val taken = foot.copy()
            while (end < count) {
                val base = from + layout.tops[end + 1] - layout.tops[line]
                val fits = layout.tops[end + 1] <= room - foot.height + EPSILON
                if (!fits) break
                val here = if (layout.notes.isEmpty()) emptyList() else layout.notes.filter { it.first == end }
                if (here.any { !foot.add(it.second, 0, 0, bottom - base - foot.height) }) break
                end++
                if (foot.rest.isNotEmpty() && end < count) break
            }
            if (end < count) {
                val fitted = end
                // No single line of a paragraph alone at the foot or on top of a page.
                if (count - end == 1 && end - line > 1) end--
                if (line == 0 && end == 1 && count > 1) end = 0
                if (end <= line) {
                    if (items.isNotEmpty()) { foot.become(taken); return Cursor(i, line) }
                    end = maxOf(fitted, line + 1)
                }
                if (end != fitted) {
                    foot.become(taken)
                    for ((at, id) in layout.notes) if (at in line until end) foot.add(id, 0, 0, bottom - (from + layout.tops[end] - layout.tops[line]) - foot.height)
                }
            }
            val follower = blocks.getOrNull(i + 1) as? Paragraph
            val joins = { other: Paragraph? -> other != null && (format.shading != null && format.shading != NO_COLOR || format.border != null) &&
                document.shown(other).let { it.shading == format.shading && it.border == format.border && it.indentStart == format.indentStart && it.indentEnd == format.indentEnd } }
            val joinsBelow = end == count && if (code) follower != null && sameCode(own, follower) else joins(follower)
            val edges = if (code) CodeEdges(above, if (joinsBelow) 0f else below, opens, !joinsBelow) else null
            val space = format.spaceAfter ?: 0f
            items += PlacedText(layout, line, end, left, from, line > 0 || joins(previous), end < count || joinsBelow, if (joinsBelow) space + (document.shown(follower!!).spaceBefore ?: 0f) else 0f, edges)
            y = from + layout.tops[end] - layout.tops[line] + (edges?.below ?: 0f)
            after = if (edges?.ends == true) maxOf(space, CodeEdges.GAP) else space
            return if (end < count) Cursor(i, end) else null
        }

        /** Whether the headings from [first] on and the start of what follows them fit on this page. */
        private fun leadFits(first: Int, from: Float): Boolean {
            var height = 0f
            var i = first
            while (i < blocks.size) {
                val block = blocks[i]
                if (block !is Paragraph) {
                    height += when (block) {
                        is ImageBlock -> block.box().second
                        is TableBlock -> set.table(document, block, numbering).let { it.rows[minOf(1, it.rows.size - 1)] }
                        else -> 0f
                    }
                    break
                }
                val layout = layout(i)
                if (i > first) height += layout.format.spaceBefore ?: 0f
                if (layout.format.keepWithNext != true || i - first > 12) {
                    if (block.isCode) height += CodeEdges.ABOVE + CodeEdges.BELOW
                    height += layout.tops[if (layout.lineCount <= 3) layout.lineCount else 2]
                    break
                }
                height += layout.height + (layout.format.spaceAfter ?: 0f)
                i++
            }
            return from + height <= bottom - foot.height + EPSILON || height > bottom - top
        }

        private fun table(i: Int, block: TableBlock, offset: Float): Cursor? {
            settle()
            val layout = set.table(document, block, numbering)
            val x = left + when (block.align) {
                Align.CENTER -> (width - layout.width) / 2
                Align.END -> width - layout.width
                else -> 0f
            }
            val repeated = if (offset > 0f && offset >= layout.header) layout.header else 0f
            var room = bottom - y - repeated - foot.height
            var to = layout.breakAfter(offset, room)
            if (layout.notes.isNotEmpty()) {
                // The notes of the rows take room from the rows: fewer rows until both fit.
                val taken = foot.copy()
                while (to > offset) {
                    foot.become(taken)
                    val all = layout.notes.filter { it.first >= offset && it.first < to }.all { foot.add(it.second, 0, 0, bottom - y - repeated - (to - offset) - foot.height) }
                    if (all) break
                    room = to - offset - 1f
                    to = layout.breakAfter(offset, room)
                }
                if (to <= offset) foot.become(taken)
            }
            val onlyHeader = offset == 0f && layout.header > 0f && to <= layout.header + EPSILON && to < layout.height
            if (to <= offset + EPSILON || onlyHeader) {
                if (items.isNotEmpty()) return Cursor(i, offset = offset)
                to = layout.breakInside(offset, maxOf(room, 24f))
            }
            items += PlacedTable(layout, offset, to, x, y)
            y += repeated + to - offset
            return if (to < layout.height - EPSILON) Cursor(i, offset = to) else null
        }

        private fun image(i: Int, block: ImageBlock): Cursor? {
            settle()
            var (boxWidth, boxHeight) = block.box()
            // A picture made for a larger page is shown smaller, never cut.
            val scale = minOf(1f, width / boxWidth, (bottom - top - 24f) / boxHeight)
            boxWidth *= scale
            boxHeight *= scale
            val beside = block.wrap != ImageWrap.BLOCK && boxWidth + WRAP_GAP + ParagraphShaping.MIN_BESIDE <= width
            val caption = if (block.caption.isBlank()) null else set.paragraph(document, set.caption(block), if (beside) boxWidth else width, Container.Body, numbering)
            val total = boxHeight + (caption?.let { it.height + CAPTION_GAP } ?: 0f)
            if (y + total > bottom - foot.height + EPSILON && items.isNotEmpty()) return Cursor(i)
            val x = left + when {
                beside -> if (block.wrap == ImageWrap.SQUARE_START) 0f else width - boxWidth
                block.align == Align.CENTER -> (width - boxWidth) / 2
                block.align == Align.END -> width - boxWidth
                else -> 0f
            }
            val captionX = if (beside) x else left
            items += PlacedImage(block, x, y, boxWidth, boxHeight, block.width * scale, block.height * scale, caption?.let { PlacedText(it, 0, it.lineCount, captionX, y + boxHeight + CAPTION_GAP) })
            if (beside) {
                pictureStart = if (block.wrap == ImageWrap.SQUARE_START) boxWidth + WRAP_GAP else 0f
                pictureEnd = if (block.wrap == ImageWrap.SQUARE_END) boxWidth + WRAP_GAP else 0f
                pictureBottom = y + total + WRAP_GAP / 2
            } else {
                y += total
                after = OBJECT_AFTER
            }
            return null
        }

        private fun rule(i: Int, block: DividerBlock): Cursor? {
            settle()
            if (y + RULE_HEIGHT > bottom - foot.height && items.isNotEmpty()) return Cursor(i)
            items += PlacedRule(block, left, y, width, RULE_HEIGHT)
            y += RULE_HEIGHT
            return null
        }

        private fun contents(i: Int, block: ContentsBlock, line: Int): Cursor? {
            settle()
            val layout = set.contents(document, block, headings, width)
            var end = line
            while (end < layout.lineCount && y + layout.tops[end + 1] - layout.tops[line] <= bottom - foot.height + EPSILON) end++
            // The title does not stay behind alone.
            if (line == 0 && end == 1 && layout.lineCount > 1) end = 0
            if (end == line && layout.lineCount > line) { if (items.isNotEmpty()) return Cursor(i, line); end = line + 1 }
            items += PlacedContents(layout, line, end, left, y)
            y += layout.tops[end] - layout.tops[line]
            after = OBJECT_AFTER
            return if (end < layout.lineCount) Cursor(i, end) else null
        }
    }

    /** The notes at the bottom of the page being filled. */
    private inner class Foot {
        private var lines = ArrayList<Triple<String, ParagraphLayout, IntRange>>()
        var rest: List<NoteRest> = emptyList()
            private set
        var height = 0f
            private set
        val top: Float get() = bottom - height

        fun copy() = Foot().also { it.become(this) }
        fun become(other: Foot) { lines = ArrayList(other.lines); rest = other.rest; height = other.height }

        /** Places note [id] from a line on, in [room] more points. What is over waits for the next page; false when not even a line fits. */
        fun add(id: String, paragraph: Int, line: Int, room: Float): Boolean {
            if (rest.isNotEmpty()) { rest = rest + NoteRest(id, paragraph, line); return true }
            val note = document.footnotes[id] ?: return true
            val gap = if (lines.isEmpty()) NOTE_GAP else 0f
            var used = gap
            for (p in paragraph until note.size) {
                val layout = set.paragraph(document, note[p], width - NOTE_INDENT, NOTE, numbering)
                val from = if (p == paragraph) line else 0
                var to = from
                while (to < layout.lineCount && used + layout.tops[to + 1] - layout.tops[from] <= room + EPSILON) to++
                if (to == from && lines.isEmpty() && used == gap && room >= (bottom - this@Paginator.top) / 2 - EPSILON) to = from + 1
                if (to > from) {
                    lines += Triple(id, layout, from until to)
                    used += layout.tops[to] - layout.tops[from]
                }
                if (to < layout.lineCount) {
                    if (used == gap) return false
                    rest = listOf(NoteRest(id, p, to))
                    break
                }
            }
            height += used
            return true
        }

        fun placed(): List<PlacedNote> {
            var y = top + NOTE_GAP
            return lines.map { (id, layout, range) ->
                PlacedNote(id, numbering.notes[id] ?: 0, PlacedText(layout, range.first, range.last + 1, left + NOTE_INDENT, y)).also { y += it.text.height }
            }
        }
    }

    companion object {
        const val NOTE_INDENT = 12f

        /** Items of one list stand close unless told otherwise. */
        fun sameList(a: Paragraph, b: Paragraph): Boolean {
            val first = a.format.list ?: return false
            val second = b.format.list ?: return false
            return first.listId == second.listId && a.format.spaceAfter == null && b.format.spaceBefore == null
        }
    }
}

/** The upright box a turned picture takes. */
internal fun ImageBlock.box(): Pair<Float, Float> {
    val width = maxOf(width, 1f)
    val height = maxOf(height, 1f)
    if (rotation % 360f == 0f) return width to height
    val angle = Math.toRadians(rotation.toDouble())
    val c = abs(cos(angle)).toFloat()
    val s = abs(sin(angle)).toFloat()
    return width * c + height * s to width * s + height * c
}
