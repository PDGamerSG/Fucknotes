package com.example.fucknotes.document.formats.html

import com.example.fucknotes.document.code.withoutCodeColors
import com.example.fucknotes.document.code.CodeLanguages
import com.example.fucknotes.document.Align
import com.example.fucknotes.document.Block
import com.example.fucknotes.document.BuiltInStyles
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ContentsBlock
import com.example.fucknotes.document.DividerBlock
import com.example.fucknotes.document.Field
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.ImageWrap
import com.example.fucknotes.document.ListItem
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.PageBreakBlock
import com.example.fucknotes.document.PageSetup
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphBorder
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.Span
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.baseChar
import com.example.fucknotes.document.formats.DataAddress
import com.example.fucknotes.document.formats.ImportNotes
import com.example.fucknotes.document.formats.ImportedDocument
import com.example.fucknotes.document.formats.TextBuilder
import com.example.fucknotes.document.formats.defaultMarker
import com.example.fucknotes.document.formats.withoutLeadingSpace
import com.example.fucknotes.document.formats.docx.LIST_STEP
import com.example.fucknotes.document.formats.docx.flatten
import com.example.fucknotes.document.newBlockId
import com.example.fucknotes.document.resolved

/** Turns a page or a clipboard fragment into a document. [resource] may supply pictures the page only names. */
internal class HtmlReader(html: String, private val resource: (String) -> ByteArray?) {
    private val root = HtmlTree.parse(html)
    private val css = Css()
    private val notes = ImportNotes()
    private val fromWord = html.contains("urn:schemas-microsoft-com:office:word") || html.contains("mso-")
    private val built = RichDocument()

    private var out = ArrayList<Block>()
    private val text = TextBuilder()
    /** A line break or a hard space was seen: an empty paragraph is meant to be there. */
    private var sawLine = false
    private var here = Place()

    private class HtmlList(val kind: ListKind, val level: Int, val listId: String, val marker: String?, var startAt: Int?)

    /** What blocks around the text ask of its paragraph. */
    private data class Place(
        val format: ParagraphFormat = ParagraphFormat(),
        val list: HtmlList? = null,
        val item: ListItem? = null,
        val pre: Boolean = false,
        /** A listing from elsewhere: its colours were made for another background, and ours are worked out. */
        val listing: Boolean = false,
        /** The language a container of code names. */
        val language: String? = null,
        /** Text in a table stands closer than text on the page. */
        val cell: Boolean = false,
    )

    private val footnotes = LinkedHashMap<String, List<Paragraph>>()
    private val noteSources = HashMap<String, HtmlNode>()
    private val noteContainers = HashSet<HtmlNode>()
    /** Names in the page and the block that follows each. */
    private val anchors = HashMap<String, String>()
    private val waiting = ArrayList<String>()
    private val wordLists = HashMap<String, String>()

    fun read(): ImportedDocument {
        var title: String? = null
        for (node in root.descendants()) {
            if (node.tag == "style" && node.text.isNotEmpty()) css.add(node.text)
            if (node.tag == "title" && title == null) title = node.text.trim().ifEmpty { null }
            if (isNoteContainer(node)) collectNotes(node)
        }
        node(root, CharFormat.Plain)
        flush()
        val blocks = foldCaptions(out)
        blocks.lastOrNull()?.let { last -> waiting.forEach { anchors.getOrPut(it) { last.id } } }
        val document = RichDocument(blocks = blocks.map(::linked).ifEmpty { listOf(Paragraph()) }, footnotes = footnotes).withoutCodeColors()
        val shown = blocks.mapNotNullTo(HashSet()) { (it as? ImageBlock)?.sha256 }
        return ImportedDocument(document, notes.media.filterKeys { it in shown }, title, notes.warnings)
    }

    // The tree

    private fun children(node: HtmlNode, look: CharFormat) { for (child in node.children) node(child, look) }

