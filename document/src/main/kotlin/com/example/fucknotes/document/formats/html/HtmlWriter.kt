package com.example.fucknotes.document.formats.html

import com.example.fucknotes.document.Align
import com.example.fucknotes.document.Block
import com.example.fucknotes.document.BuiltInStyles
import com.example.fucknotes.document.Caps
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ContentsBlock
import com.example.fucknotes.document.DividerBlock
import com.example.fucknotes.document.Field
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.ImageWrap
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.PageBreakBlock
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.Script
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.Underline
import com.example.fucknotes.document.VerticalAlign
import com.example.fucknotes.document.baseChar
import com.example.fucknotes.document.formats.FontNames
import com.example.fucknotes.document.formats.ListCounter
import com.example.fucknotes.document.formats.PictureInfo
import com.example.fucknotes.document.formats.docx.hex
import com.example.fucknotes.document.formats.escape
import com.example.fucknotes.document.formats.runs
import com.example.fucknotes.document.formats.shownMarker
import com.example.fucknotes.document.code.sameCode
import com.example.fucknotes.document.resolved
import java.util.Base64

/**
 * Writes HTML that survives being pasted: mail and word processors drop style sheets, so every
 * element carries its own look.
 */
internal class HtmlWriter(private val document: RichDocument, private val media: (String) -> ByteArray?) {
    private val out = StringBuilder()
    private val counter = ListCounter()
    private val notes = ArrayList<String>()
    private val places = HashSet<String>()

    fun write(): String {
        document.blocks.forEach(::places)
        out.append("<!DOCTYPE html>\n<html><head><meta charset=\"utf-8\"></head>\n<body>\n")
        blocks(document.blocks)
        notes()
        return out.append("</body></html>\n").toString()
    }

    private fun places(block: Block) {
        fun add(p: Paragraph) { for (span in p.spans) span.format.link?.takeIf { it.startsWith("#") }?.let { places += it.substring(1) } }
        when (block) {
            is Paragraph -> add(block)
            is TableBlock -> block.rows.forEach { row -> row.cells.forEach { it.blocks.forEach(::add) } }
            else -> Unit
        }
    }

    private fun anchor(id: String): String = if (id in places) " id=\"${escape(id)}\"" else ""

    private fun blocks(blocks: List<Block>) {
        val lists = OpenLists()
        /** The first block behind one of code that is written. */
        var next = 0
        blocks.forEachIndexed { i, block ->
            if (i < next) return@forEachIndexed
            if (block is Paragraph && block.format.list != null) { lists.item(block); return@forEachIndexed }
            lists.close()
            when (block) {
                is Paragraph -> {
                    val code = listing(blocks, i)
                    if (code.isEmpty()) paragraph(block) else { listing(code); next = i + code.size }
                }
                is ImageBlock -> picture(block)
                is TableBlock -> table(block)
                is DividerBlock -> out.append("<hr${anchor(block.id)} style=\"border:none;border-top:${points(block.thickness)} solid #${hex(block.color)};margin:6pt 0\">\n")
                is PageBreakBlock -> out.append("<div style=\"page-break-after:always\"></div>\n")
                is ContentsBlock -> contents(block)
            }
        }
        lists.close()
    }

    // Paragraphs

    private fun tag(style: String): String = when {
        style.startsWith("Heading ") && document.style(style).outline in 1..6 -> "h${document.style(style).outline}"
        style == "Quote" -> "blockquote"
        else -> "p"
    }

    private fun paragraph(p: Paragraph) {
        val name = p.format.style
        val tag = tag(name)
        out.append("<$tag${anchor(p.id)}")
        if (name != BuiltInStyles.NORMAL && tag == "p") out.append(" data-style=\"${escape(name)}\"")
        if (name == BuiltInStyles.CODE) out.append(language(p))
        out.append(" style=\"").append(look(p, item = false)).append("\">")
        text(p)
        out.append("</$tag>\n")
    }

    /**
     * The block of code beginning at [from], if `<pre>` can hold it: editors that know code take only
     * that for a block. Lines with a format or a name of their own are written like other paragraphs.
     */
    private fun listing(blocks: List<Block>, from: Int): List<Paragraph> {
        val first = blocks[from]
        val lines = blocks.subList(from, blocks.size).takeWhile { sameCode(first, it) }.map { it as Paragraph }
        val plain = ParagraphFormat(BuiltInStyles.CODE, code = lines.firstOrNull()?.format?.code)
        return if (lines.all { it.format == plain && '\n' !in it.text && it.id !in places }) lines else emptyList()
    }

