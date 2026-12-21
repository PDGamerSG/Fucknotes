package com.example.fucknotes.document.ui.engine

import com.example.fucknotes.document.edit.length
import com.example.fucknotes.document.formats.latex.MathSymbols

/** What an equation is made of, before anything has a size. */
internal sealed interface MathNode {
    data class Row(val items: List<MathNode>) : MathNode
    data class Glyph(val text: String, val kind: Kind, val italic: Boolean = false, val bold: Boolean = false) : MathNode
    data class Words(val text: String, val italic: Boolean = false, val bold: Boolean = false) : MathNode
    data class Fraction(val top: MathNode, val bottom: MathNode, val bar: Boolean = true) : MathNode
    data class Root(val body: MathNode, val index: MathNode?) : MathNode
    /** [stacked] puts them over and under the base, whatever it is. */
    data class Scripts(val base: MathNode, val above: MathNode?, val below: MathNode?, val stacked: Boolean = false) : MathNode
    /** Sums, products, limits: what is above and below them stands over and under, integrals beside. */
    data class Operator(val text: String, val large: Boolean, val stacked: Boolean) : MathNode
    data class Matrix(val rows: List<List<MathNode>>, val open: String, val close: String, val columns: Columns = Columns.CENTERED) : MathNode
    data class Fence(val open: String, val body: MathNode, val close: String) : MathNode
    data class Accent(val mark: Mark, val body: MathNode) : MathNode
    /** In ems. */
    data class Space(val width: Float) : MathNode

    enum class Kind { ORDINARY, BINARY, RELATION, OPEN, CLOSE, PUNCTUATION }
    enum class Mark { BAR, HAT, TILDE, VECTOR, DOT, DOUBLE_DOT, TRIPLE_DOT, CHECK, BREVE, ACUTE, GRAVE, RING, UNDERLINE, OVERBRACE, UNDERBRACE }
    /** Pairs meet at the sign the lines are aligned by. */
    enum class Columns { CENTERED, LEFT, PAIRS }
}

/**
 * The part of LaTeX people write in notes. It never fails: a command it does not know shows as
 * written, and a missing brace closes itself. The names come from [MathSymbols], as in Word files.
 */
internal class EquationParser(private val source: String) {
    private var at = 0
    /** Groups inside groups. Past a depth nobody writes, braces are only signs, or a hostile formula would exhaust the stack. */
    private var depth = 0

    fun parse(): MathNode {
        val items = ArrayList<MathNode>()
        while (at < source.length) {
            items += row { false }
            // A closing brace too many must not end the equation there.
            if (at < source.length) at++
        }
        return MathNode.Row(items)
    }

    private fun row(stop: () -> Boolean): MathNode.Row {
        val items = ArrayList<MathNode>()
        var stacked = 0
        while (at < source.length && source[at] != '}' && !stop()) {
            val c = source[at]
            if (c != '^' && c != '_') stacked = 0
            if (isCommand("over")) {
                at += 5
                if (depth >= DEEPEST) continue
                depth++
                return MathNode.Row(listOf(MathNode.Fraction(MathNode.Row(items), row(stop)))).also { depth-- }
            }
            if ((c == '^' || c == '_') && stacked++ < DEEPEST) {
                val base = items.removeLastOrNull() ?: MathNode.Row(emptyList())
                items += scripts(base)
            } else if (c == '\'') {
                var count = 0
                while (source.getOrNull(at) == '\'') { count++; at++ }
                val prime = MathNode.Glyph("\u2032".repeat(count), MathNode.Kind.ORDINARY)
                val base = items.removeLastOrNull() ?: MathNode.Row(emptyList())
                val rest = if (source.getOrNull(at) == '^' || source.getOrNull(at) == '_') scripts(base) as MathNode.Scripts else MathNode.Scripts(base, null, null)
                items += rest.copy(above = MathNode.Row(listOfNotNull(prime, rest.above)))
            } else atom()?.let { items += it }
        }
        return MathNode.Row(items)
    }

    private fun isCommand(name: String) = source.startsWith("\\" + name, at) && source.getOrNull(at + 1 + name.length)?.isLetter() != true

