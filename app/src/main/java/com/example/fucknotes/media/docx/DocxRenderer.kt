package com.example.fucknotes.media.docx

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.text.LineBreaker
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.BackgroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.TabStopSpan
import com.example.fucknotes.media.pptx.PptxColors
import com.example.fucknotes.media.pptx.XmlNode

/**
 * Lays a Word document out on pages of its own size.
 *
 * Styles, lists, tables, pictures, headers and footers are resolved the way Word stores them and
 * drawn with Android's text engine. Columns and text wrapped around a picture are laid out in one
 * column, and fonts Android does not ship are replaced, so a line can break in another place than
 * in Word; the content, its order and its look are the document's.
 */
internal class DocxRenderer(private val word: DocxPackage) {

    private val section: XmlNode? = word.body.child("w:sectPr") ?: word.body.descendants("w:sectPr").lastOrNull()
    private val sections = word.body.descendants("w:sectPr")
    private fun page(name: String, attribute: String, fallback: Float) =
        section?.child(name)?.attr(attribute)?.toFloatOrNull()?.div(20f) ?: fallback

    val pageWidth = page("w:pgSz", "w:w", 612f).coerceIn(72f, 2000f)
    val pageHeight = page("w:pgSz", "w:h", 792f).coerceIn(72f, 2000f)
    private val left = page("w:pgMar", "w:left", 72f).coerceIn(0f, pageWidth / 3)
    private val right = page("w:pgMar", "w:right", 72f).coerceIn(0f, pageWidth / 3)
    private val marginTop = kotlin.math.abs(page("w:pgMar", "w:top", 72f)).coerceAtMost(pageHeight / 3)
    private val marginBottom = kotlin.math.abs(page("w:pgMar", "w:bottom", 72f)).coerceAtMost(pageHeight / 3)
    private val headerAt = page("w:pgMar", "w:header", 36f)
    private val footerAt = page("w:pgMar", "w:footer", 36f)
    private val width = pageWidth - left - right

    private val counters = HashMap<Int, IntArray>()
    private val notes = ArrayList<String>()
    private var part = word.document
    private var pageNumber = 1
    private var pageTotal = 1

    /** Draws every page into [pdf]; [onPage] is told how far it is and may stop the work by throwing. */
    fun render(pdf: PdfDocument, maxPages: Int, onPage: (Int, Int) -> Unit) {
        val body = boxes(word.body.children, width, null).toMutableList()
        body += footnotes()
        require(body.isNotEmpty()) { "This Word document is empty" }

        val firstDiffers = section?.child("w:titlePg")?.let { it.attr("w:val") !in setOf("0", "false") } ?: false
        // Laid out once here for its height, then again on each page for its page number.
        val top = maxOf(marginTop, headerAt + band("w:headerReference", "default").stackHeight() + 6f)
        val bottom = pageHeight - maxOf(marginBottom, footerAt + band("w:footerReference", "default").stackHeight() + 6f)
        val pages = paginate(body, top, bottom)
        require(pages.size <= maxPages) { "This document has ${pages.size} pages; the most a notebook holds is $maxPages" }
        pageTotal = pages.size
        pages.forEachIndexed { index, slices ->
            onPage(index + 1, pages.size)
            pageNumber = index + 1
            val sheet = pdf.startPage(PdfDocument.PageInfo.Builder(pageWidth.toInt(), pageHeight.toInt(), index + 1).create())
            try {
                val canvas = sheet.canvas
                val kind = if (index == 0 && firstDiffers) "first" else "default"
                stack(canvas, band("w:headerReference", kind), headerAt)
                val footer = band("w:footerReference", kind)
                stack(canvas, footer, pageHeight - footerAt - footer.stackHeight())
                slices.forEach { it.box.draw(canvas, left, it.y, it.from, it.to) }
            } finally { pdf.finishPage(sheet) }
        }
    }

    private class Slice(val box: Box, val y: Float, val from: Float, val to: Float)

