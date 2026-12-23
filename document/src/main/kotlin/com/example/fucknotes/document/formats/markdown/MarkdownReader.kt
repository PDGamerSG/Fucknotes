package com.example.fucknotes.document.formats.markdown

import com.example.fucknotes.document.code.CodeLanguages
import com.example.fucknotes.document.BuiltInStyles
import com.example.fucknotes.document.Align
import com.example.fucknotes.document.Block
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ContentsBlock
import com.example.fucknotes.document.DividerBlock
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.ListItem
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.PageSetup
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.TableCell
import com.example.fucknotes.document.TableRow
import com.example.fucknotes.document.formats.DataAddress
import com.example.fucknotes.document.formats.HtmlDocument
import com.example.fucknotes.document.formats.ImportNotes
import com.example.fucknotes.document.formats.ImportedDocument
import com.example.fucknotes.document.formats.TextBuilder
import com.example.fucknotes.document.formats.defaultMarker
import com.example.fucknotes.document.formats.hundredths
import com.example.fucknotes.document.formats.docx.LIST_STEP
import com.example.fucknotes.document.newBlockId

/** Reads GitHub's Markdown. [resource] may supply the pictures the text names. */
internal class MarkdownReader(text: String, private val resource: (String) -> ByteArray?) {
    private val lines = text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').replace("\u0000", "").split('\n')
    private val notes = ImportNotes()
    private val references = HashMap<String, String>()
    private val noteLines = LinkedHashMap<String, List<String>>()
    private val out = ArrayList<Block>()
    private var title: String? = null

    /** What the containers around a block make of its paragraphs. */
    private class Place(val style: String? = null, val level: Int = 0, val indent: Float? = null, val listId: String? = null) {
        /** Taken by the first paragraph of the item. */
        var item: ListItem? = null
    }

    fun read(): ImportedDocument {
        val body = definitions(frontMatter(lines))
        blocks(body, Place())
        val text = out.toList()
        val footnotes = noteLines.mapValues { (_, lines) ->
            out.clear()
            blocks(lines, Place())
            out.filterIsInstance<Paragraph>().map { it.copy(format = it.format.copy(list = null)) }.ifEmpty { listOf(Paragraph()) }
        }
        val mentioned = text.asSequence().flatMap(::paragraphs).flatMap { it.spans.asSequence() }.mapNotNull { it.format.footnote }.toSet()
        val blocks = links(text)
        val shown = blocks.mapNotNullTo(HashSet()) { (it as? ImageBlock)?.sha256 }
        return ImportedDocument(
            RichDocument(blocks = blocks.ifEmpty { listOf(Paragraph()) }, footnotes = footnotes.filterKeys { it in mentioned }),
            notes.media.filterKeys { it in shown }, title, notes.warnings,
        )
    }

    private fun paragraphs(block: Block): Sequence<Paragraph> = when (block) {
        is Paragraph -> sequenceOf(block)
        is TableBlock -> block.rows.asSequence().flatMap { row -> row.cells.asSequence().flatMap { it.blocks.asSequence() } }
        else -> emptySequence()
    }

    private fun frontMatter(lines: List<String>): List<String> {
        if (lines.firstOrNull()?.trimEnd() != "---") return lines
        val end = (1 until minOf(lines.size, 200)).firstOrNull { lines[it].trimEnd() == "---" || lines[it].trimEnd() == "..." } ?: return lines
        // Only a block of "key: value" is one; anything else was a line across the page.
        if (lines.subList(1, end).any { it.isNotBlank() && ':' !in it && !it.startsWith(" ") && !it.startsWith("-") } || end == 1) return lines
        title = lines.subList(1, end).firstOrNull { it.startsWith("title:") }?.substringAfter(':')?.trim()?.trim('"', '\'')?.ifEmpty { null }
        return lines.drop(end + 1)
    }

