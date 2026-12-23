package com.example.fucknotes.document.ui.engine

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.Paragraph as TextParagraph
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.example.fucknotes.document.Align
import com.example.fucknotes.document.BuiltInStyles
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.PageSetup
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.Script
import com.example.fucknotes.document.Underline
import com.example.fucknotes.document.edit.Match
import com.example.fucknotes.document.edit.NO_COLOR
import com.example.fucknotes.document.edit.indent
import com.example.fucknotes.document.edit.plus
import com.example.fucknotes.document.edit.shownMarker

/** What a page shows besides the document. The defaults are a printed page. */
internal class PageLook(
    val night: Boolean = false,
    /** Signs only the writer sees: page breaks, the grid of a table without borders, comments. */
    val marks: Boolean = false,
    /** Header and footer step back while the body is written, and the other way round. */
    val paleMargins: Boolean = false, val paleBody: Boolean = false,
    val matches: Map<String, List<Match>> = emptyMap(), val currentMatch: Match? = null,
    /** A picture that is being dragged is drawn by the dragging. */
    val hidden: String? = null,
    val picture: (ImageBlock) -> ImageBitmap?,
)

/** Draws pages. The canvas is in points; the caller scales it. */
internal class PagePainter(private val set: Typesetter) {
    private val shaper get() = set.shaper

    fun DrawScope.page(layout: DocumentLayout, index: Int, look: PageLook) {
        val setup = layout.document.setup
        paper(setup, look.night)
        val page = layout.pages.getOrNull(index) ?: return
        faded(look.paleMargins, setup) {
            for (header in listOf(true, false)) for (text in marginTexts(layout, index, header)) text(layout.document, text, look)
        }
        faded(look.paleBody, setup) {
            for (item in page.items) when (item) {
                is PlacedText -> text(layout.document, item, look)
                is PlacedTable -> table(layout.document, item, look)
                is PlacedImage -> if (item.block.id != look.hidden) image(layout.document, item, look)
                is PlacedRule -> line(item.x, item.y + item.height / 2, item.x + item.width, item.y + item.height / 2, color(item.block.color, look.night), item.block.thickness)
                is PlacedBreak -> if (look.marks) pageBreak(item, look)
                is PlacedContents -> contents(layout, item, look)
            }
            if (page.notes.isNotEmpty()) {
                val x = setup.marginLeft
                val ink = color(Shaper.BLACK, look.night)
                line(x, page.notesTop + 4f, x + minOf(144f, setup.contentWidth), page.notesTop + 4f, ink, 0.5f)
                for (note in page.notes) {
                    if (note.text.from == 0 && note.text.block === layout.document.footnotes[note.id]?.firstOrNull())
                        words(shaper.words(note.number.toString(), CharFormat(font = note.text.layout.base.font), 6.5f), x + 1f, note.text.y + note.text.layout.baselines[0] - 3f, look.night, Shaper.BLACK)
                    text(layout.document, note.text, look)
                }
            }
        }
    }

    fun DrawScope.paper(setup: PageSetup, night: Boolean) {
        val tint = setup.pageColor.takeIf { it != 0 }
        val paper = if (night) tint?.let(::nightBackground) ?: NightPage.PAPER else tint ?: DayPage.PAPER
        drawRect(Color(paper), size = Size(setup.width, setup.height))
    }

    private inline fun DrawScope.faded(pale: Boolean, setup: PageSetup, crossinline draw: () -> Unit) {
        if (!pale) { draw(); return }
        drawIntoCanvas { it.saveLayer(Rect(0f, 0f, setup.width, setup.height), Paint().apply { alpha = 0.45f }) }
        draw()
        drawIntoCanvas { it.restore() }
    }