    private fun paginate(boxes: List<Box>, top: Float, bottom: Float): List<List<Slice>> {
        val pages = ArrayList<ArrayList<Slice>>()
        var current = ArrayList<Slice>()
        var y = top
        fun turn() { pages += current; current = ArrayList(); y = top }
        boxes.forEachIndexed { i, box ->
            if (box.pageBreak && (current.isNotEmpty() || pages.isEmpty() && i > 0)) turn()
            val previous = boxes.getOrNull(i - 1)
            val close = previous != null && previous.style == box.style && box.contextual && previous.contextual
            if (current.isNotEmpty()) y += if (close) 0f else box.before + (previous?.after ?: 0f)
            // A heading stays with the beginning of what it introduces.
            val company = if (box.keepNext) boxes.getOrNull(i + 1)?.let { it.before + (it.cuts.firstOrNull() ?: 0f) } ?: 0f else 0f
            if (current.isNotEmpty() && box.height + company > bottom - y && box.height + company <= bottom - top &&
                (box.keepNext || box.cuts.size <= 3)) turn()
            var from = 0f
            while (from < box.height - 0.01f) {
                val repeated = if (from > 0f) box.header else 0f
                val room = bottom - y - repeated
                val to = box.cuts.lastOrNull { it > from && it - from <= room + 0.5f }
                if (to == null && current.isNotEmpty()) { turn(); continue }
                if (repeated > 0f) { current += Slice(box, y, 0f, repeated); y += repeated }
                // Taller than a whole page and nowhere to break: let the page cut it.
                val end = to ?: minOf(box.height, from + maxOf(room, 20f))
                current += Slice(box, y, from, end)
                y += end - from
                from = end
                if (from < box.height - 0.01f) turn()
            }
        }
        if (current.isNotEmpty() || pages.isEmpty()) pages += current
        return pages
    }

    private fun stack(canvas: Canvas, boxes: List<Box>, from: Float) {
        var y = from
        boxes.forEach { box ->
            y += box.before
            box.draw(canvas, left, y, 0f, box.height)
            y += box.height + box.after
        }
    }

    private val bands = HashMap<String, DocxPackage.Part?>()

    private fun band(reference: String, kind: String): List<Box> {
        val source = bands.getOrPut("$reference$kind") {
            sections.asReversed().firstNotNullOfOrNull { s -> s.childrenNamed(reference).firstOrNull { it.attr("w:type") == kind } }
                ?.attr("r:id")?.let { word.document.rels[it] }?.let(word::part)
        } ?: return emptyList()
        val before = part
        part = source
        return try { boxes(source.xml.children, width, null) } finally { part = before }
    }

    private fun footnotes(): List<Box> {
        val source = word.footnotes ?: return emptyList()
        if (notes.isEmpty()) return emptyList()
        val byId = source.xml.childrenNamed("w:footnote").associateBy { it.attr("w:id") }
        part = source
        return notes.toList().flatMapIndexed { i, id ->
            val made = byId[id]?.let { boxes(it.children, width, null, notePrefix = "${i + 1} ") }.orEmpty()
            if (i == 0) made.firstOrNull()?.before = 18f
            made
        }.also { part = word.document }
    }

    // ---- blocks --------------------------------------------------------------

    private fun boxes(nodes: List<XmlNode>, width: Float, table: List<XmlNode>?, notePrefix: String? = null): List<Box> {
        val out = ArrayList<Box>()
        var breakNext = false
        var prefix = notePrefix
        fun walk(list: List<XmlNode>) {
            list.forEach { node ->
                when (node.name) {
                    "w:p" -> {
                        val made = paragraph(node, width, table, prefix)
                        prefix = null
                        if (breakNext) made.firstOrNull()?.pageBreak = true
                        breakNext = false
                        out += made
                        // A section ends with this paragraph; the next one starts on a new page unless it says not to.
                        if (node.path("w:pPr", "w:sectPr") != null) {
                            val following = sections.getOrNull(sections.indexOf(node.path("w:pPr", "w:sectPr")) + 1)
                            breakNext = following?.child("w:type")?.attr("w:val") != "continuous"
                        }
                    }
                    "w:tbl" -> table(node, width)?.let {
                        if (breakNext) it.pageBreak = true
                        breakNext = false
                        out += it
                    }
                    "w:sdt" -> node.child("w:sdtContent")?.let { walk(it.children) }
                    "w:ins", "w:moveTo", "w:customXml", "w:smartTag" -> walk(node.children)
                    "mc:AlternateContent" -> (node.child("mc:Choice") ?: node.child("mc:Fallback"))?.let { walk(it.children) }
                }
            }
        }
        walk(nodes)
        return out
    }