    private fun listing(lines: List<Paragraph>) {
        val format = document.resolved(lines[0])
        out.append("<pre data-style=\"${BuiltInStyles.CODE}\"").append(language(lines[0]))
        out.append(" style=\"margin:0 0 10pt;padding:10pt 14pt;border-radius:6pt;white-space:pre-wrap;line-height:${number((format.lineSpacing ?: 1f) * 1.2f)}")
        format.shading?.takeIf { it != 0 }?.let { out.append(";background-color:#${hex(it)}") }
        out.append(';').append(css(document.baseChar(lines[0]))).append("\"><code style=\"font-family:inherit\">")
        // A reader drops a line end right behind the tag, and one that ends the last line.
        if (lines.first().text.isEmpty()) out.append('\n')
        listed = true
        lines.forEachIndexed { i, line ->
            if (i > 0) out.append('\n')
            if (line.text.isNotEmpty()) text(line)
        }
        listed = false
        if (lines.last().text.isEmpty()) out.append('\n')
        out.append("</code></pre>\n")
    }

    /** Inside `<pre>`, where spaces and tabs stay as they are. */
    private var listed = false

    private fun language(p: Paragraph) = p.format.code?.let { " data-code=\"${escape(it)}\"" }.orEmpty()

    private fun look(p: Paragraph, item: Boolean): String = buildString {
        val format = document.resolved(p)
        fun side(value: Float?) = points(value ?: 0f)
        append("margin:${side(format.spaceBefore)} ${side(format.indentEnd)} ${side(format.spaceAfter)} ${if (item) "0" else side(format.indentStart)}")
        if (!item && (format.firstLine ?: 0f) != 0f) append(";text-indent:${points(format.firstLine!!)}")
        // Browsers count lines by the font size, documents by the font's own line, a fifth more.
        append(";line-height:${number((format.lineSpacing ?: 1f) * 1.2f)}")
        append(";text-align:").append(when (format.align ?: Align.START) { Align.START -> "left"; Align.CENTER -> "center"; Align.END -> "right"; Align.JUSTIFY -> "justify" })
        format.shading?.takeIf { it != 0 }?.let { append(";background-color:#${hex(it)}") }
        format.border?.takeIf { it.width > 0f }?.let { b ->
            val line = "${points(b.width)} solid #${hex(b.color)}"
            if (b.top) append(";border-top:$line")
            if (b.end) append(";border-right:$line")
            if (b.bottom) append(";border-bottom:$line")
            if (b.start) append(";border-left:$line")
        }
        if (format.pageBreakBefore == true) append(";page-break-before:always")
        val base = document.baseChar(p)
        append(';').append(css(base))
        if (base.bold != true) append(";font-weight:normal")
        if (base.italic != true) append(";font-style:normal")
    }