    private fun scripts(base: MathNode): MathNode {
        var above: MathNode? = null
        var below: MathNode? = null
        while (at < source.length) {
            val c = source[at]
            if (c == '^' && above == null) { at++; above = argument() }
            else if (c == '_' && below == null) { at++; below = argument() }
            else break
        }
        if (above == null && below == null) at++
        return MathNode.Scripts(base, above, below, stacked = base is MathNode.Accent && (base.mark == MathNode.Mark.OVERBRACE || base.mark == MathNode.Mark.UNDERBRACE))
    }

    private fun skipSpace() { while (at < source.length && source[at].isWhitespace()) at++ }

    /** What a command takes: a group in braces, or the next single thing. */
    private fun argument(): MathNode {
        skipSpace()
        if (at >= source.length) return MathNode.Row(emptyList())
        if (source[at] == '{') return group()
        return atom() ?: MathNode.Row(emptyList())
    }

    private fun group(): MathNode {
        at++
        val body = row { false }
        if (source.getOrNull(at) == '}') at++
        return body
    }

    /** The plain letters in braces. */
    private fun name(): String {
        skipSpace()
        if (source.getOrNull(at) != '{') return ""
        var depth = 1
        val start = ++at
        while (at < source.length) {
            if (source[at] == '{') depth++
            if (source[at] == '}' && --depth == 0) break
            at++
        }
        return source.substring(start, at).also { if (at < source.length) at++ }
    }

    private fun atom(): MathNode? {
        if (depth >= DEEPEST) return plain(source[at++])
        depth++
        return next().also { depth-- }
    }

    private fun next(): MathNode? {
        val c = source[at]
        return when {
            c.isWhitespace() -> { at++; null }
            c == '{' -> group()
            c == '\\' -> command()
            c == '~' -> { at++; MathNode.Space(0.33f) }
            c == '&' -> { at++; null }
            // The rest of the line is a remark.
            c == '%' -> { while (at < source.length && source[at] != '\n') at++; null }
            c.isDigit() -> {
                val start = at
                while (at < source.length && (source[at].isDigit() || source[at] == '.' && source.getOrNull(at + 1)?.isDigit() == true)) at++
                MathNode.Glyph(source.substring(start, at), MathNode.Kind.ORDINARY)
            }
            else -> { at++; plain(c) }
        }
    }

    private fun plain(c: Char): MathNode = when (c) {
        '+' , '*' -> MathNode.Glyph(if (c == '*') "\u2217" else "+", MathNode.Kind.BINARY)
        '-' -> MathNode.Glyph("\u2212", MathNode.Kind.BINARY)
        '=', '<', '>', ':' -> MathNode.Glyph(c.toString(), MathNode.Kind.RELATION)
        '(', '[' -> MathNode.Glyph(c.toString(), MathNode.Kind.OPEN)
        ')', ']', '!' -> MathNode.Glyph(c.toString(), MathNode.Kind.CLOSE)
        ',', ';' -> MathNode.Glyph(c.toString(), MathNode.Kind.PUNCTUATION)
        else -> MathNode.Glyph(c.toString(), MathNode.Kind.ORDINARY, italic = c.isLetter() && c.code < 0x250)
    }