    /** One paragraph; page breaks inside it make several, and text boxes in it follow after it. */
    private fun paragraph(node: XmlNode, width: Float, table: List<XmlNode>?, prefix: String?): List<Box> {
        val direct = node.child("w:pPr")
        val styleId = direct?.child("w:pStyle")?.attr("w:val") ?: word.defaultParagraphStyle
        val chain = word.styleChain(styleId)
        val styled = Props(listOfNotNull(word.defaultParagraph) + table.orEmpty().mapNotNull { it.child("w:pPr") } + chain.mapNotNull { it.child("w:pPr") })
        val listNode = direct?.child("w:numPr") ?: styled.node("w:numPr")
        val listId = listNode?.child("w:numId")?.attr("w:val")?.toIntOrNull()?.takeIf { it != 0 }
            ?: styled.node("w:numPr")?.takeIf { direct?.child("w:numPr")?.child("w:numId") == null }?.child("w:numId")?.attr("w:val")?.toIntOrNull()
        val list = listId?.let(word::list)
        val depth = (listNode?.child("w:ilvl")?.attr("w:val")?.toIntOrNull()
            ?: styled.node("w:numPr")?.child("w:ilvl")?.attr("w:val")?.toIntOrNull() ?: 0).coerceIn(0, 8)
        val level = list?.second?.get(depth)
        // A list level sets the indent unless the paragraph itself does.
        val props = Props((styled + listOf(level?.node?.child("w:pPr"), direct)).layers)
        val base = Props(listOfNotNull(word.defaultRun) + table.orEmpty().mapNotNull { it.child("w:rPr") } + chain.mapNotNull { it.child("w:rPr") })

        val text = SpannableStringBuilder()
        val builder = Runs(text, base, width)
        if (prefix != null) builder.plain(prefix)
        builder.walk(node.children)
        builder.finish()

        val indentLeft = props.points("w:ind", "w:left", "w:start") ?: 0f
        val indentRight = props.points("w:ind", "w:right", "w:end") ?: 0f
        val hanging = props.points("w:ind", "w:hanging")
        val first = if (hanging != null && hanging != 0f) -hanging else props.points("w:ind", "w:firstLine") ?: 0f
        val inner = (width - indentLeft.coerceAtLeast(0f) - indentRight.coerceAtLeast(0f)).coerceAtLeast(24f)

        val size = fontSize(base)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG)
        span(base).apply(paint)

        var marker: String? = null
        var markerPaint: TextPaint? = null
        var markerWidth = 0f
        if (level != null && list != null && (text.isNotEmpty() || builder.breaks.isNotEmpty())) {
            val counts = counters.getOrPut(list.first) { IntArray(9) { Int.MIN_VALUE } }
            counts[depth] = if (counts[depth] == Int.MIN_VALUE) level.start else counts[depth] + 1
            for (deeper in depth + 1..8) counts[deeper] = Int.MIN_VALUE
            val rPr = level.node.child("w:rPr")
            marker = if (level.format == "bullet") ListMarker.bullet(level.text, rPr?.child("w:rFonts")?.attr("w:ascii"))
            else Regex("%(\\d)").replace(level.text) { m ->
                val at = m.groupValues[1].toInt() - 1
                val source = list.second[at] ?: level
                ListMarker.number(counts[at].takeIf { it != Int.MIN_VALUE } ?: source.start, source.format)
            }
            markerPaint = TextPaint(paint)
            val own = Props(base.layers + listOfNotNull(node.path("w:pPr", "w:rPr"), rPr?.takeIf { level.format != "bullet" }))
            span(own).apply(markerPaint)
            markerWidth = markerPaint.measureText(marker) + 4f
        }

        val lineRule = props.attr("w:spacing", "w:lineRule") ?: "auto"
        val line = props.attr("w:spacing", "w:line")?.toFloatOrNull()
        val metrics = paint.fontMetrics
        val natural = metrics.descent - metrics.ascent
        val multiple = if (line != null && lineRule == "auto") (line / 240f).coerceIn(0.5f, 5f) else 1f
        val extra = if (line == null || lineRule == "auto") 0f else {
            val wanted = line / 20f
            if (lineRule == "exact") wanted - natural else (wanted - natural).coerceAtLeast(0f)
        }

        val align = when (props.attr("w:jc")) {
            "center" -> Layout.Alignment.ALIGN_CENTER
            "right", "end" -> Layout.Alignment.ALIGN_OPPOSITE
            else -> Layout.Alignment.ALIGN_NORMAL
        }
        val firstLine = if (marker != null) maxOf(0f, markerWidth + first) else maxOf(0f, first)
        val rest = if (marker == null && first < 0f) -first else 0f
        val start = (indentLeft.coerceAtLeast(0f) - rest).coerceAtLeast(0f)
        tabs(props, text, paint, inner + rest, start)
        val stops = tabStops(props, start)