    private fun node(node: HtmlNode, look: CharFormat) {
        if (node.tag.isEmpty()) { write(node.text, look); return }
        if (node.tag in SKIPPED || node in noteContainers) return
        val style = css.of(node)
        if (style["display"] == "none" || style["mso-hide"] == "all" || style["mso-element"] == "comment-list" || style["mso-list"] == "Ignore") return
        node.attr("id")?.let { waiting += it }
        if (node.tag == "a") node.attr("name")?.let { waiting += it }
        if (equation(node, look)) return
        node.attr("data-field")?.let { name -> Field.entries.firstOrNull { it.name == name } }?.let { put(look.copy(field = it)); return }
        when (node.tag) {
            "br" -> lineBreak(node, style, look)
            "hr" -> { flush(); add(DividerBlock()) }
            "img" -> picture(node, style, look)
            "input" -> if (node.attr("type").equals("checkbox", ignoreCase = true)) checkbox("checked" in node.attributes)
            "ul", "ol", "menu" -> list(node, style, look)
            "li" -> item(node, style, look)
            "table" -> table(node, style, look)
            in BLOCKS -> block(node, style, look)
            else -> inline(node, style, look)
        }
    }

    private fun look(node: HtmlNode, style: Map<String, String>, under: CharFormat, block: Boolean): CharFormat {
        val tag = HtmlLook.ofTag(node, here.pre)
        val stated = HtmlLook.ofStyle(style, under, block)
        // Browsers make every heading bold; here its style decides.
        val own = if (node.tag in HEADINGS) stated.copy(bold = null) else stated
        return if (tag.isPlain && own.isPlain) under else under.with(tag).with(own)
    }

    private fun inline(node: HtmlNode, style: Map<String, String>, look: CharFormat) {
        // The empty box some writers draw before the text; the item itself carries the state.
        if ("data-checkbox" in node.attributes) return
        if (node.classes.any { it == "MsoCommentReference" } || "mso-comment-reference" in style) return
        // Google wraps everything it copies in a bold tag that is not bold.
        val inside = look(node, style, look, block = false)
        val keptSpaces = keepsSpaces
        style["white-space"]?.let { keepsSpaces = it.startsWith("pre") }
        val outerFrame = frame
        if (style["overflow"] == "hidden") frame = style
        inside(node, inside, look)
        frame = outerFrame
        keepsSpaces = keptSpaces
    }

    /** Text whose spaces, tabs and line ends count, but which is no listing of its own. */
    private var keepsSpaces = false

    /** The box that crops a picture has the turn, the border and the place of the picture. */
    private var frame: Map<String, String> = emptyMap()

    private fun inside(node: HtmlNode, inside: CharFormat, look: CharFormat) {
        if (node.tag == "a") {
            val address = node.attr("href")?.trim()
            if (address != null && address.startsWith("#")) {
                val target = address.substring(1)
                if (target in noteSources) { footnote(target, look); return }
                if (inNote) return
            }
            children(node, if (address.isNullOrEmpty() || UNSAFE.any { address.startsWith(it, ignoreCase = true) }) inside else inside.copy(link = address))
            return
        }
        if (node.tag == "q") { write("\u201C", look); children(node, inside); write("\u201D", look); return }
        children(node, inside)
    }

    private fun block(node: HtmlNode, style: Map<String, String>, look: CharFormat) {
        flush()
        if (breaks(style, "before")) add(PageBreakBlock())
        if ("data-contents" in node.attributes) {
            add(ContentsBlock(title = node.attr("data-contents").orEmpty(), maxLevel = node.attr("data-depth")?.toIntOrNull()?.coerceIn(1, 6) ?: 3))
            return
        }
        val outer = here
        val name = styleName(node, style)
        var format = blockFormat(node, style, outer.format, name)
        val language = languageOf(node) ?: outer.language
        val ours = node.attr("data-style") == BuiltInStyles.CODE
        if (ours && node.tag == "pre") format = ParagraphFormat(BuiltInStyles.CODE)
        if (format.style == BuiltInStyles.CODE) format = format.copy(code = if (ours) CodeLanguages.stored(node.attr("data-code")) else language ?: format.code)
        if (node.tag == "pre") lineStart = true
        var place = outer.copy(format = format, language = language, listing = !ours && (outer.listing || node.tag == "pre"), pre = outer.pre || node.tag == "pre" || style["white-space"].orEmpty().startsWith("pre"))
        wordItem(node, style)?.let { item ->
            // Word writes the indent of its lists as margins; the level says it already.
            format = format.copy(indentStart = null, firstLine = null)
            place = place.copy(format = format, item = item)
        }
        if (node.tag == "dd") place = place.copy(format = format.copy(indentStart = (outer.format.indentStart ?: 0f) + LIST_STEP))
        here = place
        val inside = look(node, style, look, block = true).let { if (node.tag == "dt") it.copy(bold = true) else it }
        children(node, inside)
        flush()
        here = outer
        if (breaks(style, "after")) add(PageBreakBlock())
    }

