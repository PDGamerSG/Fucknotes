package com.example.fucknotes.document.formats.latex

import com.example.fucknotes.document.formats.latex.MathNode.*

/** Reads the part of LaTeX's math language that Word's equations can show. */
internal class LatexParser(private val source: String) {
    private var at = 0
    private var depth = 0

    /** Throws [UnsupportedMath] for what Word has no equal for, and for broken input. */
    fun parse(): MathNode {
        val row = row { false }
        skipSpace()
        if (at < source.length) fail("unmatched ${source[at]}")
        return row
    }

    private fun fail(what: String): Nothing = throw UnsupportedMath(what)

    private fun skipSpace() {
        while (at < source.length && (source[at].isWhitespace() || source[at] == '%')) {
            if (source[at] == '%') while (at < source.length && source[at] != '\n') at++ else at++
        }
    }

    private fun startsWith(text: String) = source.startsWith(text, at)

    /** Items up to a closing brace, a cell or row end, or where [end] says. */
    private fun row(end: () -> Boolean): MathNode {
        if (++depth > MAX_DEPTH) fail("too deep")
        val items = ArrayList<MathNode>()
        while (true) {
            skipSpace()
            if (at >= source.length || source[at] == '}' || source[at] == '&' || startsWith("\\\\") || end()) break
            if (startsWith("\\over") && command(peek = true) == "over") {
                at += 5
                val bottom = row(end)
                depth--
                return Row(listOf(Fraction(row(items), bottom)))
            }
            items += scripted(atom())
        }
        depth--
        return row(items)
    }

    private fun row(items: List<MathNode>): MathNode =
        Row(items.flatMap { if (it is Row) it.items else listOf(it) })

    private fun scripted(base: MathNode): MathNode {
        var sub: MathNode? = null
        var sup: MathNode? = null
        var beside = base is Symbol && base.face == "operatorname" && base.text !in MathSymbols.limitFunctions
        while (true) {
            skipSpace()
            when {
                startsWith("\\limits") -> { at += 7; beside = false }
                startsWith("\\nolimits") -> { at += 9; beside = true }
                at < source.length && source[at] == '_' && sub == null -> { at++; sub = argument() }
                at < source.length && source[at] == '^' && sup == null -> { at++; sup = argument() }
                at < source.length && source[at] == '\'' -> {
                    var primes = 0
                    while (at < source.length && source[at] == '\'') { primes++; at++ }
                    val marks = List(primes) { Symbol("′") }
                    skipSpace()
                    val more = if (at < source.length && source[at] == '^') { at++; listOf(argument()) } else emptyList()
                    if (sup != null) fail("double superscript")
                    sup = row(marks + more)
                }
                at < source.length && (source[at] == '_' || source[at] == '^') -> fail("double script")
                else -> break
            }
        }
        if (base is Big) return base.copy(sub = sub, sup = sup)
        if (sub == null && sup == null) return base
        val limits = base is Symbol && base.face == "operatorname" && !beside || base is Accent && base.command.endsWith("brace")
        if (limits) {
            // An exponent on max or lim stands beside it, only what is below goes under.
            return if (base is Accent) Limits(base, sub, sup) else if (sub == null) Scripts(base, null, sup) else Limits(base, sub, sup)
        }
        val alone = (base as? Row)?.items?.singleOrNull() as? Symbol
        return Scripts(alone?.takeIf { it.face != "operatorname" } ?: base, sub, sup)
    }

    private fun argument(): MathNode {
        skipSpace()
        if (at >= source.length) fail("missing argument")
        // Without braces an argument is one sign: x^10 is x to the one, and then a nought.
        return if (source[at] == '{') group() else if (source[at].isDigit()) Symbol(source[at++].toString()) else atom()
    }

    private fun group(): MathNode {
        skipSpace()
        if (at >= source.length || source[at] != '{') fail("missing brace")
        at++
        val row = row { false }
        if (at >= source.length || source[at] != '}') fail("missing brace")
        at++
        return row
    }