        val after = props.points("w:spacing", "w:after") ?: 0f
        val before = props.points("w:spacing", "w:before") ?: 0f
        val fill = props.attr("w:shd", "w:fill")?.takeIf { it != "auto" }?.let(PptxColors::hex)
        val edges = props.node("w:pBdr")?.let(::edges).orEmpty()

        val out = ArrayList<Box>()
        val ends = builder.breaks + text.length
        var from = 0
        ends.forEachIndexed { i, end ->
            val piece = SpannableStringBuilder(text.subSequence(from, end))
            from = end
            // Nothing but the break itself: the page turns without leaving an empty line behind.
            if (piece.isEmpty() && ends.size > 1 && i < ends.lastIndex && i == 0) return@forEachIndexed
            if (piece.isEmpty()) piece.append("\u200B").setSpan(span(Props(base.layers + listOfNotNull(node.path("w:pPr", "w:rPr")))), 0, 1, SPAN)
            if (i == 0 && firstLine > 0f || rest > 0f) piece.setSpan(
                LeadingMarginSpan.Standard(if (i == 0) firstLine.toInt() else rest.toInt(), rest.toInt()), 0, piece.length, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
            stops.forEach { piece.setSpan(TabStopSpan.Standard(it), 0, piece.length, Spanned.SPAN_INCLUSIVE_INCLUSIVE) }
            val layout = StaticLayout.Builder.obtain(piece, 0, piece.length, paint, (inner + rest).toInt())
                .setAlignment(align).setIncludePad(false).setLineSpacing(extra, multiple)
                .setBreakStrategy(LineBreaker.BREAK_STRATEGY_SIMPLE)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
                .apply { if (Build.VERSION.SDK_INT >= 26 && props.attr("w:jc") in setOf("both", "distribute")) setJustificationMode(LineBreaker.JUSTIFICATION_MODE_INTER_WORD) }
                .build()
            out += ParagraphBox(
                layout, start, inner + rest, marker.takeIf { i == 0 }, start + first.coerceAtMost(0f), markerPaint,
                fill, edges, if (i == 0) builder.floating else emptyList(),
            ).also {
                it.before = if (i == 0) before else 0f
                it.after = if (i == ends.lastIndex) after else 0f
                it.pageBreak = i > 0 || props.on("w:pageBreakBefore")
                it.keepNext = props.on("w:keepNext")
                it.style = styleId
                it.contextual = props.on("w:contextualSpacing")
            }
        }
        // The break was the whole paragraph: hand it to whatever comes next.
        if (ends.size > 1 && out.size == 1 && text.isEmpty()) out[0].pageBreak = true
        builder.asides.forEach { out += boxes(it, width, null) }
        return out
    }

    private fun fontSize(props: Props) = (props.attr("w:sz")?.toFloatOrNull()?.div(2f) ?: 10f).coerceIn(1f, 400f)

    private fun span(props: Props): RunSpan {
        val fonts = props.attr("w:rFonts", "w:ascii")
        val theme = props.attr("w:rFonts", "w:asciiTheme")
        // Whichever was said last counts; a theme font and a named font can come from different styles.
        val named = props.layers.indexOfLast { it.child("w:rFonts")?.attr("w:ascii") != null }
        val themed = props.layers.indexOfLast { it.child("w:rFonts")?.attr("w:asciiTheme") != null }
        val font = if (themed >= named && theme != null) word.themeFont(theme) ?: fonts else fonts
        val vertical = props.attr("w:vertAlign")
        val raised = vertical == "superscript" || vertical == "subscript"
        val size = fontSize(props) * (if (raised) 0.66f else 1f)
        val color = props.attr("w:color")?.takeIf { it != "auto" }?.let(PptxColors::hex)
            ?: if (dark(props.attr("w:shd", "w:fill"))) Color.WHITE else Color.BLACK
        return RunSpan(
            size = size, face = Face.of(font, props.on("w:b"), props.on("w:i")), color = color,
            underline = props.attr("w:u")?.let { it != "none" } ?: false,
            strike = props.on("w:strike") || props.on("w:dstrike"),
            spacing = props.attr("w:spacing")?.toFloatOrNull()?.div(20f) ?: 0f,
            shift = when (vertical) {
                "superscript" -> -size * 0.5f
                "subscript" -> size * 0.2f
                else -> -(props.attr("w:position")?.toFloatOrNull()?.div(2f) ?: 0f)
            },
        )
    }