    /** The header or footer of page [index] as placed text. */
    fun marginTexts(layout: DocumentLayout, index: Int, header: Boolean): List<PlacedText> {
        val document = layout.document
        val setup = document.setup
        val lines = if (header) document.header else document.footer
        if (lines.isEmpty() || setup.differentFirstPage && index == 0) return emptyList()
        val laid = lines.map { set.margin(document, it, maxOf(setup.contentWidth, 36f), FieldValues(index + 1, layout.pages.size)) }
        val height = laid.sumOf { (it.height + (it.format.spaceBefore ?: 0f)).toDouble() }.toFloat() + laid.dropLast(1).sumOf { (it.format.spaceAfter ?: 0f).toDouble() }.toFloat()
        var y = if (header) setup.headerDistance else setup.height - setup.footerDistance - height
        return laid.map { l ->
            y += l.format.spaceBefore ?: 0f
            PlacedText(l, 0, l.lineCount, setup.marginLeft, y).also { y += l.height + (l.format.spaceAfter ?: 0f) }
        }
    }

    private fun color(argb: Int, night: Boolean) = Color(if (night) nightColor(argb) else argb)
    private fun textColor(argb: Int, night: Boolean) = Color(if (night) nightText(argb) else argb)

    private fun DrawScope.line(x1: Float, y1: Float, x2: Float, y2: Float, color: Color, width: Float, effect: PathEffect? = null, cap: StrokeCap = StrokeCap.Butt) =
        drawLine(color, Offset(x1, y1), Offset(x2, y2), width, cap, effect)

    fun DrawScope.text(document: RichDocument, placed: PlacedText, look: PageLook) {
        background(placed, look.night)
        val layout = placed.layout
        val matches = look.matches[layout.paragraph.id]
        for (s in layout.stretches) {
            if (s.line !in placed.from until placed.to) continue
            val top = placed.origin + layout.tops[s.line]
            val size = Size(s.right - s.left, layout.tops[s.line + 1] - layout.tops[s.line])
            s.format.highlight?.takeIf { it != NO_COLOR }?.let { drawRect(Color(if (look.night) nightBackground(it) else it), Offset(placed.x + s.left, top), size) }
            if (look.marks && s.format.comment != null && document.comments[s.format.comment]?.resolved == false)
                drawRect(Color(0xFFF2B705).copy(alpha = if (look.night) 0.32f else 0.26f), Offset(placed.x + s.left, top), size)
        }
        if (matches != null) for (match in matches) for (line in layout.lineOf(match.start)..layout.lineOf(match.end - 1)) {
            if (line !in placed.from until placed.to) continue
            layout.forEachPiece(line, match.start, match.end) { a, b ->
                val tint = if (match == look.currentMatch) Color(0xFFFF9632) else Color(0xFFFFE066)
                drawRect(tint.copy(alpha = if (look.night) 0.45f else 0.75f), Offset(placed.x + a, placed.origin + layout.tops[line]), Size(b - a, layout.tops[line + 1] - layout.tops[line]))
            }
        }
        if (placed.from == 0) marker(placed, look.night)
        letters(placed, look.night)
        for (box in layout.boxes) {
            val line = layout.lineOf(box.offset)
            if (line !in placed.from until placed.to) continue
            val x = placed.x + layout.x(box.offset, line)
            val base = placed.origin + layout.baselines[line]
            if (box.math != null) box.math.draw(Ink(this, look.night, box.format.color ?: Shaper.BLACK), x, base)
            else words(shaper.words(box.words!!, ParagraphShaping.wordLook(box.format), box.format.size!!), x,
                if (box.format.script == Script.SUPER) base - box.format.size!! * 0.5f else base, look.night, box.format.color ?: Shaper.BLACK)
        }
        for (s in layout.stretches) if (s.line in placed.from until placed.to) decoration(placed, s, look.night)
    }

    /**
     * The letters, in as few goes as possible: lines that stand where the platform would put them are
     * painted together, and only text of mixed sizes is painted line by line.
     */
    private fun DrawScope.letters(placed: PlacedText, night: Boolean) {
        val layout = placed.layout
        var line = placed.from
        while (line < placed.to) {
            val segment = layout.segment(line)
            fun shift(l: Int) = placed.origin + layout.baselines[l] - segment.shaped.getLineBaseline(layout.lineInSegment(l)) / UNITS
            val by = shift(line)
            var end = line + 1
            while (end < placed.to && layout.segment(end) === segment && kotlin.math.abs(shift(end) - by) < 0.02f) end++
            val whole = layout.lineInSegment(line) == 0 && end - line == segment.shaped.lineCount
            val text = if (night) segment.night() else segment.shaped
            if (whole) paint(text, placed.x + segment.x, by)
            else {
                val top = by + segment.shaped.getLineTop(layout.lineInSegment(line)) / UNITS
                val bottom = by + segment.shaped.getLineBottom(layout.lineInSegment(end - 1)) / UNITS
                clipRect(placed.x + segment.x - 40f, top, placed.x + segment.x + segment.width + 40f, bottom) { paint(text, placed.x + segment.x, by) }
            }
            line = end
        }
    }