    /** The raw text between braces, for \text and environment names. */
    private fun rawGroup(): String {
        skipSpace()
        if (at >= source.length || source[at] != '{') fail("missing brace")
        val from = ++at
        var open = 1
        while (at < source.length) {
            when (source[at]) {
                '\\' -> at++
                '{' -> open++
                '}' -> if (--open == 0) return source.substring(from, at++)
            }
            at++
        }
        fail("missing brace")
    }

    private fun command(peek: Boolean = false): String {
        val from = at + 1
        if (from >= source.length) fail("lone backslash")
        var end = from
        while (end < source.length && source[end].isLetter() && source[end].code < 128) end++
        if (end == from) end++
        if (!peek) at = end
        return source.substring(from, end)
    }

    private fun atom(): MathNode {
        skipSpace()
        val c = source.getOrNull(at) ?: fail("missing argument")
        return when {
            c == '{' -> group()
            c == '\\' -> control(command())
            c == '^' || c == '_' -> Symbol("")
            c == '#' || c == '$' -> fail("$c")
            c == '~' -> { at++; Symbol(" ") }
            c.isDigit() || c == '.' && source.getOrNull(at + 1)?.isDigit() == true -> {
                val from = at
                while (at < source.length && (source[at].isDigit() || source[at] == '.' && source.getOrNull(at + 1)?.isDigit() == true)) at++
                Symbol(source.substring(from, at))
            }
            c.isHighSurrogate() && at + 1 < source.length -> { at += 2; Symbol(source.substring(at - 2, at)) }
            else -> { at++; Symbol(if (c == '-') "−" else if (c == '*') "∗" else c.toString()) }
        }
    }

    private fun control(name: String): MathNode {
        MathSymbols.byCommand[name]?.let { return Symbol(it) }
        MathSymbols.big[name]?.let { return Big(it, null, null) }
        MathSymbols.spaces[name]?.let { return Symbol(it) }
        if (name in MathSymbols.functions) return Symbol(name, "operatorname")
        if (name in MathSymbols.accents || name in MathSymbols.bars) return Accent(name, argument())
        if (name == "overrightarrow") return Accent("vec", argument())
        if (name == "bm") return face("boldsymbol")
        if (name in MathSymbols.faces) return face(name)
        return when (name) {
            "frac", "dfrac", "tfrac", "cfrac" -> Fraction(argument(), argument())
            "binom", "dbinom", "tbinom" -> Fence("(", ")", Fraction(argument(), argument(), line = false))
            "genfrac" -> {
                val open = rawGroup(); val close = rawGroup(); val line = rawGroup(); rawGroup()
                val fraction = Fraction(argument(), argument(), line = !line.startsWith("0"))
                if (open.isEmpty() && close.isEmpty()) fraction else Fence(open, close, fraction)
            }
            "sqrt" -> {
                skipSpace()
                val degree = if (source.getOrNull(at) == '[') {
                    at++
                    row { source[at] == ']' }.also { if (source.getOrNull(at) != ']') fail("missing bracket"); at++ }
                } else null
                Root(argument(), degree)
            }
            "text", "textrm", "textnormal", "mbox", "textbf", "textit" -> Words(rawGroup().replace(ESCAPED, "$1"))
            "left" -> fence()
            "begin" -> grid(rawGroup())
            "overset", "stackrel" -> { val over = argument(); Limits(argument(), null, over) }
            "underset" -> { val under = argument(); Limits(argument(), under, null) }
            "{", "}", "%", "$", "&", "#", "_" -> Symbol(name)
            "lbrace" -> Symbol("{")
            "rbrace" -> Symbol("}")
            "|" -> Symbol("‖")
            "nonumber", "displaystyle", "textstyle", "scriptstyle", "big", "Big", "bigg", "Bigg", "bigl", "bigr", "Bigl", "Bigr", "middle", "limits", "nolimits" -> Row(emptyList())
            else -> fail("\\$name")
        }
    }