    private fun css(format: CharFormat): String = buildList {
        format.font?.let { add("font-family:'${escape(FontNames.outside(it).replace("'", ""))}',${FontNames.generic(it)}") }
        format.size?.let { add("font-size:${points(it)}") }
        format.color?.let { add("color:#${hex(it)}") }
        format.bold?.let { add("font-weight:${if (it) "bold" else "normal"}") }
        format.italic?.let { add("font-style:${if (it) "italic" else "normal"}") }
        format.highlight?.let { add("background-color:${if (it == 0) "transparent" else "#${hex(it)}"}") }
        format.letterSpacing?.let { add("letter-spacing:${points(it)}") }
        format.caps?.let { add(when (it) { Caps.ALL -> "text-transform:uppercase"; Caps.SMALL -> "font-variant:small-caps"; Caps.NONE -> "text-transform:none;font-variant:normal" }) }
        val line = when (format.underline) {
            null, Underline.NONE, Underline.SINGLE -> null
            Underline.DOUBLE -> "double"; Underline.DOTTED -> "dotted"; Underline.DASHED -> "dashed"; Underline.WAVY -> "wavy"
        }
        line?.let { add("text-decoration:underline;text-decoration-style:$it") }
    }.joinToString(";")

    private fun text(p: Paragraph) {
        if (p.text.isEmpty()) { out.append("<br>"); return }
        var link: String? = null
        var first = true
        val length = p.text.length
        var at = 0
        p.runs { run, format ->
            val address = format.link?.takeIf { it.isNotBlank() }
            if (address != link) {
                if (link != null) out.append("</a>")
                if (address != null) out.append("<a href=\"${escape(address)}\">")
                link = address
            }
            at += run.length
            run(run, format, first, at == length)
            first = false
        }
        if (link != null) out.append("</a>")
    }

    private fun run(text: String, format: CharFormat, first: Boolean, last: Boolean) {
        // Tags for what has one: every program knows those. The rest is inline style.
        val tags = ArrayList<String>()
        if (format.bold == true) tags += "b"
        if (format.italic == true) tags += "i"
        if (format.underline == Underline.SINGLE) tags += "u"
        if (format.strike == true) tags += "s"
        if (format.script == Script.SUPER) tags += "sup"
        if (format.script == Script.SUB) tags += "sub"
        val style = css(format.copy(bold = format.bold.takeIf { it == false }, italic = format.italic.takeIf { it == false }))
        if (style.isNotEmpty()) out.append("<span style=\"").append(style).append("\">")
        tags.forEach { out.append('<').append(it).append('>') }
        when {
            format.equation != null -> out.append("<span class=\"math\" data-latex=\"${escape(format.equation)}\">\\(${escape(format.equation)}\\)</span>")
            format.field != null -> out.append("<span data-field=\"${format.field.name}\">${field(format.field)}</span>")
            else -> {
                characters(text.replace(CharFormat.OBJECT.toString(), ""), first, last)
                format.footnote?.let { id ->
                    notes += id
                    out.append("<sup><a id=\"fnref-${notes.size}\" href=\"#fn-${notes.size}\">${notes.size}</a></sup>")
                }
            }
        }
        tags.asReversed().forEach { out.append("</").append(it).append('>') }
        if (style.isNotEmpty()) out.append("</span>")
    }

    private fun field(field: Field): String = if (field != Field.DATE) "" else
        java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy"))

    /** Spaces that a page would fold into one are written hard. */
    private fun characters(text: String, first: Boolean, last: Boolean) {
        if (listed) { out.append(escape(text)); return }
        val plain = StringBuilder()
        fun flush() { out.append(escape(plain)); plain.setLength(0) }
        for (i in text.indices) {
            val c = text[i]
            when {
                c == '\n' -> { flush(); out.append("<br>"); if (last && i == text.lastIndex) out.append("<br>") }
                c == '\t' -> { flush(); out.append("<span style=\"white-space:pre\">&#9;</span>") }
                c == ' ' && (i == 0 && first || i > 0 && (text[i - 1] == ' ' || text[i - 1] == '\n') || last && i == text.lastIndex) -> { flush(); out.append("&nbsp;") }
                else -> plain.append(c)
            }
        }
        flush()
    }

    // Lists

    /** Lists open at this point, from the outside in. An item stays open for the lists inside it. */
    private inner class OpenLists {
        private val open = ArrayList<Pair<String, String>>()

        fun item(p: Paragraph) {
            val item = p.format.list!!
            val number = counter.next(item)
            val depth = item.level.coerceIn(0, ListCounter.LEVELS - 1) + 1
            val key = item.kind.name + item.listId + item.shownMarker
            while (open.size > depth || open.size == depth && open[open.lastIndex].second != key) closeOne()
            if (open.size == depth) out.append("</li>\n")
            while (open.size < depth) {
                if (open.isNotEmpty() && open.size < depth - 1 || open.isEmpty() && depth > 1) {
                    // A level without an item of its own: a list that starts indented.
                    out.append("<ul style=\"list-style-type:none;margin:0;padding-left:36pt\"><li style=\"list-style-type:none\">")
                    open += "ul" to ""
                    continue
                }
                val tag = if (item.kind == ListKind.NUMBER) "ol" else "ul"
                val start = number[depth - 1]
                out.append("<$tag${if (tag == "ol" && start != 1) " start=\"$start\"" else ""}${data(item.kind, item.shownMarker)} style=\"list-style-type:${css(item.kind, item.shownMarker)};margin:0;padding-left:36pt\">\n")
                open += tag to key
            }
            out.append("<li${anchor(p.id)}")
            if (item.kind == ListKind.CHECK) out.append(" role=\"checkbox\" aria-checked=\"${item.checked}\"")
            if (p.format.style != BuiltInStyles.NORMAL) out.append(" data-style=\"${escape(p.format.style)}\"")
            out.append(" style=\"").append(look(p, item = true)).append("\">")
            if (item.kind == ListKind.CHECK) out.append("<span data-checkbox>${if (item.checked) '\u2611' else '\u2610'} </span>")
            text(p)
        }

        private fun closeOne() {
            out.append("</li>\n</").append(open.removeAt(open.lastIndex).first).append(">\n")
        }

        fun close() { while (open.isNotEmpty()) closeOne() }

        private fun data(kind: ListKind, marker: String) =
            if (kind == ListKind.CHECK) " data-list=\"check\"" else if (marker in setOf("dash", "arrow", "check", "1)", "1.1.")) " data-marker=\"$marker\"" else ""

        private fun css(kind: ListKind, marker: String): String = if (kind == ListKind.CHECK) "none" else when (marker) {
            "circle", "square" -> marker
            "dash" -> "'\u2013  '"
            "arrow" -> "'\u27A2  '"
            "check" -> "'\u2713  '"
            "a." -> "lower-alpha"
            "A." -> "upper-alpha"
            "i." -> "lower-roman"
            "I." -> "upper-roman"
            else -> if (kind == ListKind.NUMBER) "decimal" else "disc"
        }
    }

    // Everything else

    private fun picture(image: ImageBlock) {
        val align = when (image.align) { Align.CENTER -> "center"; Align.END -> "right"; else -> "left" }
        val floats = when (image.wrap) { ImageWrap.BLOCK -> ""; ImageWrap.SQUARE_START -> "float:left;margin:0 9pt 6pt 0"; ImageWrap.SQUARE_END -> "float:right;margin:0 0 6pt 9pt" }
        val source = media(image.sha256)?.let { bytes -> PictureInfo.of(bytes)?.let { "data:${it.contentType};base64,${Base64.getEncoder().encodeToString(bytes)}" } }
        val figure = image.wrap == ImageWrap.BLOCK
        if (figure) out.append("<p${anchor(image.id)} style=\"margin:0 0 8pt;text-align:$align\">")
        if (source == null) {
            out.append(escape("[${image.alt.ifBlank { "Picture" }}]"))
        } else {
            val style = ArrayList<String>()
            if (floats.isNotEmpty()) style += floats
            if (image.rotation != 0f) style += "transform:rotate(${number(image.rotation)}deg)"
            if (image.cornerRadius > 0f) style += "border-radius:${points(image.cornerRadius)}"
            if (image.borderWidth > 0f && image.borderColor != 0) style += "border:${points(image.borderWidth)} solid #${hex(image.borderColor)}"
            val wide = image.cropRight - image.cropLeft
            val high = image.cropBottom - image.cropTop
            val cropped = wide in 0.001f..0.9999f || high in 0.001f..0.9999f
            // The attributes are for mail programs that ignore the style.
            fun img(width: Float, height: Float, css: List<String>, more: String = "") = out.append("<img src=\"").append(source).append("\" alt=\"${escape(image.alt)}\"")
                .append(" width=\"${Math.round(width / 0.75f)}\" height=\"${Math.round(height / 0.75f)}\"$more style=\"")
                .append((listOf("width:${points(width)}", "height:${points(height)}") + css).joinToString(";")).append("\">")
            if (!cropped) {
                img(image.width, image.height, style)
            } else {
                out.append("<span style=\"display:inline-block;overflow:hidden;width:${points(image.width)};height:${points(image.height)}")
                style.forEach { out.append(';').append(it) }
                out.append("\">")
                val fullWidth = image.width / wide
                val fullHeight = image.height / high
                val data = " data-crop=\"${image.cropLeft} ${image.cropTop} ${image.cropRight} ${image.cropBottom}\" data-size=\"${image.width} ${image.height}\""
                img(fullWidth, fullHeight, listOf("max-width:none", "margin-left:${points(-fullWidth * image.cropLeft)}", "margin-top:${points(-fullHeight * image.cropTop)}"), data)
                out.append("</span>")
            }
        }
        if (figure) out.append("</p>\n")
        if (image.caption.isNotEmpty()) paragraph(Paragraph(id = "", text = image.caption, format = ParagraphFormat("Caption")))
    }

    /** Widths are there twice, as mail programs and word processors read the old attributes. */
    private fun table(table: TableBlock) {
        val line = if (table.borderWidth > 0f) "${points(table.borderWidth)} solid #${hex(table.borderColor)}" else "none"
        val margin = when (table.align) { Align.CENTER -> "0 auto 8pt"; Align.END -> "0 0 8pt auto"; else -> "0 0 8pt" }
        out.append("<table${anchor(table.id)} cellspacing=\"0\" width=\"${Math.round(table.columns.sum() / 0.75f)}\" style=\"border-collapse:collapse;border:$line;margin:$margin;width:${points(table.columns.sum())}\">\n<colgroup>")
        table.columns.forEach { out.append("<col width=\"${Math.round(it / 0.75f)}\" style=\"width:${points(it)}\">") }
        out.append("</colgroup>\n")
        val heads = table.rows.takeWhile { it.header }.size
        table.rows.forEachIndexed { r, row ->
            if (r == 0 && heads > 0) out.append("<thead>\n") else if (r == heads) out.append("<tbody>\n")
            out.append(if (row.height > 0f) "<tr style=\"height:${points(row.height)}\">" else "<tr>")
            val tag = if (row.header) "th" else "td"
            for (cell in row.cells) {
                out.append("<$tag")
                if (cell.columnSpan > 1) out.append(" colspan=\"${cell.columnSpan}\"")
                if (cell.rowSpan > 1) out.append(" rowspan=\"${cell.rowSpan}\"")
                out.append(" style=\"border:$line;padding:0 ${points(table.cellPadding)};vertical-align:")
                    .append(when (cell.vertical) { VerticalAlign.TOP -> "top"; VerticalAlign.MIDDLE -> "middle"; VerticalAlign.BOTTOM -> "bottom" })
                cell.shading?.takeIf { it != 0 }?.let { out.append(";background-color:#${hex(it)}") }
                if (row.header) out.append(";font-weight:normal;text-align:left")
                out.append("\">")
                blocks(cell.blocks)
                out.append("</$tag>")
            }
            out.append("</tr>\n")
            if (r == heads - 1) out.append("</thead>\n")
        }
        if (table.rows.size > heads) out.append("</tbody>\n")
        out.append("</table>\n")
    }

    private fun contents(block: ContentsBlock) {
        out.append("<div data-contents=\"${escape(block.title)}\" data-depth=\"${block.maxLevel}\" style=\"${css(document.style("Normal").char)}\">\n")
        if (block.title.isNotEmpty()) out.append("<p style=\"font-size:20pt;margin:18pt 0 4pt\">${escape(block.title)}</p>\n")
        for (heading in document.blocks) {
            if (heading !is Paragraph) continue
            val level = document.style(heading.format.style).outline
            val words = heading.text.replace(CharFormat.OBJECT.toString(), "").trim()
            if (level in 1..block.maxLevel && words.isNotEmpty()) out.append("<p style=\"margin:0 0 5pt ${points((level - 1) * 11f)}\">${escape(words)}</p>\n")
        }
        out.append("</div>\n")
    }

    private fun notes() {
        if (notes.isEmpty()) return
        out.append("<section class=\"footnotes\" data-footnotes>\n<hr style=\"border:none;border-top:0.75pt solid #B8BDC7;margin:18pt 60% 6pt 0\">\n")
        // Notes may not have notes, so the list does not grow while it is written.
        notes.toList().forEachIndexed { i, id ->
            out.append("<div id=\"fn-${i + 1}\">")
            val note = document.footnotes[id].orEmpty().ifEmpty { listOf(Paragraph()) }
            note.forEachIndexed { p, paragraph ->
                val tag = "p"
                out.append("<$tag style=\"").append(look(paragraph, item = false)).append("\">")
                if (p == 0) out.append("<sup><a href=\"#fnref-${i + 1}\">${i + 1}</a></sup>&nbsp;")
                if (paragraph.text.isNotEmpty() || p > 0) text(paragraph)
                out.append("</$tag>\n")
            }
            out.append("</div>\n")
        }
        out.append("</section>\n")
    }

    private fun points(value: Float) = if (value == 0f) "0" else number(value) + "pt"

    private fun number(value: Float): String {
        val rounded = Math.round(value * 1000f) / 1000f
        return if (rounded == rounded.toInt().toFloat()) rounded.toInt().toString() else rounded.toString()
    }
}