    private fun DrawScope.paint(text: TextParagraph, x: Float, y: Float) = drawIntoCanvas { canvas ->
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(1f / UNITS, 1f / UNITS)
        text.paint(canvas)
        canvas.restore()
    }

    private fun DrawScope.words(words: ShapedWords, x: Float, baseline: Float, night: Boolean, color: Int) {
        val text = if (!night) words.paragraph else words.night ?: words.recolored(color).also { words.night = it }
        paint(text, x, baseline - words.baseline)
    }

    private fun DrawScope.decoration(placed: PlacedText, s: Stretch, night: Boolean) {
        val look = s.format
        val size = look.size ?: 11f
        val base = placed.origin + placed.layout.baselines[s.line]
        val left = placed.x + s.left
        val right = placed.x + s.right
        val ink = textColor(look.color ?: if (look.link != null) LINK_COLOR else Shaper.BLACK, night)
        val width = maxOf(0.5f, size * 0.055f)
        val y = base + size * 0.13f
        val kind = look.underline ?: if (look.link != null) Underline.SINGLE else Underline.NONE
        when (kind) {
            Underline.NONE -> Unit
            Underline.SINGLE -> line(left, y, right, y, ink, width)
            Underline.DOUBLE -> { line(left, y - width * 0.4f, right, y - width * 0.4f, ink, width * 0.8f); line(left, y + width * 1.4f, right, y + width * 1.4f, ink, width * 0.8f) }
            Underline.DOTTED -> line(left + width, y, right, y, ink, width * 1.3f, PathEffect.dashPathEffect(floatArrayOf(0.01f, width * 2.6f)), StrokeCap.Round)
            Underline.DASHED -> line(left, y, right, y, ink, width, PathEffect.dashPathEffect(floatArrayOf(size * 0.35f, size * 0.2f)))
            Underline.WAVY -> {
                val wave = size * 0.16f
                val path = Path().apply {
                    moveTo(left, y + width)
                    var x = left
                    var up = true
                    while (x < right - 0.01f) {
                        val next = minOf(x + wave, right)
                        quadraticTo((x + next) / 2, y + width + if (up) -wave * 0.9f else wave * 0.9f, next, y + width)
                        x = next
                        up = !up
                    }
                }
                drawPath(path, ink, style = Stroke(width * 0.9f))
            }
        }
        if (look.strike == true) line(left, base - size * 0.26f, right, base - size * 0.26f, textColor(look.color ?: Shaper.BLACK, night), width)
    }

    /** Shading and borders, from indent to indent and running on between paragraphs that share them. */
    private fun DrawScope.background(placed: PlacedText, night: Boolean) {
        val format = placed.layout.format
        val shading = format.shading?.takeIf { it != NO_COLOR }
        val border = format.border?.takeIf { it.width > 0f }
        if (shading == null && border == null) return
        val code = placed.code
        val box = code?.let { codeBox(placed, it) }
        val indent = (format.indentStart ?: 0f) + minOf(format.firstLine ?: 0f, 0f)
        val left = box?.left ?: (placed.x + indent - PAD)
        val right = box?.right ?: (placed.x + placed.layout.key.width - (format.indentEnd ?: 0f) + PAD)
        val top = box?.top ?: (placed.y - if (placed.joinsAbove) 0f else PAD_ABOVE)
        val bottom = box?.bottom ?: (placed.y + placed.height + if (placed.joinsBelow) placed.gapBelow else PAD_ABOVE)
        if (shading != null && code != null) {
            val fill = Color(if (night) nightBackground(shading) else shading)
            val upper = CornerRadius(if (code.begins) CODE_CORNER else 0f)
            val lower = CornerRadius(if (code.ends) CODE_CORNER else 0f)
            // A little over the next line, which paints over it again: no seam shows between them.
            val shape = RoundRect(left, top, right, bottom + if (code.ends) 0f else 0.5f, upper, upper, lower, lower)
            drawPath(Path().apply { addRoundRect(shape) }, fill)
        } else if (shading != null) drawRect(Color(if (night) nightBackground(shading) else shading), Offset(left, top), Size(right - left, bottom - top))
        if (border == null) return
        val ink = color(border.color, night)
        val half = border.width / 2
        if (border.top && !placed.joinsAbove) line(left, top + half, right, top + half, ink, border.width)
        if (border.bottom && !placed.joinsBelow) line(left, bottom - half, right, bottom - half, ink, border.width)
        if (border.start) line(left + half, top, left + half, bottom, ink, border.width)
        if (border.end) line(right - half, top, right - half, bottom, ink, border.width)
    }