    /** As highlighters write it: `class="language-kotlin"` on the listing, around it, or on the `<code>` in it. */
    private fun languageOf(node: HtmlNode): String? {
        fun of(n: HtmlNode) = n.classes.firstNotNullOfOrNull { LANGUAGE_CLASS.find(it)?.groupValues?.get(1) } ?: n.attr("data-language") ?: n.attr("data-lang")
        val word = of(node) ?: if (node.tag != "pre") null else node.attr("lang") ?: node.children.firstOrNull { it.tag == "code" }?.let(::of)
        return CodeLanguages.stored(word)
    }

    private fun breaks(style: Map<String, String>, side: String): Boolean =
        (style["page-break-$side"] ?: style["break-$side"]).let { it == "always" || it == "page" }

    private fun styleName(node: HtmlNode, style: Map<String, String>): String? {
        node.attr("data-style")?.takeIf { it in BuiltInStyles.byName }?.let { return it }
        if (node.tag in HEADINGS) return "Heading ${node.tag[1]}"
        if (node.tag == "blockquote") return if (style["border"].orEmpty().startsWith("none") || node.attr("type") == "cite") null else "Quote"
        if (node.tag == "pre") return "Code"
        if (node.tag == "figcaption" || node.tag == "caption") return "Caption"
        return node.classes.firstNotNullOfOrNull { WORD_CLASSES[it] }
    }

    private fun blockFormat(node: HtmlNode, style: Map<String, String>, outer: ParagraphFormat, name: String?): ParagraphFormat {
        val em = Css.length(style["font-size"]) ?: 11f
        val inherits = name == null || outer.style == name
        val base = if (inherits) outer else ParagraphFormat(name!!, align = outer.align)
        // Margins of the containers around a paragraph add up; a paragraph's own space does not carry over.
        val container = node.tag in CONTAINERS
        val left = Css.length(style["margin-left"], em)?.takeIf { it > 0f || !container }
        val border = border(style)
        val shade = Css.color(style["background-color"] ?: style["background"])?.takeIf { it != 0 && it != -1 }
        return base.copy(
            align = HtmlLook.align(style, node) ?: if (node.tag == "center") Align.CENTER else base.align,
            spaceBefore = Css.length(style["margin-top"], em)?.takeIf { it >= 0f && !container } ?: base.spaceBefore.takeIf { here.cell },
            spaceAfter = Css.length(style["margin-bottom"], em)?.takeIf { it >= 0f && !container } ?: base.spaceAfter.takeIf { here.cell },
            lineSpacing = lineSpacing(style["line-height"], em) ?: base.lineSpacing,
            indentStart = if (left == null) base.indentStart else (base.indentStart ?: 0f) + left,
            indentEnd = Css.length(style["margin-right"], em)?.takeIf { it > 0f }?.plus(base.indentEnd ?: 0f) ?: base.indentEnd,
            firstLine = Css.length(style["text-indent"], em) ?: base.firstLine,
            shading = shade ?: base.shading, border = border ?: base.border,
            list = null, pageBreakBefore = null,
        )
    }

    /** Web pages measure lines by the font size, documents by the font's own line, a fifth more. Word writes its own measure. */
    private fun lineSpacing(value: String?, em: Float): Float? {
        val plain = value?.toFloatOrNull() ?: if (value?.endsWith("%") == true) value.dropLast(1).toFloatOrNull()?.div(100f) else Css.length(value, em)?.div(em)
        val multiple = plain?.takeIf { it > 0.3f && it < 10f } ?: return null
        return Math.round((if (fromWord) multiple else multiple / WEB_LINE) * 100f) / 100f
    }

    private fun border(style: Map<String, String>): ParagraphBorder? {
        var color = 0
        var width = 0f
        fun side(name: String): Boolean {
            val value = (style["border-$name"] ?: style["border"])?.lowercase() ?: return false
            val parts = value.replace(", ", ",").split(' ').filter { it.isNotBlank() }
            if (parts.none { it in LINE_STYLES }) return false
            val w = parts.firstNotNullOfOrNull { Css.length(it) } ?: 1.5f
            if (w <= 0f) return false
            color = parts.firstNotNullOfOrNull(Css::color) ?: Css.color(style["border-color"]) ?: 0xFF000000.toInt()
            width = w
            return color != 0
        }
        val top = side("top"); val bottom = side("bottom"); val start = side("left"); val end = side("right")
        if (!top && !bottom && !start && !end) return null
        return ParagraphBorder(color, width.coerceIn(0.25f, 12f), top, bottom, start, end)
    }