    private fun face(name: String): MathNode {
        fun apply(node: MathNode): MathNode = when (node) {
            is Symbol -> if (node.text.any { it.isLetterOrDigit() }) node.copy(face = name) else node
            is Row -> Row(node.items.map(::apply))
            is Scripts -> node.copy(base = apply(node.base))
            else -> fail("\\$name")
        }
        val body = argument()
        if (name == "operatorname" || name == "mathrm") {
            // One upright word, such as a unit or a function name of the author's own.
            val letters = (body as? Row)?.items ?: listOf(body)
            if (letters.isNotEmpty() && letters.all { it is Symbol && it.face.isEmpty() && it.text.all(Char::isLetter) }) {
                val word = letters.joinToString("") { (it as Symbol).text }
                return Symbol(word, if (word in MathSymbols.functions) "operatorname" else "mathrm")
            }
        }
        return apply(body)
    }

    private fun delimiter(): String {
        skipSpace()
        val c = source.getOrNull(at) ?: fail("missing delimiter")
        if (c != '\\') { at++; return if (c == '.') "" else if (c == '<') "⟨" else if (c == '>') "⟩" else c.toString() }
        val name = command()
        return when (name) {
            "{", "}" -> name
            "lbrace" -> "{"
            "rbrace" -> "}"
            "|" -> "‖"
            else -> MathSymbols.byCommand[name] ?: fail("\\$name")
        }
    }

    private fun fence(): MathNode {
        val open = delimiter()
        val body = row { startsWith("\\right") && command(peek = true) == "right" }
        if (!startsWith("\\right")) fail("\\left without \\right")
        at += 6
        return Fence(open, delimiter(), body)
    }

    private fun grid(environment: String): MathNode {
        val kind = when (val plain = environment.removeSuffix("*")) {
            "align", "gather", "split", "gathered", "eqnarray", "alignedat" -> "aligned"
            "smallmatrix" -> "matrix"
            "equation" -> null
            else -> if (plain in MathSymbols.grids) plain else fail(environment)
        }
        if (kind == "array") rawGroup()
        val close = "\\end{$environment}"
        val rows = ArrayList<List<MathNode>>()
        var cells = ArrayList<MathNode>()
        while (true) {
            cells += row { startsWith("\\end") }
            when {
                at >= source.length -> fail("missing \\end")
                source[at] == '&' -> at++
                startsWith("\\\\") -> { at += 2; rows += cells; cells = ArrayList() }
                startsWith(close) -> { at += close.length; break }
                else -> fail("missing \\end")
            }
        }
        if (cells.size > 1 || (cells[0] as? Row)?.items?.isEmpty() != true) rows += cells
        if (rows.isEmpty()) fail("empty $environment")
        if (kind == null) return rows[0][0]
        if (kind == "array") return Grid("matrix", rows)
        return Grid(kind, rows)
    }

    private companion object {
        const val MAX_DEPTH = 60
        val ESCAPED = Regex("\\\\([ {}%$&#_])")
    }
}

/** LaTeX for a formula, in one fixed spelling: reading it again gives the same formula. */
internal fun MathNode.latex(): String = StringBuilder().also { write(it) }.toString().trimStart().let {
    // A backslash at the end needs the space after it.
    val short = it.trimEnd()
    if (short.length < it.length && short.endsWith("\\") && !short.endsWith("\\\\")) "$short " else short
}