    /** Takes out link addresses and footnotes, which may stand anywhere, and leaves the rest. */
    private fun definitions(lines: List<String>): List<String> {
        val rest = ArrayList<String>(lines.size)
        var fence: String? = null
        var i = 0
        while (i < lines.size) {
            val line = lines[i++]
            val mark = fenceOf(line)
            if (fence != null) { rest += line; if (mark != null && mark.startsWith(fence) && line.trim().all { it == mark[0] }) fence = null; continue }
            if (mark != null) { fence = mark; rest += line; continue }
            val close = if (line.startsWith("[") || line.startsWith(" ") && line.trimStart().startsWith("[") && line.length - line.trimStart().length < 4) line.indexOf("]:") else -1
            if (close < 0) { rest += line; continue }
            val name = line.substring(line.indexOf('[') + 1, close)
            val value = line.substring(close + 2).trim()
            if (name.startsWith("^") && name.length > 1) {
                val note = arrayListOf(value)
                while (i < lines.size && (lines[i].startsWith("    ") || lines[i].startsWith("\t") || lines[i].isBlank() && (lines.getOrNull(i + 1)?.startsWith("    ") == true))) note += lines[i++].removePrefix("\t").removePrefix("    ")
                noteLines[name.substring(1)] = note
            } else if (name.isNotBlank() && value.isNotEmpty() && ']' !in name) {
                references.getOrPut(name.lowercase().trim()) { value.takeWhile { !it.isWhitespace() }.removeSurrounding("<", ">") }
            } else {
                rest += line
            }
        }
        return rest
    }

    // Blocks

    private fun indentOf(line: String): Int {
        var width = 0
        for (c in line) { if (c == ' ') width++ else if (c == '\t') width += 4 - width % 4 else return width }
        return width
    }

    /** Without [width] columns of white space; a tab may be cut in the middle. */
    private fun cut(line: String, width: Int): String {
        var column = 0
        var i = 0
        while (i < line.length && column < width) {
            if (line[i] == ' ') column++ else if (line[i] == '\t') column += 4 - column % 4 else break
            i++
        }
        return " ".repeat(maxOf(0, column - width)) + line.substring(i)
    }

    private fun fenceOf(line: String): String? {
        val text = line.trimStart()
        if (indentOf(line) > 3) return null
        val c = text.firstOrNull()?.takeIf { it == '`' || it == '~' } ?: return null
        val mark = text.takeWhile { it == c }
        return mark.takeIf { it.length >= 3 && (c == '~' || '`' !in text.substring(it.length)) }
    }

    private fun isRule(line: String): Boolean {
        val signs = line.filter { !it.isWhitespace() }
        return indentOf(line) < 4 && signs.length >= 3 && signs[0] in "-*_" && signs.all { it == signs[0] }
    }

    private fun headingLevel(line: String): Int {
        if (indentOf(line) > 3) return 0
        val text = line.trimStart()
        val level = text.takeWhile { it == '#' }.length
        return if (level in 1..6 && (text.length == level || text[level].isWhitespace())) level else 0
    }

    private class Marker(val kind: ListKind, val sign: Char, val number: Int, val content: Int, val rest: String, val checked: Boolean?)

    private fun markerOf(line: String): Marker? {
        val indent = indentOf(line)
        if (indent > 3 || isRule(line)) return null
        val text = line.trimStart()
        val sign = text.firstOrNull() ?: return null
        val width: Int
        val kind: ListKind
        var number = 0
        if (sign in "-*+") { width = 1; kind = ListKind.BULLET } else {
            val digits = text.takeWhile { it.isDigit() }
            if (digits.isEmpty() || digits.length > 9 || text.getOrNull(digits.length).let { it != '.' && it != ')' }) return null
            width = digits.length + 1
            kind = ListKind.NUMBER
            number = digits.toIntOrNull() ?: return null
        }
        val after = text.substring(width)
        if (after.isNotEmpty() && !after[0].isWhitespace()) return null
        val gap = indentOf(after).let { if (after.isBlank()) 1 else if (it > 4) 1 else it }
        val rest = cut(after, gap)
        val box = if (rest.length >= 3 && rest[0] == '[' && rest[2] == ']' && (rest.length == 3 || rest[3].isWhitespace())) rest[1] else null
        val checked = when (box) { ' ' -> false; 'x', 'X' -> true; else -> null }
        return Marker(if (checked != null) ListKind.CHECK else kind, text[width - 1], number, indent + width + gap, if (checked != null) rest.drop(4) else rest, checked)
    }