    private fun command(): MathNode? {
        at++
        if (at >= source.length) return MathNode.Words("\\")
        if (!source[at].isLetter()) {
            return when (val c = source[at++]) {
                ',' -> MathNode.Space(0.167f)
                ':', '>' -> MathNode.Space(0.222f)
                ';' -> MathNode.Space(0.278f)
                ' ' -> MathNode.Space(0.33f)
                '!' -> MathNode.Space(-0.167f)
                '\\' -> null
                '{' -> MathNode.Glyph("{", MathNode.Kind.OPEN)
                '}' -> MathNode.Glyph("}", MathNode.Kind.CLOSE)
                '|' -> MathNode.Glyph("\u2016", MathNode.Kind.ORDINARY)
                else -> MathNode.Glyph(c.toString(), MathNode.Kind.ORDINARY)
            }
        }
        val start = at
        while (at < source.length && source[at].isLetter()) at++
        val name = source.substring(start, at)
        MathSymbols.byCommand[name]?.let { return sign(it) }
        MathSymbols.big[name]?.let { return limits(MathNode.Operator(it, large = true, stacked = it !in INTEGRALS)) }
        if (name in MathSymbols.functions) return limits(MathNode.Operator(name, large = false, stacked = name in MathSymbols.limitFunctions))
        marks[name]?.let { return MathNode.Accent(it, argument()) }
        return when (name) {
            "frac", "dfrac", "tfrac", "cfrac" -> MathNode.Fraction(argument(), argument())
            "binom", "dbinom", "tbinom" -> MathNode.Fence("(", MathNode.Fraction(argument(), argument(), bar = false), ")")
            "genfrac" -> {
                val open = name(); val close = name(); val line = name(); name()
                MathNode.Fence(open, MathNode.Fraction(argument(), argument(), bar = !line.startsWith("0")), close)
            }
            "sqrt" -> {
                skipSpace()
                val index = if (source.getOrNull(at) == '[') { at++; row { source[at] == ']' }.also { if (at < source.length) at++ } } else null
                MathNode.Root(argument(), index)
            }
            "overset", "stackrel" -> { val above = argument(); MathNode.Scripts(argument(), above, null, stacked = true) }
            "underset" -> { val below = argument(); MathNode.Scripts(argument(), null, below, stacked = true) }
            "text", "textrm", "textnormal", "mbox" -> MathNode.Words(words())
            "textbf" -> MathNode.Words(words(), bold = true)
            "textit" -> MathNode.Words(words(), italic = true)
            "operatorname" -> limits(MathNode.Operator(name(), large = false, stacked = false))
            "mathrm", "mathsf", "mathtt" -> faced(argument()) { it.copy(italic = false) }
            "mathbf" -> faced(argument()) { it.copy(italic = false, bold = true) }
            "boldsymbol", "bm" -> faced(argument()) { it.copy(bold = true) }
            "mathit" -> faced(argument()) { it.copy(italic = true) }
            "mathbb" -> faced(argument()) { it.copy(text = inAlphabet(it.text, 0x1D538, "CℂHℍNℕPℙQℚRℝZℤ"), italic = false) }
            "mathcal", "mathscr" -> faced(argument()) { it.copy(text = inAlphabet(it.text, 0x1D49C, "BℬEℰFℱHℋIℐLℒMℳRℛeℯgℊoℴ"), italic = false) }
            "mathfrak" -> faced(argument()) { it.copy(text = inAlphabet(it.text, 0x1D504, "CℭHℌIℑRℜZℨ"), italic = false) }
            "left" -> fence()
            "right" -> { delimiter(); null }
            "big", "Big", "bigg", "Bigg", "bigl", "bigr", "Bigl", "Bigr", "middle", "displaystyle", "textstyle", "scriptstyle", "limits", "nolimits", "nonumber" -> null
            "quad" -> MathNode.Space(1f)
            "qquad" -> MathNode.Space(2f)
            "lbrace" -> MathNode.Glyph("{", MathNode.Kind.OPEN)
            "rbrace" -> MathNode.Glyph("}", MathNode.Kind.CLOSE)
            "begin" -> environment(name())
            "end" -> { name(); null }
            else -> MathNode.Words("\\$name")
        }
    }

    private fun sign(text: String): MathNode.Glyph {
        val c = text[0]
        val kind = when (c) {
            in BINARY -> MathNode.Kind.BINARY
            in ORDINARY -> MathNode.Kind.ORDINARY
            in "⟨⌊⌈" -> MathNode.Kind.OPEN
            in "⟩⌋⌉" -> MathNode.Kind.CLOSE
            // Arrows and comparisons, which is nearly all of the rest.
            in '\u2190'..'\u22FF', in '\u27F5'..'\u27FF', ':' -> MathNode.Kind.RELATION
            else -> MathNode.Kind.ORDINARY
        }
        return MathNode.Glyph(text, kind, italic = c in 'α'..'ω' || c in "ϑϕϖϱϵ")
    }

    /** \limits and \nolimits right after an operator say where its limits go. */
    private fun limits(operator: MathNode.Operator): MathNode.Operator {
        skipSpace()
        if (isCommand("limits")) { at += 7; return operator.copy(stacked = true) }
        if (isCommand("nolimits")) { at += 9; return operator.copy(stacked = false) }
        return operator
    }

    private fun words() = name().replace(ESCAPED, "$1")

    /** The letters of [node] in another face; what is not a letter stays as it is. */
    private fun faced(node: MathNode, change: (MathNode.Glyph) -> MathNode.Glyph): MathNode = when (node) {
        is MathNode.Glyph -> if (node.text[0].isLetterOrDigit()) change(node) else node
        is MathNode.Row -> MathNode.Row(node.items.map { faced(it, change) })
        is MathNode.Scripts -> node.copy(base = faced(node.base, change))
        else -> node
    }