    private fun DrawScope.marker(placed: PlacedText, night: Boolean) {
        val list = placed.layout.paragraph.format.list ?: return
        val look = ParagraphShaping.markerLook(placed.layout.paragraph, placed.layout.base)
        val size = look.size ?: 11f
        val box = markerBox(placed) ?: return
        val base = placed.origin + placed.layout.baselines[0]
        val ink = textColor(look.color ?: Shaper.BLACK, night)
        val middle = base - size * 0.29f
        val x = box.left
        when (list.kind) {
            ListKind.NUMBER -> placed.layout.key.label?.let { words(shaper.words(it, look), x, base, night, look.color ?: Shaper.BLACK) }
            ListKind.BULLET -> when (list.shownMarker()) {
                "circle" -> drawCircle(ink, size * 0.16f, Offset(x + size * 0.22f, middle), style = Stroke(size * 0.06f))
                "square" -> drawRect(ink, Offset(x + size * 0.07f, middle - size * 0.15f), Size(size * 0.3f, size * 0.3f))
                "dash" -> line(x, middle, x + size * 0.42f, middle, ink, size * 0.075f)
                "arrow" -> drawPath(Path().apply { moveTo(x + size * 0.05f, middle - size * 0.24f); lineTo(x + size * 0.45f, middle); lineTo(x + size * 0.05f, middle + size * 0.24f); lineTo(x + size * 0.17f, middle); close() }, ink)
                "check" -> tick(x, middle - size * 0.25f, size * 0.5f, ink, size * 0.09f)
                else -> drawCircle(ink, size * 0.18f, Offset(x + size * 0.2f, middle))
            }
            ListKind.CHECK -> {
                val edge = color(if (list.checked) CHECKED else 0xFF7A8291.toInt(), night)
                val corner = CornerRadius(box.width * 0.2f)
                if (list.checked) drawRoundRect(edge, box.topLeft, box.size, corner) else drawRoundRect(edge, box.topLeft, box.size, corner, Stroke(box.width * 0.09f))
                if (list.checked) tick(box.left + box.width * 0.2f, box.top + box.height * 0.22f, box.width * 0.6f, if (night) Color.Black else Color.White, box.width * 0.13f)
            }
        }
    }