    private fun startsBlock(line: String): Boolean =
        line.isBlank() || headingLevel(line) > 0 || fenceOf(line) != null || isRule(line) || indentOf(line) < 4 && line.trimStart().startsWith(">") ||
            markerOf(line)?.let { it.rest.isNotBlank() && (it.kind != ListKind.NUMBER || it.number == 1) } == true || line.trimStart().startsWith("$$") || isHtmlBlock(line)

    private fun isHtmlBlock(line: String): Boolean {
        val text = line.trimStart()
        if (!text.startsWith("<") || indentOf(line) > 3) return false
        return text.startsWith("<!--") || text.removePrefix("<").removePrefix("/").takeWhile { it.isLetterOrDigit() }.lowercase() in HTML_BLOCKS
    }

    private var depth = 0

    private fun blocks(lines: List<String>, place: Place) {
        // Quotes and lists inside each other beyond any sense: the rest is taken as it stands.
        if (depth >= MAX_DEPTH) { paragraph(lines.joinToString("\n").trim(), place, place.style); return }
        depth++
        read(lines, place)
        depth--
    }

    private fun read(lines: List<String>, place: Place) {
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val level = headingLevel(line)
            val fence = fenceOf(line)
            when {
                line.isBlank() -> i++
                fence != null -> i = fenced(lines, i, fence, place)
                indentOf(line) >= 4 -> {
                    val code = ArrayList<String>()
                    while (i < lines.size && (indentOf(lines[i]) >= 4 || lines[i].isBlank())) code += cut(lines[i++], 4)
                    code(code.dropLastWhile { it.isBlank() }, place)
                }
                level > 0 -> {
                    var text = line.trim().substring(level).trim()
                    val end = text.trimEnd('#')
                    if (end.length < text.length && (end.isEmpty() || end.last().isWhitespace())) text = end.trim()
                    paragraph(text, place, "Heading $level")
                    i++
                }
                isRule(line) -> { out += DividerBlock(); i++ }
                line.trimStart().startsWith(">") -> i = quote(lines, i, place)
                markerOf(line) != null -> i = list(lines, i, place)
                line.trimStart().startsWith("$$") -> i = formula(lines, i, place)
                isHtmlBlock(line) -> i = html(lines, i)
                line.trim().let { it.equals("[toc]", ignoreCase = true) || it.equals("[[toc]]", ignoreCase = true) } -> { out += ContentsBlock(title = ""); i++ }
                isTable(lines, i) -> i = table(lines, i)
                else -> i = text(lines, i, place)
            }
        }
    }

    private fun text(lines: List<String>, from: Int, place: Place): Int {
        val text = ArrayList<String>()
        var i = from
        while (i < lines.size) {
            val line = lines[i]
            if (i > from) {
                val under = line.trim()
                if (under.isNotEmpty() && indentOf(line) < 4 && (under.all { it == '=' } || under.all { it == '-' })) {
                    paragraph(text.joinToString("\n") { it.trim() }, place, if (under[0] == '=') "Heading 1" else "Heading 2")
                    return i + 1
                }
                if (startsBlock(line) || isTable(lines, i)) break
            }
            text += line.trimStart()
            i++
        }
        paragraph(text.joinToString("\n").trimEnd(), place, place.style)
        return i
    }

    private fun fenced(lines: List<String>, from: Int, mark: String, place: Place): Int {
        val indent = indentOf(lines[from])
        val info = lines[from].trim().substring(mark.length).trim()
        val code = ArrayList<String>()
        var i = from + 1
        while (i < lines.size) {
            val line = lines[i++]
            if (fenceOf(line)?.startsWith(mark) == true && line.trim().all { it == mark[0] }) break
            code += cut(line, indent)
        }
        if (info == "math") equation(code.joinToString(" ").trim(), place) else code(code, place, CodeLanguages.stored(info.takeWhile { !it.isWhitespace() && it !in "{,:" }))
        return i
    }

    /** One paragraph for each line, as the Code style has it. */
    private fun code(code: List<String>, place: Place, language: String? = null) {
        for (line in code.ifEmpty { listOf("") }) add(TextBuilder().apply { append(line.replace(CharFormat.OBJECT.toString(), ""), CharFormat.Plain) }.build(format(place, BuiltInStyles.CODE).copy(code = language)))
    }

    private fun formula(lines: List<String>, from: Int, place: Place): Int {
        val first = lines[from].trim().removePrefix("$$")
        if (first.endsWith("$$") && first.length > 2) { equation(first.removeSuffix("$$").trim(), place); return from + 1 }
        val end = (from + 1 until lines.size).firstOrNull { lines[it].trimEnd().endsWith("$$") }
        if (end == null) { paragraph(lines[from], place, place.style); return from + 1 }
        equation((listOf(first) + lines.subList(from + 1, end) + lines[end].trimEnd().removeSuffix("$$")).joinToString("\n").trim(), place)
        return end + 1
    }

    private fun equation(latex: String, place: Place) {
        if (latex.isEmpty()) return
        add(TextBuilder().apply { appendObject(CharFormat(equation = latex)) }.build(format(place, place.style).copy(align = Align.CENTER)))
    }

    private fun quote(lines: List<String>, from: Int, place: Place): Int {
        val inside = ArrayList<String>()
        var i = from
        while (i < lines.size) {
            val line = lines[i]
            val text = line.trimStart()
            if (text.startsWith(">") && indentOf(line) < 4) inside += text.drop(1).removePrefix(" ")
            // A paragraph may go on without its sign.
            else if (inside.isNotEmpty() && inside.last().isNotBlank() && !startsBlock(line)) inside += line
            else break
            i++
        }
        val alert = inside.firstOrNull { it.isNotBlank() }?.trim()?.uppercase()?.takeIf { it.startsWith("[!") && it.endsWith("]") }?.substring(2)?.dropLast(1)
        if (alert != null && alert in ALERTS) {
            val inner = Place("Callout", place.level, place.indent)
            // The app has one kind of callout; the word keeps the others apart.
            if (alert != "NOTE") add(TextBuilder().apply { append(alert.lowercase().replaceFirstChar { it.uppercaseChar() }, CharFormat(bold = true)) }.build(format(inner, "Callout")))
            blocks(inside.drop(inside.indexOfFirst { it.isNotBlank() } + 1), inner)
        } else {
            blocks(inside, Place("Quote", place.level, place.indent).also { it.item = place.item; place.item = null })
        }
        return i
    }

    private fun list(lines: List<String>, from: Int, place: Place): Int {
        val first = markerOf(lines[from])!!
        // Lists inside a list are its deeper levels.
        val listId = place.listId ?: newBlockId()
        val level = place.level.coerceAtMost(8)
        var i = from
        var start = first.number.takeIf { first.kind == ListKind.NUMBER && it != 1 }
        while (i < lines.size) {
            val marker = markerOf(lines[i]) ?: break
            val sameKind = (marker.kind == ListKind.NUMBER) == (first.kind == ListKind.NUMBER)
            if (!sameKind || marker.sign != first.sign) break
            val inside = arrayListOf(marker.rest)
            i++
            while (i < lines.size) {
                val line = lines[i]
                if (line.isBlank()) {
                    val next = (i until lines.size).firstOrNull { lines[it].isNotBlank() } ?: lines.size
                    if (next == lines.size || indentOf(lines[next]) < marker.content || inside.all { it.isBlank() }) break
                    inside += ""
                } else if (indentOf(line) >= marker.content) {
                    inside += cut(line, marker.content)
                } else if (inside.last().isNotBlank() && !startsBlock(line) && markerOf(line) == null) {
                    inside += line.trimStart()
                } else {
                    break
                }
                i++
            }
            val look = if (marker.kind == ListKind.NUMBER && marker.sign == ')') "1)" else if (marker.kind == ListKind.NUMBER && level > 0) "1." else null
            val inner = Place(place.style, level + 1, LIST_STEP * (level + 1), listId)
            inner.item = ListItem(marker.kind, level, listId, look.takeIf { it != defaultMarker(marker.kind, level) }, start, marker.checked == true)
            start = null
            blocks(inside, inner)
            if (inner.item != null) add(Paragraph(format = format(inner, place.style)))
            // Blank lines between items do not end the list.
            val next = (i until lines.size).firstOrNull { lines[it].isNotBlank() } ?: break
            if (next > i && markerOf(lines[next])?.let { it.sign == first.sign && (it.kind == ListKind.NUMBER) == (first.kind == ListKind.NUMBER) } != true) break
            i = next
        }
        return i
    }

    private fun html(lines: List<String>, from: Int): Int {
        var i = from
        val source = StringBuilder()
        if (lines[from].trimStart().startsWith("<!--")) {
            while (i < lines.size) { val line = lines[i++]; if ("-->" in line) break }
            return i
        }
        while (i < lines.size && lines[i].isNotBlank()) source.append(lines[i++]).append('\n')
        val read = HtmlDocument.read(source.toString(), resource)
        read.media.values.forEach { notes.picture(it.bytes) }
        read.warnings.forEach(notes::warn)
        // A tag with nothing in it reads as an empty document, which is one empty paragraph.
        out += read.document.blocks.filter { it !is Paragraph || it.text.isNotEmpty() }
        return i
    }

    // Tables

    private fun cells(line: String): List<String> {
        val out = ArrayList<String>()
        val cell = StringBuilder()
        val text = line.trim().removePrefix("|")
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '\\' && text.getOrNull(i + 1) == '|') { cell.append('|'); i += 2; continue }
            if (c == '|') { out += cell.toString().trim(); cell.setLength(0) } else cell.append(c)
            i++
        }
        if (cell.isNotBlank() || !text.endsWith("|")) out += cell.toString().trim()
        return out
    }

    private fun isTable(lines: List<String>, i: Int): Boolean {
        val rule = lines.getOrNull(i + 1) ?: return false
        if ('|' !in lines[i] || '-' !in rule || rule.any { it !in "|:- \t" }) return false
        val marks = cells(rule)
        return marks.size == cells(lines[i]).size && marks.all { m -> m.isNotEmpty() && m.trim(':').let { it.isNotEmpty() && it.all { c -> c == '-' } } }
    }

    private fun table(lines: List<String>, from: Int): Int {
        val head = cells(lines[from])
        val aligns = cells(lines[from + 1]).map { m -> if (m.startsWith(":") && m.endsWith(":")) Align.CENTER else if (m.endsWith(":")) Align.END else if (m.startsWith(":")) Align.START else null }
        val rows = arrayListOf(head)
        var i = from + 2
        while (i < lines.size && lines[i].isNotBlank() && (!startsBlock(lines[i]) || lines[i].trimStart().startsWith("|"))) rows += cells(lines[i++])
        val room = PageSetup().contentWidth
        // Wide columns for those with more to say, but none too narrow to read.
        val words = head.indices.map { c -> rows.maxOf { it.getOrNull(c)?.length ?: 0 }.coerceIn(6, 40).toFloat() }
        out += TableBlock(
            columns = words.map { hundredths(room * it / words.sum()) },
            rows = rows.mapIndexed { r, row ->
                TableRow(header = r == 0, cells = head.indices.map { c ->
                    val format = ParagraphFormat(align = aligns[c], spaceAfter = 0f, lineSpacing = 1f)
                    TableCell(blocks = listOf(inlineOnly(row.getOrNull(c).orEmpty(), format, if (r == 0) CharFormat(bold = true) else CharFormat.Plain)))
                })
            },
        )
        return i
    }

    private fun inlineOnly(text: String, format: ParagraphFormat, under: CharFormat): Paragraph {
        val builder = TextBuilder()
        for (piece in inline(text)) when (piece) {
            is Inline.Text -> builder.append(piece.text, under.with(piece.format))
            is Inline.Picture -> { builder.append(piece.alt.ifEmpty { "Picture" }, under.copy(link = safe(piece.source))); notes.warn("Pictures inside table cells were turned into links.") }
        }
        return builder.build(format)
    }

    // Paragraphs

    private fun inline(text: String) = MarkdownInline(text, references, noteLines.keys).read()

    private fun safe(address: String): String? = address.takeIf { a -> a.isNotBlank() && listOf("javascript:", "vbscript:", "data:").none { a.trim().startsWith(it, ignoreCase = true) } }

    private fun format(place: Place, style: String?): ParagraphFormat {
        val item = place.item
        place.item = null
        val format = if (style == null) ParagraphFormat() else ParagraphFormat(style)
        return if (item != null) format.copy(list = item) else format.copy(indentStart = place.indent)
    }

    private fun paragraph(text: String, place: Place, style: String?) {
        val builder = TextBuilder()
        var alone = true
        for (piece in inline(text)) when (piece) {
            is Inline.Text -> builder.append(piece.text, piece.format.link?.let { piece.format.copy(link = safe(it)) } ?: piece.format)
            is Inline.Picture -> {
                val picture = picture(piece)
                if (picture == null) {
                    builder.append(piece.alt.ifEmpty { "Picture" }, CharFormat(link = safe(piece.source)))
                } else {
                    builder.trimEnd()
                    if (!builder.isEmpty) add(builder.build(format(place, style)))
                    builder.clear()
                    out += picture
                    alone = false
                }
            }
        }
        if (!builder.isEmpty && (alone || builder.build().text.isNotBlank())) add(builder.build(format(place, style)))
    }

    private fun add(paragraph: Paragraph) { out += paragraph }

    private fun picture(piece: Inline.Picture): ImageBlock? {
        val bytes = DataAddress.bytes(piece.source) ?: if (piece.source.startsWith("data:", ignoreCase = true)) null else resource(piece.source)
        val stored = bytes?.let(notes::picture)
        if (stored == null) {
            notes.warn("Pictures that are only named in the text were turned into links.")
            return null
        }
        val (width, height) = stored.info.shownSize(PageSetup().contentWidth)
        return ImageBlock(sha256 = stored.sha256, extension = stored.info.extension, width = width, height = height, alt = piece.alt)
    }

    /** Links to headings, by the name GitHub gives them. */
    private fun links(blocks: List<Block>): List<Block> {
        val headings = HashMap<String, String>()
        for (block in blocks) if (block is Paragraph && block.format.style.startsWith("Heading ")) headings.getOrPut(headingName(block.text)) { block.id }
        fun paragraph(p: Paragraph): Paragraph {
            if (p.spans.none { it.format.link?.startsWith("#") == true }) return p
            return p.copy(spans = p.spans.mapNotNull { span ->
                val link = span.format.link?.takeIf { it.startsWith("#") } ?: return@mapNotNull span
                val format = span.format.copy(link = headings[link.substring(1).lowercase()]?.let { "#$it" })
                if (format.isPlain) null else span.copy(format = format)
            })
        }
        return blocks.map { block ->
            when (block) {
                is Paragraph -> paragraph(block)
                is TableBlock -> block.copy(rows = block.rows.map { row -> row.copy(cells = row.cells.map { cell -> cell.copy(blocks = cell.blocks.map(::paragraph)) }) })
                else -> block
            }
        }
    }

    companion object {
        private const val MAX_DEPTH = 40
        private val ALERTS = setOf("NOTE", "TIP", "IMPORTANT", "WARNING", "CAUTION")
        private val HTML_BLOCKS = setOf("div", "p", "table", "ul", "ol", "h1", "h2", "h3", "h4", "h5", "h6", "img", "figure", "hr", "center", "details", "section", "blockquote", "pre", "dl")

        /** The anchor GitHub makes of a heading. */
        fun headingName(text: String): String = text.trim().lowercase().filter { it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_' }.replace(' ', '-')
    }
}