    // Lists

    private fun list(node: HtmlNode, style: Map<String, String>, look: CharFormat) {
        flush()
        val outer = here
        val level = outer.list?.let { it.level + 1 } ?: 0
        val type = (style["list-style-type"] ?: style["list-style"]?.split(' ')?.firstOrNull { it in MARKERS } ?: node.attr("type")).orEmpty().trim('"', '\'', ' ')
        val kind = if (node.tag == "ol") ListKind.NUMBER else if (node.attr("data-list") == "check") ListKind.CHECK else ListKind.BULLET
        val marker = node.attr("data-marker") ?: (if (node.classes.any { it == "Apple-dash-list" }) "dash" else MARKERS[type])
            ?.takeIf { if (kind == ListKind.NUMBER) it.last() == '.' else it.last() != '.' }
        val start = node.attr("start")?.toIntOrNull()?.takeIf { it != 1 && kind == ListKind.NUMBER }
        val list = HtmlList(kind, level.coerceAtMost(8), outer.list?.listId ?: newBlockId(), marker.takeIf { it != defaultMarker(kind, level) }, start)
        here = outer.copy(list = list, item = null, format = outer.format.copy(indentStart = null, firstLine = null, spaceBefore = null, spaceAfter = null))
        // Lists may hang on an item or directly on the list around them.
        for (child in node.children) {
            if (child.tag.isEmpty() && child.text.isBlank()) continue
            node(child, look(node, style, look, block = true))
        }
        flush()
        here = outer
    }

    private fun item(node: HtmlNode, style: Map<String, String>, look: CharFormat) {
        flush()
        val outer = here
        val list = outer.list ?: HtmlList(ListKind.BULLET, 0, newBlockId(), null, null)
        val own = (style["list-style-type"] ?: "").trim('"', '\'', ' ')
        val ticked = node.attr("aria-checked")
        val kind = if (node.attr("role") == "checkbox" || "task-list-item" in node.classes && ticked != null) ListKind.CHECK else list.kind
        val marker = MARKERS[own]?.takeIf { own != "none" && (it.last() == '.') == (kind == ListKind.NUMBER) } ?: list.marker
        val number = node.attr("value")?.toIntOrNull()?.takeIf { kind == ListKind.NUMBER } ?: list.startAt
        list.startAt = null
        val item = ListItem(kind, list.level, list.listId, marker.takeIf { it != defaultMarker(kind, list.level) }, number, ticked == "true")
        val format = blockFormat(node, style, outer.format, node.attr("data-style")?.takeIf { it in BuiltInStyles.byName })
        here = outer.copy(list = list, item = item, format = format.copy(indentStart = null, firstLine = null))
        itemWritten = false
        val before = out.size
        children(node, look(node, style, look, block = true))
        // An item with nothing in it still shows its marker.
        if (out.size == before && text.isEmpty) sawLine = true
        flush()
        here = outer
    }

    /** The item the current paragraphs belong to has its first paragraph; the rest only stand under it. */
    private var itemWritten = false

    private fun checkbox(ticked: Boolean) {
        if (!text.isEmpty) { text.append(if (ticked) "\u2611" else "\u2610", CharFormat.Plain); return }
        val item = here.item?.takeIf { !itemWritten } ?: ListItem(ListKind.CHECK, here.list?.level ?: 0, here.list?.listId ?: "check")
        itemWritten = false
        here = here.copy(item = item.copy(kind = ListKind.CHECK, marker = null, startAt = null, checked = ticked))
    }