    private fun DrawScope.tick(x: Float, y: Float, size: Float, color: Color, width: Float) =
        drawPath(Path().apply { moveTo(x, y + size * 0.5f); lineTo(x + size * 0.36f, y + size * 0.85f); lineTo(x + size, y + size * 0.1f) }, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))

    private fun DrawScope.table(document: RichDocument, placed: PlacedTable, look: PageLook) {
        if (placed.repeated > 0f) {
            grid(placed, 0f, placed.repeated, placed.y, look)
            for (text in placed.headerTexts()) text(document, text, look)
        }
        grid(placed, placed.from, placed.to, placed.origin, look)
        for ((_, text) in placed.texts()) text(document, text, look)
    }

    private fun DrawScope.grid(placed: PlacedTable, from: Float, to: Float, origin: Float, look: PageLook) {
        val table = placed.layout.table
        val cells = placed.layout.cells.filter { it.bottom > from && it.top < to }
        fun rect(cell: CellLayout) = Rect(placed.x + cell.x, origin + maxOf(cell.top, from), placed.x + cell.x + cell.width, origin + minOf(cell.bottom, to))
        for (cell in cells) cell.entry.cell.shading?.takeIf { it != NO_COLOR }?.let { shade ->
            val r = rect(cell)
            drawRect(Color(if (look.night) nightBackground(shade) else shade), r.topLeft, r.size)
        }
        val bare = table.borderWidth <= 0f || table.borderColor ushr 24 == 0
        if (bare && !look.marks) return
        val ink = if (bare) Color(0xFF8A93A3).copy(alpha = 0.55f) else color(table.borderColor, look.night)
        val style: DrawStyle = if (bare) Stroke(0.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2f, 2f))) else Stroke(table.borderWidth)
        for (cell in cells) rect(cell).let { drawRect(ink, it.topLeft, it.size, style = style) }
    }

    private fun DrawScope.image(document: RichDocument, placed: PlacedImage, look: PageLook) {
        val block = placed.block
        picture(block, placed.x + placed.width / 2, placed.y + placed.height / 2, placed.shownWidth, placed.shownHeight, look)
        placed.caption?.let { text(document, it, look) }
    }

    /** A picture around its middle, cropped, turned, rounded and framed. */
    fun DrawScope.picture(block: ImageBlock, x: Float, y: Float, width: Float, height: Float, look: PageLook) {
        val bitmap = look.picture(block)
        withTransform({ translate(x, y); rotate(block.rotation, Offset.Zero); translate(-width / 2, -height / 2) }) {
            val radius = minOf(block.cornerRadius, minOf(width, height) / 2)
            val outline = Path().apply { addRoundRect(RoundRect(0f, 0f, width, height, CornerRadius(radius))) }
            if (bitmap == null) drawPath(outline, Color(if (look.night) 0xFF1D2128 else 0xFFEEF1F5))
            else {
                val left = (block.cropLeft * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
                val top = (block.cropTop * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)
                val part = IntSize((block.cropRight * bitmap.width).toInt().coerceIn(left + 1, bitmap.width) - left, (block.cropBottom * bitmap.height).toInt().coerceIn(top + 1, bitmap.height) - top)
                val draw: DrawScope.() -> Unit = {
                    // Scaled as a whole, since a target in whole points would be off by up to half of one.
                    withTransform({ scale(width / part.width, height / part.height, Offset.Zero) }) {
                        drawImage(bitmap, IntOffset(left, top), part, IntOffset.Zero, part, filterQuality = FilterQuality.Medium)
                    }
                }
                if (radius > 0f) clipPath(outline, block = draw) else draw()
            }
            if (block.borderWidth > 0f && block.borderColor ushr 24 != 0) drawPath(outline, color(block.borderColor, look.night), style = Stroke(block.borderWidth))
        }
    }

    private fun DrawScope.pageBreak(placed: PlacedBreak, look: PageLook) {
        val ink = Color(0xFF8A93A3)
        val label = shaper.words("Page break", CharFormat(font = BuiltInStyles.DEFAULT_FONT, color = 0xFF8A93A3.toInt()), 8f)
        val middle = placed.y + placed.height / 2
        val left = placed.x + (placed.width - label.width) / 2
        val dashes = PathEffect.dashPathEffect(floatArrayOf(2f, 2f))
        line(placed.x, middle, left - 6f, middle, ink, 0.5f, dashes)
        line(left + label.width + 6f, middle, placed.x + placed.width, middle, ink, 0.5f, dashes)
        words(label, left, middle + 2.5f, look.night, 0xFF8A93A3.toInt())
    }

    private fun DrawScope.contents(layout: DocumentLayout, placed: PlacedContents, look: PageLook) {
        val contents = placed.layout
        val normal = ParagraphShaping.wordLook(layout.document.style(BuiltInStyles.NORMAL).char)
        val size = normal.size ?: 11f
        val ink = normal.color ?: Shaper.BLACK
        val right = placed.x + contents.width
        for (line in placed.from until placed.to) {
            val base = placed.y + contents.tops[line + 1] - contents.tops[placed.from] - size * 0.42f
            if (line == 0) {
                val style = layout.document.style(BuiltInStyles.NORMAL).char.with(layout.document.style("Heading 1").char)
                if (contents.block.title.isNotBlank()) words(contents.title, placed.x, base - 4f, look.night, style.color ?: ink)
                continue
            }
            val heading = contents.headings[line - 1]
            val number = shaper.words((layout.headingPages[heading.block]?.takeIf { it >= 0 }?.plus(1) ?: "").toString().ifEmpty { "\u2026" }, normal)
            val left = placed.x + contents.indent(line)
            val entry = contents.entries[line - 1]
            val room = right - number.width - 10f - left
            clipRect(left, base - size * 1.3f, left + minOf(entry.width + 1f, room), base + size * 0.6f) { words(entry, left, base, look.night, ink) }
            words(number, right - number.width, base, look.night, ink)
            val from = left + minOf(entry.width, room) + 4f
            if (from < right - number.width - 6f) line(from, base - 0.5f, right - number.width - 4f, base - 0.5f, textColor(ink, look.night).copy(alpha = 0.6f), 0.7f, PathEffect.dashPathEffect(floatArrayOf(0.01f, 3f)), StrokeCap.Round)
        }
    }

    /** One equation by itself, in the colour it was shaped with. */
    fun DrawScope.equation(box: MathBox, x: Float, baseline: Float, argb: Int) = box.draw(Ink(this, night = false, argb), x, baseline)

    private inner class Ink(private val scope: DrawScope, private val night: Boolean, private val argb: Int) : MathCanvas {
        override fun words(words: ShapedWords, x: Float, baseline: Float) = with(this@PagePainter) { scope.words(words, x, baseline, night, argb) }
        override fun line(x1: Float, y1: Float, x2: Float, y2: Float, width: Float) = with(this@PagePainter) { scope.line(x1, y1, x2, y2, textColor(argb, night), width) }
        override fun path(path: Path, width: Float) = scope.drawPath(path, textColor(argb, night), style = Stroke(width, join = StrokeJoin.Round, cap = StrokeCap.Round))
    }

    companion object {
        const val PAD = 6f
        const val PAD_ABOVE = 3f
        const val CODE_CORNER = 6f

        /** What a line of code draws of the box around its block. */
        fun codeBox(placed: PlacedText, code: CodeEdges): Rect {
            val format = placed.layout.format
            val start = maxOf(format.indentStart ?: 0f, 0f)
            val end = maxOf(format.indentEnd ?: 0f, 0f)
            return Rect(placed.x + start - minOf(start, CodeEdges.SIDE), placed.y - code.above,
                placed.x + placed.layout.key.width - end + minOf(end, CodeEdges.SIDE), placed.y + placed.height + if (code.ends) code.below else placed.gapBelow)
        }
        const val CHECKED = 0xFF2F6FBF.toInt()
    }
}

/** Where the marker of a list item stands, on the page; a tap on it ticks a checkbox. */
internal fun markerBox(placed: PlacedText): Rect? {
    val layout = placed.layout
    val list = layout.paragraph.format.list ?: return null
    if (placed.from > 0) return null
    val size = (ParagraphShaping.markerLook(layout.paragraph, layout.base).size ?: 11f)
    val hang = maxOf(-(layout.format.firstLine ?: 0f), 0f)
    val centred = layout.format.align == Align.CENTER || layout.format.align == Align.END
    val x = placed.x + when {
        centred -> layout.x(0, 0) - maxOf(hang, size)
        layout.key.beside != null -> layout.segment(0).x + (layout.format.firstLine ?: 0f).coerceAtLeast(0f)
        else -> (layout.format.indentStart ?: 0f) + (layout.format.firstLine ?: 0f)
    }
    val base = placed.origin + layout.baselines[0]
    if (list.kind != ListKind.CHECK) return Rect(x, base - size, x + size, base + size * 0.2f)
    val side = size * 0.95f
    return Rect(x, base - size * 0.32f - side / 2, x + side, base - size * 0.32f + side / 2)
}