    private fun dark(fill: String?): Boolean {
        val color = fill?.takeIf { it != "auto" }?.let(PptxColors::hex) ?: return false
        return androidx.core.graphics.ColorUtils.calculateLuminance(color) < 0.2
    }

    private fun tabStops(props: Props, start: Float): List<Int> {
        val own = props.layers.flatMap { it.child("w:tabs")?.childrenNamed("w:tab").orEmpty() }
            .filter { it.attr("w:val") !in setOf("clear", "right", "center", "end") }
            .mapNotNull { it.attr("w:pos")?.toFloatOrNull()?.div(20f)?.minus(start)?.toInt() }.filter { it > 0 }
        val last = own.maxOrNull() ?: 0
        return own + (1..40).map { (it * 36f - start % 36f).toInt() }.filter { it > last }
    }

    /** Right and centre tab stops, which Android has no notion of: headers and tables of contents use them. */
    private fun tabs(props: Props, text: SpannableStringBuilder, paint: TextPaint, width: Float, start: Float) {
        val special = props.layers.flatMap { it.child("w:tabs")?.childrenNamed("w:tab").orEmpty() }
            .filter { it.attr("w:val") != "clear" }.distinctBy { it.attr("w:pos") }
            .sortedBy { it.attr("w:pos")?.toFloatOrNull() ?: 0f }
        if (special.none { it.attr("w:val") in setOf("right", "center", "end") }) return
        var at = 0
        var used = 0f
        special.forEach { stop ->
            val tab = text.indexOf('\t', at)
            if (tab < 0) return
            val kind = stop.attr("w:val")
            val position = ((stop.attr("w:pos")?.toFloatOrNull() ?: 0f) / 20f - start).coerceAtMost(width)
            val lead = Layout.getDesiredWidth(text, at, tab, paint)
            if (kind == "right" || kind == "end" || kind == "center") {
                val next = text.indexOf('\t', tab + 1).let { if (it < 0) text.length else it }
                val following = Layout.getDesiredWidth(text, tab + 1, next, paint)
                val gap = position - used - lead - if (kind == "center") following / 2 else following + 1f
                if (gap > 0f) {
                    text.setSpan(AlignedTabSpan(gap, stop.attr("w:leader") == "dot"), tab, tab + 1, SPAN)
                    used += lead + gap
                }
            } else used = position
            at = tab + 1
        }
    }

    private fun edges(node: XmlNode): Map<String, Edge> = node.children.mapNotNull { side ->
        edge(side)?.let { side.name.removePrefix("w:").let { n -> when (n) { "start" -> "left"; "end" -> "right"; else -> n } } to it }
    }.toMap()

    private fun edge(node: XmlNode?): Edge? {
        val kind = node?.attr("w:val") ?: return null
        if (kind == "nil" || kind == "none") return null
        val color = node.attr("w:color")?.takeIf { it != "auto" }?.let(PptxColors::hex) ?: Color.BLACK
        return Edge(((node.attr("w:sz")?.toFloatOrNull() ?: 4f) / 8f).coerceIn(0.4f, 6f), color)
    }

    // ---- tables --------------------------------------------------------------