    /** Word writes lists as paragraphs that name a list and a level, with the marker as text. */
    private fun wordItem(node: HtmlNode, style: Map<String, String>): ListItem? {
        val parts = style["mso-list"]?.split(' ')?.filter { it.isNotBlank() } ?: return null
        val list = parts.firstOrNull { it.length > 1 && it[0] == 'l' && it[1].isDigit() } ?: return null
        val level = (parts.firstOrNull { it.startsWith("level") }?.drop(5)?.toIntOrNull() ?: 1).coerceIn(1, 9) - 1
        val sign = node.descendants().firstOrNull { it.tag.isNotEmpty() && css.of(it)["mso-list"] == "Ignore" }?.plainText()?.replace('\u00A0', ' ')?.trim().orEmpty()
        val key = parts.filter { !it.startsWith("level") }.joinToString(" ")
        val known = key in wordLists
        val listId = wordLists.getOrPut(key) { newBlockId() }
        itemWritten = false
        val format = css.lists["$list:level${level + 1}"]?.get("mso-level-number-format")
        val core = sign.trimStart('(').trimEnd('.', ')', ' ')
        val numbered = core.isNotEmpty() && (core[0].isDigit() || (sign.endsWith(".") || sign.endsWith(")")) && core.all { it in 'a'..'z' || it in 'A'..'Z' })
        if (format == "bullet" || !numbered) {
            val marker = when (sign.firstOrNull()) { 'o' -> "circle"; '§', '\uF0A7', '▪', '■' -> "square"; '-', '–', '—' -> "dash"; 'Ø', '\uF0D8', '→', '➢' -> "arrow"; 'ü', '\uF0FC', '✓' -> "check"; else -> "disc" }
            if (sign.firstOrNull() == '☐' || sign.firstOrNull() == '☑' || sign.firstOrNull() == '☒') return ListItem(ListKind.CHECK, level, listId, checked = sign[0] != '☐')
            return ListItem(ListKind.BULLET, level, listId, marker.takeIf { it != defaultMarker(ListKind.BULLET, level) })
        }
        val roman = format?.startsWith("roman") ?: (level % 3 == 2 && core.all { it.lowercaseChar() in "ivxlcdm" })
        val marker = when {
            core.count { it == '.' } > 0 -> "1.1."
            core[0].isDigit() -> if (sign.endsWith(")")) "1)" else "1."
            roman -> if (core[0].isLowerCase()) "i." else "I."
            else -> if (core[0].isLowerCase()) "a." else "A."
        }
        val number = core.toIntOrNull()
        return ListItem(ListKind.NUMBER, level, listId, marker.takeIf { it != defaultMarker(ListKind.NUMBER, level) }, number.takeIf { !known && it != 1 })
    }

    // Text

    private fun write(run: String, look: CharFormat) {
        if (here.pre) { writePre(run, look); return }
        val clean = StringBuilder(run.length)
        for (c in run) {
            if (keepsSpaces && c in " \t\n") { clean.append(c); continue }
            when (c) {
                ' ', '\t', '\n', '\r', '\u000C' -> {
                    val last = if (clean.length > 0) clean[clean.length - 1] else text.last()
                    if (last != null && last != ' ' && last != '\n') clean.append(' ')
                }
                '\u00A0' -> { sawLine = true; clean.append(c) }
                '\u200B', '\uFEFF', CharFormat.OBJECT -> Unit
                else -> clean.append(c)
            }
        }
        text.append(clean, look)
    }

    /** Every line of a listing is a paragraph, as the Code style has it. */
    /** Right behind `<pre>`: a line end there belongs to the page and not to the text. */
    private var lineStart = false

    private fun writePre(run: String, look: CharFormat) {
        val all = run.replace("\r\n", "\n").replace('\r', '\n')
        val lines = (if (lineStart) all.removePrefix("\n") else all).replace(CharFormat.OBJECT.toString(), "").split('\n')
        if (run.isNotEmpty()) lineStart = false
        lines.forEachIndexed { i, line ->
            if (i > 0) { sawLine = true; preLine = true; flush() }
            text.append(line.replace('\u00A0', ' '), look)
        }
    }

    private var preLine = false

    private fun lineBreak(node: HtmlNode, style: Map<String, String>, look: CharFormat) {
        if (breaks(style, "before")) { flush(); add(PageBreakBlock()); return }
        if ("Apple-interchange-newline" in node.classes) return
        if (here.pre) { sawLine = true; preLine = true; flush(); return }
        text.trimEnd()
        text.append("\n", CharFormat(font = look.font, size = look.size))
        sawLine = true
    }

    private fun put(look: CharFormat) { text.appendObject(look) }

    private fun add(block: Block) {
        waiting.forEach { anchors.getOrPut(it) { block.id } }
        waiting.clear()
        out += block
    }

    /** Ends the paragraph, if there is one. */
    private fun flush() {
        val line = sawLine
        sawLine = false
        if (here.pre) {
            if (!text.isEmpty || line && preLine) emit()
            preLine = false
            return
        }
        // The last line break of a block only ends its last line.
        text.trimEnd()
        if (text.last() == '\n') text.cutLast()
        text.trimEnd()
        val raw = text.build()
        if (raw.text.all { it == '\u00A0' || it == ' ' }) {
            text.clear()
            if (line) emit()
            return
        }
        emit()
    }

