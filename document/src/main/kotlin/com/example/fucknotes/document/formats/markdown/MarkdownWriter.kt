package com.example.fucknotes.document.formats.markdown

import com.example.fucknotes.document.Align
import com.example.fucknotes.document.Block
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ContentsBlock
import com.example.fucknotes.document.DividerBlock
import com.example.fucknotes.document.Field
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.PageBreakBlock
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.Script
import com.example.fucknotes.document.Span
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.Underline
import com.example.fucknotes.document.formats.FontNames
import com.example.fucknotes.document.formats.ListCounter
import com.example.fucknotes.document.formats.TextBuilder
import com.example.fucknotes.document.formats.runs
import com.example.fucknotes.document.formats.shownMarker

/** Writes GitHub's Markdown. What it has no sign for, such as fonts and colours, is left out. */
internal class MarkdownWriter(private val document: RichDocument, private val picture: (ImageBlock) -> String) {
    private val out = StringBuilder()
    private val counter = ListCounter()
    private val notes = ArrayList<String>()
    private val headings = HashMap<String, String>()

    fun write(): String {
        for (block in document.blocks) if (block is Paragraph && level(block) > 0) headings[block.id] = MarkdownReader.headingName(block.text)
        var i = 0
        val blocks = document.blocks
        while (i < blocks.size) {
            val block = blocks[i]
            if (block is Paragraph) {
                var end = i + 1
                val kind = kind(block)
                if (kind != Kind.TEXT) while (end < blocks.size && (blocks[end] as? Paragraph)?.let { kind(it) == kind && it.format.code == block.format.code } == true) end++
                @Suppress("UNCHECKED_CAST")
                group(kind, blocks.subList(i, end) as List<Paragraph>)
                i = end
            } else {
                block(block)
                i++
            }
        }
        // Notes may not have notes of their own, so this list is complete.
        notes.toList().forEachIndexed { n, id ->
            val paragraphs = document.footnotes[id].orEmpty().map { text(it) }.filter { it.isNotBlank() }
            out.append("[^${n + 1}]: ").append(paragraphs.joinToString("\n\n    ") { it.replace("\n", "\n    ") }).append("\n\n")
        }
        return out.toString().trimEnd() + "\n"
    }

    private enum class Kind { TEXT, LIST, CODE, QUOTE, CALLOUT }

    private fun kind(p: Paragraph): Kind = when {
        p.format.list != null -> Kind.LIST
        p.format.style == "Code" -> Kind.CODE
        p.format.style == "Quote" -> Kind.QUOTE
        p.format.style == "Callout" -> Kind.CALLOUT
        else -> Kind.TEXT
    }

    private fun level(p: Paragraph): Int = if (p.format.list != null) 0 else if (p.format.style == "Title") 1 else document.style(p.format.style).outline.coerceIn(0, 6)

    private fun group(kind: Kind, paragraphs: List<Paragraph>) {
        when (kind) {
            Kind.TEXT -> plain(paragraphs[0])
            Kind.LIST -> list(paragraphs)
            Kind.CODE -> {
                val lines = paragraphs.flatMap { it.text.replace(CharFormat.OBJECT.toString(), "").split('\n') }
                // The fence must be longer than any inside.
                val fence = "`".repeat(maxOf(3, lines.maxOf { line -> line.trimStart().takeWhile { it == '`' }.length + 1 }))
                out.append(fence).append(paragraphs[0].format.code.orEmpty()).append('\n').append(lines.joinToString("\n")).append('\n').append(fence).append("\n\n")
            }
            Kind.QUOTE -> quoted(paragraphs)
            Kind.CALLOUT -> { out.append("> [!NOTE]\n"); quoted(paragraphs) }
        }
    }

    private fun plain(p: Paragraph) {
        // An empty line has no sign; the space between paragraphs is there anyway.
        if (p.text.isBlank()) return
        val equation = p.spans.singleOrNull()?.format?.equation
        if (equation != null && p.text.length == 1) { out.append("$$\n").append(equation.trim()).append("\n$$\n\n"); return }
        val level = level(p)
        if (level > 0) out.append("#".repeat(level)).append(' ').append(text(p).replace("\\\n", " ").replace('\n', ' ')) else out.append(text(p))
        out.append("\n\n")
    }