    private fun table(node: XmlNode, width: Float): Box? {
        val properties = node.child("w:tblPr")
        val chain = word.styleChain(properties?.child("w:tblStyle")?.attr("w:val") ?: word.defaultTableStyle)
        val tableProps = Props(chain.mapNotNull { it.child("w:tblPr") } + listOfNotNull(properties))
        fun conditional(type: String) = chain.flatMap { it.childrenNamed("w:tblStylePr") }.filter { it.attr("w:type") == type }
        val borders = tableProps.node("w:tblBorders")?.let(::edges).orEmpty()
        val look = properties?.child("w:tblLook")
        val firstRow = look?.attr("w:firstRow")?.let { it == "1" }
            ?: look?.attr("w:val")?.toIntOrNull(16)?.let { it and 0x20 != 0 } ?: false
        val banded = look?.attr("w:noHBand")?.let { it == "0" } ?: look?.attr("w:val")?.toIntOrNull(16)?.let { it and 0x200 == 0 } ?: false

        val rows = ArrayList<XmlNode>()
        fun collect(parent: XmlNode) {
            parent.children.forEach { c ->
                when (c.name) { "w:tr" -> rows += c; "w:sdt" -> c.child("w:sdtContent")?.let(::collect); "w:ins" -> collect(c) }
            }
        }
        collect(node)
        fun cells(row: XmlNode): List<XmlNode> = row.children.flatMap { c ->
            when (c.name) { "w:tc" -> listOf(c); "w:sdt" -> c.child("w:sdtContent")?.childrenNamed("w:tc").orEmpty(); else -> emptyList() }
        }
        fun spanOf(cell: XmlNode) = cell.path("w:tcPr", "w:gridSpan")?.attr("w:val")?.toIntOrNull()?.coerceIn(1, 64) ?: 1
        val columns = rows.maxOfOrNull { row -> cells(row).sumOf(::spanOf) }?.takeIf { it > 0 } ?: return null
        var grid = node.child("w:tblGrid")?.childrenNamed("w:gridCol")?.map { (it.attr("w:w")?.toFloatOrNull() ?: 0f) / 20f }.orEmpty()
        if (grid.size < columns || grid.sum() < 12f) {
            val asked = FloatArray(columns)
            rows.forEach { row ->
                var at = 0
                cells(row).forEach { cell ->
                    val w = cell.path("w:tcPr", "w:tcW")?.takeIf { it.attr("w:type") == "dxa" }?.attr("w:w")?.toFloatOrNull()?.div(20f) ?: 0f
                    if (spanOf(cell) == 1 && at < columns) asked[at] = maxOf(asked[at], w)
                    at += spanOf(cell)
                }
            }
            grid = if (asked.all { it > 0f }) asked.toList() else List(columns) { width / columns }
        }
        val total = grid.sum()
        val percent = tableProps.node("w:tblW")?.takeIf { it.attr("w:type") == "pct" }?.attr("w:w")?.removeSuffix("%")?.toFloatOrNull()
            ?.let { if (it > 100f) it / 5000f else it / 100f }
        val indent = tableProps.points("w:tblInd", "w:w") ?: 0f
        val wanted = if (percent != null && percent > 0f) width * percent.coerceAtMost(1f) else total
        val scale = minOf(wanted, width - indent.coerceAtLeast(0f)) / total
        val x = FloatArray(grid.size + 1).also { a -> grid.forEachIndexed { i, w -> a[i + 1] = a[i] + w * scale } }

        val padding = Props(chain.mapNotNull { it.path("w:tblPr", "w:tblCellMar") } + listOfNotNull(properties?.child("w:tblCellMar")))
        val made = rows.mapIndexed { r, row ->
            var at = 0
            val head = firstRow && r == 0
            val style = when {
                head -> conditional("firstRow")
                banded && (r - if (firstRow) 1 else 0) % 2 == 0 -> conditional("band1Horz")
                banded -> conditional("band2Horz")
                else -> emptyList()
            }
            val header = row.path("w:trPr", "w:tblHeader") != null
            val list = cells(row).map { cell ->
                val span = spanOf(cell)
                val l = x[at.coerceAtMost(grid.size)]
                val right = x[(at + span).coerceAtMost(grid.size)]
                val tc = cell.child("w:tcPr")
                val merge = tc?.child("w:vMerge")
                val continues = merge != null && merge.attr("w:val") != "restart"
                // The cell above draws its bottom edge only when it is not merged with this one.
                val below = rows.getOrNull(r + 1)?.let { next ->
                    var c = 0
                    cells(next).firstOrNull { n -> (c == at).also { c += spanOf(n) } }?.path("w:tcPr", "w:vMerge")
                }
                val merged = below != null && below.attr("w:val") != "restart"
                val own = (style.mapNotNull { it.path("w:tcPr", "w:tcBorders") } + listOfNotNull(tc?.child("w:tcBorders"))).map(::edges)
                fun side(name: String, inside: String, outer: Boolean): Edge? {
                    val direct = tc?.child("w:tcBorders")?.child("w:$name")
                    if (direct != null) return edge(direct)
                    return own.lastOrNull { name in it }?.get(name) ?: borders[if (outer) name else inside]
                }
                val sides = buildMap {
                    side("top", "insideH", r == 0)?.let { put("top", it) }
                    if (!merged) side("bottom", "insideH", r == rows.lastIndex)?.let { put("bottom", it) }
                    side("left", "insideV", at == 0)?.let { put("left", it) }
                    side("right", "insideV", at + span >= columns)?.let { put("right", it) }
                }
                val fill = (tc?.child("w:shd") ?: style.lastOrNull { it.path("w:tcPr", "w:shd") != null }?.path("w:tcPr", "w:shd"))
                    ?.attr("w:fill")?.takeIf { it != "auto" }?.let(PptxColors::hex)
                val margins = Props(padding.layers + listOfNotNull(tc?.child("w:tcMar")))
                val pl = margins.points("w:left", "w:w") ?: margins.points("w:start", "w:w") ?: 5.4f
                val pr = margins.points("w:right", "w:w") ?: margins.points("w:end", "w:w") ?: 5.4f
                at += span
                val content = if (continues) emptyList() else
                    boxes(cell.children, (right - l - pl - pr).coerceAtLeast(12f), chain + style).onEach { it.pageBreak = false }
                TableCell(l, right - l, content, fill, sides, pl, margins.points("w:top", "w:w") ?: 0f,
                    margins.points("w:bottom", "w:w") ?: 0f, tc?.child("w:vAlign")?.attr("w:val"), continues)
            }
            TableRow(list, row.path("w:trPr", "w:trHeight")?.attr("w:val")?.toFloatOrNull()?.div(20f) ?: 0f, header)
        }
        val offset = when (tableProps.attr("w:jc")) {
            "center" -> (width - x.last()) / 2
            "right", "end" -> width - x.last()
            else -> indent
        }
        return TableBox(made, offset)
    }