    private fun emit() {
        val raw = text.build()
        text.clear()
        val item = here.item?.takeIf { !itemWritten }
        var format = here.format.copy(list = item)
        if (here.item != null && item == null && format.indentStart == null) format = format.copy(indentStart = LIST_STEP * (here.item!!.level + 1))
        if (here.item != null) itemWritten = true
        val base = built.baseChar(Paragraph(format = format))
        val rest = TextBuilder()
        val words = hardSpaces(raw.text)
        var at = 0
        for (span in raw.spans + Span(raw.text.length, raw.text.length, CharFormat.Plain)) {
            if (span.start > at) rest.append(words.substring(at, span.start), CharFormat.Plain)
            rest.append(words.substring(span.start, span.end), HtmlLook.needed(if (here.listing) CharFormat(link = span.format.link, footnote = span.format.footnote) else span.format, base))
            at = span.end
        }
        add(rest.build(needed(format)))
    }

    /** Browsers write two spaces as one hard and one plain. Between words a hard space is meant. */
    private fun hardSpaces(text: String): String {
        if (text.indexOf('\u00A0') < 0) return text
        return buildString(text.length) {
            for (i in text.indices) {
                val c = text[i]
                val beside = i == 0 || i == text.lastIndex || text[i - 1] == ' ' || text[i - 1] == '\u00A0' || text[i + 1] == ' ' || text[i + 1] == '\u00A0'
                append(if (c == '\u00A0' && beside) ' ' else c)
            }
        }
    }

    /** Without what the paragraph's style says anyway. */
    private fun needed(format: ParagraphFormat): ParagraphFormat {
        val base = built.resolved(Paragraph(format = ParagraphFormat(format.style)))
        fun near(a: Float?, b: Float?) = a != null && kotlin.math.abs(a - (b ?: 0f)) < 0.06f
        return format.copy(
            align = format.align.takeIf { it != base.align }, spaceBefore = format.spaceBefore.takeIf { !near(it, base.spaceBefore) },
            spaceAfter = format.spaceAfter.takeIf { !near(it, base.spaceAfter) }, lineSpacing = format.lineSpacing.takeIf { !near(it, base.lineSpacing) },
            indentStart = format.indentStart.takeIf { !near(it, base.indentStart) }, indentEnd = format.indentEnd.takeIf { !near(it, base.indentEnd) },
            firstLine = format.firstLine.takeIf { !near(it, base.firstLine) }, shading = format.shading.takeIf { it != base.shading },
            border = format.border.takeIf { it != base.border },
        )
    }

    // Pictures and equations