    private fun quoted(paragraphs: List<Paragraph>) {
        val texts = paragraphs.filter { it.text.isNotBlank() }.map { p -> text(p).split('\n').joinToString("\n") { "> $it" } }
        out.append(texts.joinToString("\n>\n")).append("\n\n")
    }

    private fun list(items: List<Paragraph>) {
        /** Width of the text column of each open level. */
        val columns = ArrayList<Int>()
        val lists = ArrayList<String>()
        var bullet = 0
        for (p in items) {
            val item = p.format.list!!
            val number = counter.next(item)
            // Markdown can only go one level deeper at a time.
            val depth = minOf(item.level, columns.size)
            while (columns.size > depth) columns.removeAt(columns.lastIndex)
            val key = "${item.kind == ListKind.NUMBER}${item.listId}"
            if (depth < lists.size) {
                if (lists[depth] != key) {
                    // Two lists in a row would run together: another sign, or a comment, parts them.
                    if (item.kind == ListKind.NUMBER) out.append(" ".repeat(columns.lastOrNull() ?: 0)).append("<!-- -->\n") else bullet++
                }
                while (lists.size > depth) lists.removeAt(lists.lastIndex)
            }
            lists += key
            val sign = when (item.kind) {
                ListKind.NUMBER -> "${number[item.level.coerceIn(0, 8)]}${if (item.shownMarker == "1)") ")" else "."} "
                else -> "${"-*+"[bullet % 3]} "
            }
            val indent = columns.lastOrNull() ?: 0
            val text = text(p).replace("\n", "\n" + " ".repeat(indent + sign.length))
            out.append(" ".repeat(indent)).append(sign)
            if (item.kind == ListKind.CHECK) out.append(if (item.checked) "[x] " else "[ ] ")
            val level = level(p.copy(format = p.format.copy(list = null)))
            if (level > 0) out.append("#".repeat(level)).append(' ')
            out.append(text).append('\n')
            columns += indent + sign.length
        }
        out.append('\n')
    }

    private fun block(block: Block) {
        when (block) {
            is Paragraph -> Unit
            is ImageBlock -> {
                out.append("![").append(escaped(block.alt.replace('\n', ' '))).append("](").append(address(picture(block))).append(")\n\n")
                if (block.caption.isNotEmpty()) out.append(text(Paragraph(text = block.caption, spans = listOf(Span(0, block.caption.length, CharFormat(italic = true)))))).append("\n\n")
            }
            is DividerBlock -> out.append("---\n\n")
            is PageBreakBlock -> out.append("<div style=\"page-break-after: always\"></div>\n\n")
            is TableBlock -> table(block)
            is ContentsBlock -> {
                if (block.title.isNotEmpty()) out.append("**").append(escaped(block.title)).append("**\n\n")
                val entries = document.blocks.filterIsInstance<Paragraph>().filter { it.format.style != "Title" && level(it) in 1..block.maxLevel && it.text.isNotBlank() }
                val top = entries.minOfOrNull(::level) ?: return
                for (p in entries) out.append("  ".repeat(level(p) - top)).append("- [").append(escaped(p.text.replace(CharFormat.OBJECT.toString(), "").replace('\n', ' '))).append("](#").append(headings[p.id]).append(")\n")
                out.append('\n')
            }
        }
    }

    private fun table(table: TableBlock) {
        val count = table.columns.size.coerceAtLeast(1)
        /** Places that merged cells cover are blank: Markdown cannot merge. */
        val until = IntArray(count)
        val aligns = arrayOfNulls<Align>(count)
        val rows = table.rows.mapIndexed { r, row ->
            val line = Array(count) { "" }
            var column = 0
            for (cell in row.cells) {
                while (column < count && until[column] > r) column++
                if (column >= count) break
                val header = row.header || r == 0
                line[column] = cell.blocks.filter { it.text.isNotEmpty() }.joinToString("<br>") { p ->
                    // Heads of tables are bold as they are.
                    val shown = if (!header) p else p.copy(spans = p.spans.map { it.copy(format = it.format.copy(bold = null)) }.filter { !it.format.isPlain })
                    text(shown).replace("\\\n", "<br>").replace("\n", "<br>").replace("|", "\\|")
                }
                if (r <= 1) aligns[column] = cell.blocks.firstOrNull()?.format?.align
                for (c in column until minOf(count, column + cell.columnSpan)) until[c] = r + cell.rowSpan
                column += cell.columnSpan
            }
            line.joinToString(" | ", "| ", " |")
        }
        if (rows.isEmpty()) return
        out.append(rows[0]).append('\n')
        out.append(aligns.joinToString(" | ", "| ", " |") { when (it) { Align.CENTER -> ":-:"; Align.END -> "--:"; Align.START -> ":--"; else -> "---" } }).append('\n')
        for (row in rows.drop(1)) out.append(row).append('\n')
        out.append('\n')
    }

    // Text

    /** The kinds of formatting Markdown can carry, from the outside in. */
    private enum class Mark(val sign: String, val tag: String) { BOLD("**", "strong"), ITALIC("*", "em"), STRIKE("~~", "del"), UNDER("", "u"), HIGH("", "mark"), SUPER("", "sup"), SUB("", "sub") }

    private class Run(val text: String, val marks: Set<Mark>, val link: String?, val code: Boolean, val literal: Boolean)

    private fun text(p: Paragraph): String {
        val runs = runs(p)
        val line = StringBuilder()
        val open = ArrayList<Pair<Mark, Boolean>>()
        var link: String? = null
        fun close(mark: Pair<Mark, Boolean>) { line.append(if (mark.second) "</${mark.first.tag}>" else mark.first.sign) }
        for ((i, run) in runs.withIndex()) {
            if (run.link != link) {
                while (open.isNotEmpty()) close(open.removeAt(open.lastIndex))
                if (link != null) line.append("](").append(address(link!!)).append(')')
                if (run.link != null) line.append('[')
                link = run.link
            }
            while (open.any { it.first !in run.marks }) close(open.removeAt(open.lastIndex))
            for (mark in Mark.entries) if (mark in run.marks && open.none { it.first == mark }) {
                val asTag = mark.sign.isEmpty() || !signsWork(runs, i, mark, link)
                line.append(if (asTag) "<${mark.tag}>" else mark.sign)
                open += mark to asTag
            }
            line.append(if (run.literal) run.text else if (run.code) code(run.text) else escaped(run.text))
        }
        while (open.isNotEmpty()) close(open.removeAt(open.lastIndex))
        if (link != null) line.append("](").append(address(link!!)).append(')')
        return startEscaped(line.toString())
    }

    /** Runs whose edges have no spaces inside marks, which Markdown would not take for marks. */
    private fun runs(p: Paragraph): List<Run> {
        val out = ArrayList<Run>()
        p.runs { text, format ->
            val link = format.link?.takeIf { it.isNotBlank() }?.let { l -> if (l.startsWith("#")) headings[l.substring(1)]?.let { "#$it" } else l }
            val marks = buildSet {
                if (format.bold == true) add(Mark.BOLD)
                if (format.italic == true) add(Mark.ITALIC)
                if (format.strike == true) add(Mark.STRIKE)
                if (format.underline != null && format.underline != Underline.NONE) add(Mark.UNDER)
                if ((format.highlight ?: 0) != 0) add(Mark.HIGH)
                if (format.script == Script.SUPER) add(Mark.SUPER)
                if (format.script == Script.SUB) add(Mark.SUB)
            }
            val footnote = format.footnote
            when {
                format.equation != null -> out += Run("$" + format.equation.trim().replace('\n', ' ') + "$", marks, link, code = false, literal = true)
                format.field != null -> if (format.field == Field.DATE) out += Run(java.time.LocalDate.now().toString(), marks, link, code = false, literal = false)
                else -> {
                    val words = text.replace(CharFormat.OBJECT.toString(), "")
                    val code = format.font != null && FontNames.generic(format.font) == "monospace"
                    if (words.isBlank()) { if (words.isNotEmpty()) out += Run(words, emptySet(), link, code = false, literal = false) } else {
                        val start = words.length - words.trimStart().length
                        val end = words.trimEnd().length
                        if (start > 0) out += Run(words.substring(0, start), emptySet(), link, code = false, literal = false)
                        out += Run(words.substring(start, end), marks, link, code && '\n' !in words, literal = false)
                        if (end < words.length) out += Run(words.substring(end), emptySet(), link, code = false, literal = false)
                    }
                    if (footnote != null) { notes += footnote; out += Run("[^${notes.size}]", emptySet(), null, code = false, literal = true) }
                }
            }
        }
        return bridged(out)
    }

    /** Spaces between two runs with the same marks take them too: "**a b**", not "**a** **b**". */
    private fun bridged(runs: List<Run>): List<Run> = runs.mapIndexed { i, run ->
        val before = runs.getOrNull(i - 1)
        val after = runs.getOrNull(i + 1)
        if (run.text.isBlank() && !run.literal && before != null && after != null && before.link == run.link && after.link == run.link) {
            Run(run.text, before.marks intersect after.marks, run.link, code = false, literal = false)
        } else {
            run
        }
    }

    /**
     * Whether emphasis signs around the stretch that starts at [from] will be read as such. Next to
     * letters on one side and punctuation on the other they are not, and tags take their place.
     */
    private fun signsWork(runs: List<Run>, from: Int, mark: Mark, link: String?): Boolean {
        var to = from
        while (to + 1 < runs.size && mark in runs[to + 1].marks && runs[to + 1].link == link) to++
        fun plain(c: Char?) = c != null && c.isLetterOrDigit()
        val before = runs.getOrNull(from - 1)?.takeIf { it.link == link }?.text?.lastOrNull()
        val after = runs.getOrNull(to + 1)?.takeIf { it.link == link }?.text?.firstOrNull()
        val first = runs[from].text.first()
        val last = runs[to].text.last()
        // Inside the signs come those of deeper marks; only bold and italic share a sign and count as one.
        fun bare(run: Run) = !run.code && !run.literal && run.marks.none { it > mark && it != Mark.ITALIC }
        val opens = before == null || before.isWhitespace() || plain(first) && bare(runs[from])
        val closes = after == null || after.isWhitespace() || plain(last) && bare(runs[to])
        // Signs right beside other signs are counted together; only the simplest cases stay clear.
        val crowded = runs.getOrNull(from - 1)?.marks?.any { it.sign.isNotEmpty() } == true && before?.isWhitespace() == false ||
            runs.getOrNull(to + 1)?.marks?.any { it.sign.isNotEmpty() } == true && after?.isWhitespace() == false
        val nested = (from..to).any { i -> (runs[i].marks - mark).any { other -> other.sign.isNotEmpty() && !(from..to).all { other in runs[it].marks } } }
        return opens && closes && !crowded && !nested
    }

    private fun code(text: String): String {
        var longest = 0
        var run = 0
        for (c in text) { if (c == '`') { run++; longest = maxOf(longest, run) } else run = 0 }
        val ticks = "`".repeat(longest + 1)
        val pad = if (text.startsWith('`') || text.endsWith('`')) " " else ""
        return "$ticks$pad$text$pad$ticks"
    }

    private fun escaped(text: String): String = buildString(text.length + 8) {
        for (i in text.indices) {
            val c = text[i]
            when {
                c == '\n' -> append("\\\n")
                c in "\\`*_[]<~$" -> append('\\').append(c)
                c == '&' && text.getOrNull(i + 1).let { it == '#' || it?.isLetter() == true } -> append("\\&")
                // Bare addresses would turn into links.
                (c == 'h' || c == 'w') && (text.startsWith("http", i) || text.startsWith("www.", i)) && (i == 0 || !text[i - 1].isLetterOrDigit()) ->
                    if (c == 'h') append("&#104;") else append("&#119;")
                else -> append(c)
            }
        }
    }

    /** Signs that mean something at the start of a line only. */
    private fun startEscaped(text: String): String = text.split('\n').joinToString("\n") { line ->
        val start = line.trimStart(' ', '\t')
        // Spaces at the start of a line are not shown, and four of them would make it code.
        val c = start.firstOrNull()
        val digits = start.takeWhile { it.isDigit() }
        when {
            c == null -> line.trim(' ', '\t')
            c == '#' || c == '>' || c == '=' || (c == '-' || c == '+') -> "\\$start"
            c == '|' -> "\\$start"
            digits.isNotEmpty() && start.getOrNull(digits.length).let { it == '.' || it == ')' } -> digits + "\\" + start.substring(digits.length)
            else -> start
        }
    }

    private fun address(target: String): String =
        if (target.any { it.isWhitespace() || it == '(' || it == ')' || it == '<' }) "<" + target.replace("<", "%3C").replace(">", "%3E").replace('\n', ' ') + ">" else target
}