    // ---- runs ----------------------------------------------------------------

    private inner class Runs(private val out: SpannableStringBuilder, private val base: Props, private val width: Float) {
        /** Offsets at which the page is broken by hand. */
        val breaks = ArrayList<Int>()
        val floating = ArrayList<Floating>()
        val asides = ArrayList<List<XmlNode>>()
        private var field: StringBuilder? = null
        private var result = false
        private var replaced = false

        fun plain(text: String) = append(text, base)

        fun walk(nodes: List<XmlNode>) {
            nodes.forEach { node ->
                when (node.name) {
                    "w:r" -> run(node)
                    "w:hyperlink", "w:ins", "w:moveTo", "w:smartTag", "w:customXml", "w:dir", "w:bdo" -> walk(node.children)
                    "w:fldSimple" -> if (!substitute(node.attr("w:instr").orEmpty(), base)) walk(node.children)
                    "w:sdt" -> node.child("w:sdtContent")?.let { walk(it.children) }
                    "m:oMath", "m:oMathPara" -> append(node.descendants("m:t").joinToString("") { it.text }, base)
                }
            }
        }

        private fun substitute(instruction: String, props: Props): Boolean {
            val value = when (instruction.trim().substringBefore(' ').uppercase()) {
                "PAGE" -> pageNumber
                "NUMPAGES", "SECTIONPAGES" -> pageTotal
                else -> return false
            }
            append(value.toString(), props)
            return true
        }

        private fun run(node: XmlNode) {
            val direct = node.child("w:rPr")
            val props = base + (word.styleChain(direct?.child("w:rStyle")?.attr("w:val")).map { it.child("w:rPr") } + direct)
            if (props.on("w:vanish")) return
            node.children.forEach { child ->
                when (child.name) {
                    "w:fldChar" -> when (child.attr("w:fldCharType")) {
                        "begin" -> { field = StringBuilder(); result = false; replaced = false }
                        "separate" -> { result = true; replaced = field?.let { substitute(it.toString(), props) } ?: false }
                        "end" -> { if (!result) field?.let { substitute(it.toString(), props) }; field = null; result = false; replaced = false }
                    }
                    "w:instrText" -> if (!result) field?.append(child.text)
                    "w:t" -> if (!replaced) append(if (props.on("w:caps") || props.on("w:smallCaps")) child.text.uppercase() else child.text, props)
                    "w:tab", "w:ptab" -> append("\t", props)
                    "w:br", "w:cr" -> if (child.attr("w:type") == "page") breaks += out.length
                        else if (child.attr("w:type") != "column") append("\n", props)
                    "w:noBreakHyphen" -> append("\u2011", props)
                    "w:sym" -> append(ListMarker.bullet(child.attr("w:char")?.toIntOrNull(16)?.toChar()?.toString().orEmpty(), child.attr("w:font")), props)
                    "w:footnoteReference" -> child.attr("w:id")?.let { id ->
                        notes += id
                        append(notes.size.toString(), props + listOf(XmlNode("w:rPr", emptyMap()).also {
                            it.children += XmlNode("w:vertAlign", mapOf("w:val" to "superscript"))
                        }))
                    }
                    "w:drawing" -> drawing(child)
                    "w:pict", "w:object" -> legacy(child)
                    "mc:AlternateContent" -> {
                        val chosen = child.child("mc:Choice") ?: child.child("mc:Fallback")
                        chosen?.children?.forEach { if (it.name == "w:drawing") drawing(it) else if (it.name == "w:pict") legacy(it) }
                    }
                }
            }
        }

        private fun drawing(node: XmlNode) {
            node.descendants("w:txbxContent").firstOrNull()?.let { asides += it.children }
            val holder = node.child("wp:inline") ?: node.child("wp:anchor") ?: return
            val blip = holder.descendants("a:blip").firstOrNull() ?: return
            val w = (holder.child("wp:extent")?.attr("cx")?.toFloatOrNull() ?: 0f) / EMU
            val h = (holder.child("wp:extent")?.attr("cy")?.toFloatOrNull() ?: 0f) / EMU
            if (w < 1f || h < 1f) return
            val picture = word.image(part, blip.attr("r:embed"), w, h)
            val free = holder.name == "wp:anchor" && holder.child("wp:wrapNone") != null
            if (!free) { inline(picture, w, h); return }
            fun place(axis: String, size: Float, page: Float, margin: Float, room: Float): Pair<Float?, Float> {
                val at = holder.child(axis)
                val from = at?.attr("relativeFrom")
                val offset = at?.child("wp:posOffset")?.text?.trim()?.toFloatOrNull()?.div(EMU)
                val align = at?.child("wp:align")?.text?.trim()
                val fixed = from == "page" || from == "margin" || align != null
                val origin = if (from == "page") 0f else margin
                val space = if (from == "page") page else room
                val x = offset ?: when (align) { "center" -> (space - size) / 2; "right", "bottom", "outside" -> space - size; else -> 0f }
                return if (fixed) origin + x to 0f else null to x
            }
            val (fx, dx) = place("wp:positionH", w, pageWidth, left, width)
            val (fy, dy) = place("wp:positionV", h, pageHeight, marginTop, pageHeight - marginTop - marginBottom)
            floating += Floating(picture, w, h, fx, fy, dx, dy)
        }

        private fun legacy(node: XmlNode) {
            node.descendants("w:txbxContent").firstOrNull()?.let { asides += it.children }
            val id = node.descendants("v:imagedata").firstOrNull()?.attr("r:id") ?: return
            val style = node.descendants("v:shape").firstOrNull()?.attr("style").orEmpty()
            fun size(name: String) = Regex("(?:^|;)\\s*$name:\\s*([0-9.]+)(pt|in|cm|mm|px)?").find(style)?.let { m ->
                m.groupValues[1].toFloat() * when (m.groupValues[2]) { "in" -> 72f; "cm" -> 28.35f; "mm" -> 2.835f; "px" -> 0.75f; else -> 1f }
            }
            val w = size("width") ?: return
            val h = size("height") ?: return
            inline(word.image(part, id, w, h), w, h)
        }

        private fun inline(picture: android.graphics.Bitmap?, w: Float, h: Float) {
            val fit = minOf(1f, width / w, (pageHeight - marginTop - marginBottom - 24f) / h)
            val at = out.length
            out.append("\uFFFC")
            out.setSpan(PictureSpan(picture, w * fit, h * fit), at, out.length, SPAN)
        }

        private fun append(text: String, props: Props) {
            if (text.isEmpty()) return
            val at = out.length
            out.append(text)
            out.setSpan(span(props), at, out.length, SPAN)
            (highlightColor(props.attr("w:highlight")) ?: props.attr("w:shd", "w:fill")?.takeIf { it != "auto" }?.let(PptxColors::hex))
                ?.let { out.setSpan(BackgroundColorSpan(it), at, out.length, SPAN) }
        }

        /** A manual line break at the very end of a paragraph does not add an empty line. */
        fun finish() { if (out.isNotEmpty() && out.last() == '\n') out.delete(out.length - 1, out.length) }
    }

    private companion object {
        const val SPAN = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        const val EMU = 12_700f
    }
}