    private fun picture(node: HtmlNode, own: Map<String, String>, look: CharFormat) {
        val style = frame + own
        val source = node.attr("src").orEmpty().trim()
        val alt = node.attr("alt").orEmpty().trim()
        val bytes = if (source.startsWith("data:", ignoreCase = true)) DataAddress.bytes(source) else if (source.isEmpty()) null else resource(source)
        val stored = bytes?.let(notes::picture)
        if (stored == null) {
            when {
                bytes != null || source.startsWith("data:", ignoreCase = true) -> notes.warn("A picture has a format this app cannot show and was left out.")
                source.startsWith("http", ignoreCase = true) -> {
                    // Nothing is fetched on the reader's behalf; the address stays for them to open.
                    notes.warn("Pictures that are only linked were not downloaded.")
                    text.append(alt.ifEmpty { "Picture" }, look.copy(link = source))
                }
                source.isNotEmpty() -> { notes.warn("Some pictures were not part of what was copied."); if (alt.isNotEmpty()) text.append(alt, look) }
            }
            return
        }
        val room = PageSetup().contentWidth
        val natural = stored.info.shownSize(room)
        fun measure(name: String) = Css.length(style[name]) ?: node.attr(name)?.let { if (it.endsWith("%")) null else it.toFloatOrNull()?.times(0.75f) }
        var width = measure("width")?.takeIf { it >= 1f }
        var height = measure("height")?.takeIf { it >= 1f }
        val ratio = natural.second / natural.first
        if (width == null && height == null) { width = natural.first; height = natural.second }
        else if (width == null) width = height!! / ratio else if (height == null) height = width * ratio
        val crop = node.attr("data-crop")?.split(' ')?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 4 && it[0] < it[2] && it[1] < it[3] && it.all { v -> v in 0f..1f } }
        if (crop != null) node.attr("data-size")?.split(' ')?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 2 }?.let { width = it[0]; height = it[1] }
        else if (width!! > room) { height = height!! * room / width!!; width = room }
        val align = here.format.align
        val image = ImageBlock(
            sha256 = stored.sha256, extension = stored.info.extension, width = width!!, height = height!!,
            align = align?.takeIf { it != Align.JUSTIFY } ?: ImageBlock(sha256 = "", extension = "", width = 1f, height = 1f).align,
            wrap = when (style["float"] ?: node.attr("align")) { "left" -> ImageWrap.SQUARE_START; "right" -> ImageWrap.SQUARE_END; else -> ImageWrap.BLOCK },
            rotation = style["transform"]?.substringAfter("rotate(", "")?.substringBefore("deg")?.toFloatOrNull() ?: 0f,
            cropLeft = crop?.get(0) ?: 0f, cropTop = crop?.get(1) ?: 0f, cropRight = crop?.get(2) ?: 1f, cropBottom = crop?.get(3) ?: 1f,
            cornerRadius = Css.length(style["border-radius"]) ?: 0f,
            borderColor = border(style)?.color ?: 0, borderWidth = border(style)?.width ?: 0f, alt = alt,
        )
        // Text before the picture is a paragraph of its own; text after it goes on in the next.
        val item = here.item
        flush()
        sawLine = false
        here = here.copy(item = item)
        add(image)
    }

    /** Formulas from KaTeX, MathJax and encyclopaedias carry their LaTeX along. */
    private fun equation(node: HtmlNode, look: CharFormat): Boolean {
        val latex = node.attr("data-latex") ?: when {
            node.tag == "script" -> node.text
            node.tag == "math" || node.classes.any { it == "katex" || it == "mwe-math-element" || it == "MathJax" } ->
                node.descendants().firstOrNull { it.tag == "annotation" && it.attr("encoding") == "application/x-tex" }?.plainText()
                    ?.trim()?.removeSurrounding("{\\displaystyle", "}")
            else -> null
        } ?: return false
        if (latex.isBlank()) return false
        put(CharFormat(size = look.size, color = look.color, equation = latex.trim()))
        return true
    }

    // Notes

    private var inNote = false

    private fun isNoteContainer(node: HtmlNode): Boolean = node.tag.isNotEmpty() &&
        ("data-footnotes" in node.attributes || node.classes.any { it == "footnotes" } || node.attr("style")?.contains("mso-element:footnote-list") == true ||
            node.attr("style")?.contains("mso-element:endnote-list") == true)

    private fun collectNotes(container: HtmlNode) {
        noteContainers += container
        for (node in container.descendants()) if (node.tag != "a") node.attr("id")?.let { noteSources[it] = node }
    }

    private fun footnote(id: String, look: CharFormat) {
        val source = noteSources.getValue(id)
        if (id !in footnotes) {
            footnotes[id] = emptyList()
            val inside = apart {
                inNote = true
                children(source, CharFormat.Plain)
                inNote = false
            }
            footnotes[id] = inside.filterIsInstance<Paragraph>().map { p -> p.copy(format = p.format.copy(list = null)) }
                .ifEmpty { listOf(Paragraph()) }.let { listOf(it[0].withoutLeadingSpace()) + it.drop(1) }
        }
        put(look.copy(footnote = id, script = null))
    }

    /** Reads something into a list of its own, outside the paragraph being written. */
    private fun apart(place: Place = Place(), read: () -> Unit): List<Block> {
        val savedOut = out
        val savedPlace = here
        val savedText = text.build()
        val savedLine = sawLine
        val savedItem = itemWritten
        out = ArrayList()
        text.clear()
        sawLine = false
        here = place
        read()
        flush()
        val result = out
        out = savedOut
        here = savedPlace
        text.clear()
        text.append(savedText)
        sawLine = savedLine
        itemWritten = savedItem
        return result
    }

    // Tables

    private fun table(node: HtmlNode, style: Map<String, String>, look: CharFormat) {
        val rows = HtmlTable.rows(node)
        // Mail and web pages use tables for layout; one cell without a border is only a box.
        val cells = rows.sumOf { it.cells.size }
        if (cells == 0 || node.attr("role") == "presentation" || cells == 1 && border(style) == null && border(css.of(rows.first { it.cells.isNotEmpty() }.cells[0])) == null) {
            flush()
            for (row in rows) for (cell in row.cells) { children(cell, look); flush() }
            return
        }
        flush()
        node.children.firstOrNull { it.tag == "caption" }?.let { block(it, css.of(it), look) }
        val inside = look(node, style, look, block = true)
        val pictures = ArrayList<Block>()
        val table = HtmlTable(css, PageSetup().contentWidth, ::border).read(node, style, rows) { cell, cellStyle ->
            val align = HtmlLook.align(cellStyle, cell)
            val blocks = apart(Place(CELL_TEXT.copy(align = align), cell = true)) { children(cell, look(cell, cellStyle, inside, block = true)) }
            pictures += blocks.filterIsInstance<ImageBlock>()
            flatten(blocks, ArrayList())
        }
        add(table)
        if (pictures.isNotEmpty()) { notes.warn("Pictures inside table cells were moved below the table."); pictures.forEach(::add) }
    }

    // Afterwards

    private fun foldCaptions(blocks: List<Block>): List<Block> {
        val folded = ArrayList<Block>(blocks.size)
        for (block in blocks) {
            val picture = folded.lastOrNull() as? ImageBlock
            if (picture != null && picture.caption.isEmpty() && block is Paragraph && block.format.style == "Caption" && block.text.isNotBlank() && block.spans.isEmpty()) {
                folded[folded.lastIndex] = picture.copy(caption = block.text)
            } else {
                folded += block
            }
        }
        return folded
    }

    /** Links within the page lead to blocks; those that lead nowhere are plain text. */
    private fun linked(block: Block): Block = when (block) {
        is Paragraph -> linked(block)
        is TableBlock -> block.copy(rows = block.rows.map { row -> row.copy(cells = row.cells.map { cell -> cell.copy(blocks = cell.blocks.map(::linked)) }) })
        else -> block
    }

    private fun linked(p: Paragraph): Paragraph {
        if (p.spans.none { it.format.link?.startsWith("#") == true }) return p
        return p.copy(spans = p.spans.mapNotNull { span ->
            val link = span.format.link
            if (link == null || !link.startsWith("#")) return@mapNotNull span
            val format = span.format.copy(link = anchors[link.substring(1)]?.let { "#$it" })
            if (format.isPlain) null else span.copy(format = format)
        })
    }

    private companion object {
        const val WEB_LINE = 1.2f
        val CELL_TEXT = ParagraphFormat(spaceAfter = 0f, lineSpacing = 1f)
        val HEADINGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")
        val BLOCKS = HEADINGS + setOf("#root", "html", "body", "p", "div", "blockquote", "pre", "section", "article", "header", "footer", "main", "aside", "nav", "figure",
            "figcaption", "address", "dl", "dt", "dd", "form", "fieldset", "legend", "center", "details", "summary", "caption", "tr", "tbody", "thead", "td", "th")
        val CONTAINERS = setOf("#root", "html", "body", "div", "blockquote", "section", "article", "header", "footer", "main", "aside", "nav", "figure", "dl", "form", "fieldset", "center", "details")
        val SKIPPED = setOf("style", "title", "meta", "link", "base", "svg", "canvas", "video", "audio", "button", "select", "wbr", "colgroup", "col", "map", "xml")
        val UNSAFE = listOf("javascript:", "vbscript:", "data:")
        val LANGUAGE_CLASS = Regex("^(?:language|lang|highlight-source|brush)[-:](.+)$")
        val LINE_STYLES = setOf("solid", "double", "dashed", "dotted", "groove", "ridge", "inset", "outset", "windowtext")
        val WORD_CLASSES = mapOf("MsoTitle" to "Title", "MsoSubtitle" to "Subtitle", "MsoQuote" to "Quote", "MsoCaption" to "Caption", "MsoNoSpacing" to "No Spacing")
        val MARKERS = mapOf(
            "disc" to "disc", "circle" to "circle", "square" to "square", "decimal" to "1.", "1" to "1.", "lower-alpha" to "a.", "lower-latin" to "a.", "a" to "a.",
            "upper-alpha" to "A.", "upper-latin" to "A.", "A" to "A.", "lower-roman" to "i.", "i" to "i.", "upper-roman" to "I.", "I" to "I.", "- " to "dash", "-" to "dash", "–" to "dash",
        )
    }
}