    /** Letters from one of Unicode's alphabets for mathematics; [apart] lists those that had a place of their own before. */
    private fun inAlphabet(text: String, first: Int, apart: String): String = text.map { c ->
        val known = apart.indexOf(c)
        when {
            known >= 0 && known % 2 == 0 -> apart[known + 1].toString()
            c in 'A'..'Z' -> String(Character.toChars(first + (c - 'A')))
            c in 'a'..'z' -> String(Character.toChars(first + 26 + (c - 'a')))
            else -> c.toString()
        }
    }.joinToString("")

    private fun fence(): MathNode {
        val open = delimiter()
        val body = row { source.startsWith("\\right", at) && source.getOrNull(at + 6)?.isLetter() != true }
        var close = ""
        if (source.startsWith("\\right", at)) { at += 6; close = delimiter() }
        return MathNode.Fence(open, body, close)
    }

    private fun delimiter(): String {
        skipSpace()
        if (at >= source.length) return ""
        if (source[at] != '\\') return source[at++].toString().let { if (it == ".") "" else it }
        at++
        if (at < source.length && !source[at].isLetter()) return if (source[at++] == '|') "\u2016" else source[at - 1].toString()
        val start = at
        while (at < source.length && source[at].isLetter()) at++
        return when (val name = source.substring(start, at)) {
            "lbrace" -> "{"; "rbrace" -> "}"
            else -> MathSymbols.byCommand[name] ?: ""
        }
    }

    private fun environment(name: String): MathNode {
        if (name == "array") this.name()
        val rows = arrayListOf(ArrayList<MathNode>())
        while (at < source.length && !source.startsWith("\\end", at)) {
            rows.last() += row { source[at] == '&' || source.startsWith("\\\\", at) || source.startsWith("\\end", at) }
            when {
                source.getOrNull(at) == '&' || source.getOrNull(at) == '}' -> at++
                source.startsWith("\\\\", at) -> { at += 2; rows += ArrayList<MathNode>() }
            }
        }
        if (at < source.length) { at += 4; this.name() }
        if (rows.size > 1 && rows.last().all { it is MathNode.Row && it.items.isEmpty() }) rows.removeAt(rows.size - 1)
        val plain = name.trimEnd('*')
        val (open, close) = MathSymbols.grids[plain] ?: ("" to "")
        val columns = when (plain) {
            "cases" -> MathNode.Columns.LEFT
            "align", "aligned", "alignedat", "split", "eqnarray" -> MathNode.Columns.PAIRS
            else -> MathNode.Columns.CENTERED
        }
        return MathNode.Matrix(rows, open, close, columns)
    }

    private companion object {
        const val DEEPEST = 60
        const val INTEGRALS = "∫∬∭∮"
        const val BINARY = "×÷±∓⋅∗⋆∘∙⊕⊖⊗⊘⊙∪∩∖⊔⊓⊎∧∨†‡⋄"
        const val ORDINARY = "¬∀∃∄⊤⊥∅∞∂∇∠△□⋯⋮⋱"
        val ESCAPED = Regex("\\\\([ {}%$&#_])")
        val marks = mapOf("bar" to MathNode.Mark.BAR, "overline" to MathNode.Mark.BAR, "hat" to MathNode.Mark.HAT, "widehat" to MathNode.Mark.HAT,
            "tilde" to MathNode.Mark.TILDE, "widetilde" to MathNode.Mark.TILDE, "vec" to MathNode.Mark.VECTOR, "overrightarrow" to MathNode.Mark.VECTOR,
            "dot" to MathNode.Mark.DOT, "ddot" to MathNode.Mark.DOUBLE_DOT, "dddot" to MathNode.Mark.TRIPLE_DOT, "check" to MathNode.Mark.CHECK,
            "breve" to MathNode.Mark.BREVE, "acute" to MathNode.Mark.ACUTE, "grave" to MathNode.Mark.GRAVE, "mathring" to MathNode.Mark.RING,
            "underline" to MathNode.Mark.UNDERLINE, "overbrace" to MathNode.Mark.OVERBRACE, "underbrace" to MathNode.Mark.UNDERBRACE)
    }
}