private fun MathNode.write(out: StringBuilder) {
    fun braces(node: MathNode?) { out.append('{'); node?.let { out.append(it.latex()) }; out.append('}') }
    fun command(name: String) {
        out.append('\\').append(name)
    }
    fun word(name: String) { command(name); out.append(' ') }
    fun bracket(sign: String) {
        when (sign) {
            "" -> out.append('.')
            "{", "}" -> out.append('\\').append(sign)
            "|", "(", ")", "[", "]", "/" -> out.append(sign)
            else -> MathSymbols.commandOf[sign]?.let(::command) ?: out.append(sign)
        }
        out.append(' ')
    }
    when (this) {
        is MathNode.Row -> items.forEach { it.write(out) }
        is MathNode.Symbol -> when {
            face == "operatorname" && text in MathSymbols.functions -> word(text)
            face.isNotEmpty() -> { command(face); out.append('{').append(text).append('}') }
            text in MathSymbols.commandOf -> MathSymbols.commandOf.getValue(text).let { if (it == "-") out.append('-') else word(it) }
            text.length == 1 && text[0] in "{}%$&#_" -> out.append('\\').append(text)
            text == "\u2009" -> out.append("\\,")
            text == "\u2005" -> out.append("\\:")
            text == "\u2004" -> out.append("\\;")
            text == " " || text == "\u00A0" -> out.append("\\ ")
            text == "\u2003\u2003" -> word("qquad")
            text == "\u2003" -> word("quad")
            else -> out.append(text)
        }
        is MathNode.Words -> {
            out.append("\\text{")
            for (c in text) { if (c in "{}%$&#_") out.append('\\'); out.append(c) }
            out.append('}')
        }
        is MathNode.Fraction -> { command(if (line) "frac" else "genfrac{}{}{0pt}{}"); braces(top); braces(bottom) }
        is MathNode.Root -> { command("sqrt"); degree?.let { out.append('[').append(it.latex()).append(']') }; braces(body) }
        is MathNode.Scripts -> {
            val simple = base is MathNode.Symbol || base is MathNode.Fence || base is MathNode.Accent || base is MathNode.Grid
            if (simple) base.write(out) else braces(base)
            while (out.isNotBlank() && out.last() == ' ' && !out.endsWith("\\ ")) out.setLength(out.length - 1)
            sub?.let { out.append('_'); braces(it) }
            sup?.let { out.append('^'); braces(it) }
        }
        is MathNode.Big -> {
            command(MathSymbols.bigCommand[sign] ?: "sum")
            sub?.let { out.append('_'); braces(it) }
            sup?.let { out.append('^'); braces(it) }
            out.append(' ')
        }
        is MathNode.Limits -> {
            val named = base is MathNode.Symbol && base.text in MathSymbols.limitFunctions || base is MathNode.Accent && base.command.endsWith("brace")
            if (named) {
                command((base as? MathNode.Symbol)?.text ?: (base as MathNode.Accent).command)
                (base as? MathNode.Accent)?.let { braces(it.body) }
                under?.let { out.append('_'); braces(it) }
                over?.let { out.append('^'); braces(it) }
                out.append(' ')
            } else {
                if (under != null) { command("underset"); braces(under) }
                if (over != null) { if (under != null) out.append('{'); command("overset"); braces(over) }
                braces(base)
                if (under != null && over != null) out.append('}')
            }
        }
        is MathNode.Fence -> {
            val inner = (body as? MathNode.Row)?.items?.singleOrNull() ?: body
            if (inner is MathNode.Fraction && !inner.line && open == "(" && close == ")") {
                command("binom"); braces(inner.top); braces(inner.bottom)
            } else {
                command("left"); bracket(open)
                body.write(out)
                command("right"); bracket(close)
            }
        }
        is MathNode.Accent -> { command(command); braces(body) }
        is MathNode.Grid -> {
            out.append("\\begin{").append(kind).append("} ")
            rows.forEachIndexed { r, row ->
                if (r > 0) out.append(" \\\\ ")
                row.forEachIndexed { c, cell -> if (c > 0) out.append(" & "); out.append(cell.latex()) }
            }
            out.append(" \\end{").append(kind).append("} ")
        }
    }
}
