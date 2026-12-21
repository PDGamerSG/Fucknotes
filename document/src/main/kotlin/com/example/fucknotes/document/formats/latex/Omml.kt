package com.example.fucknotes.document.formats.latex

import com.example.fucknotes.document.formats.XmlNode
import com.example.fucknotes.document.formats.escaped
import com.example.fucknotes.document.formats.latex.MathNode.*

/** Word's own equations (OMML). */
internal object Omml {
    /** The `m:oMath` element for [latex], or null when Word has no equal for something in it. */
    fun write(latex: String): String? = try {
        val body = LatexParser(latex).parse()
        if (body is Row && body.items.isEmpty()) null else StringBuilder("<m:oMath>").also { Writer(it).node(body) }.append("</m:oMath>").toString()
    } catch (_: UnsupportedMath) {
        null
    }

    fun read(math: XmlNode): String = Reader.row(math).latex()

    private class Writer(private val out: StringBuilder) {
        private fun tag(name: String, node: MathNode?) {
            out.append("<m:").append(name).append('>')
            node?.let(::node)
            out.append("</m:").append(name).append('>')
        }

        private fun value(name: String, value: String) {
            out.append("<m:").append(name).append(" m:val=\"").escaped(value).append("\"/>")
        }

        private fun run(text: String, properties: String) {
            if (text.isEmpty()) return
            out.append("<m:r>").append(properties)
            out.append("<w:rPr><w:rFonts w:ascii=\"Cambria Math\" w:hAnsi=\"Cambria Math\"/></w:rPr><m:t xml:space=\"preserve\">").escaped(text).append("</m:t></m:r>")
        }

        private fun row(items: List<MathNode>) {
            var i = 0
            while (i < items.size) {
                val item = items[i++]
                if (item is Big) {
                    big(item, items.getOrNull(i++))
                } else if (item is Symbol && item.face.isEmpty()) {
                    val text = StringBuilder(shown(item))
                    while (i < items.size) { val next = items[i]; if (next is Symbol && next.face.isEmpty()) text.append(shown(next)) else break; i++ }
                    run(text.toString(), "")
                } else {
                    node(item)
                }
            }
        }

        /** Word and [Reader] take a plain space for one typed between terms, which says nothing. */
        private fun shown(symbol: Symbol): String = if (symbol.text == " ") "\u00A0" else symbol.text

        /**
         * LaTeX does not say where a sum ends, so Word gets the next term as its body; without any,
         * a blank one, or Word draws an empty box there.
         */
        private fun big(big: Big, body: MathNode?) {
            out.append("<m:nary><m:naryPr>")
            value("chr", big.sign)
            value("limLoc", if (big.sign[0] in INTEGRALS) "subSup" else "undOvr")
            if (big.sub == null) value("subHide", "1")
            if (big.sup == null) value("supHide", "1")
            out.append("</m:naryPr>")
            tag("sub", big.sub); tag("sup", big.sup)
            out.append("<m:e>")
            if (body == null) run(NOTHING, "") else if (body is Big) row(listOf(body)) else node(body)
            out.append("</m:e></m:nary>")
        }

        fun node(node: MathNode) {
            when (node) {
                is Row -> row(node.items)
                is Symbol -> run(node.text.ifEmpty { NOTHING }, FACES[node.face].orEmpty())
                is Words -> run(node.text, "<m:rPr><m:nor/></m:rPr>")
                is Fraction -> {
                    out.append("<m:f>")
                    if (!node.line) out.append("<m:fPr><m:type m:val=\"noBar\"/></m:fPr>")
                    tag("num", node.top); tag("den", node.bottom)
                    out.append("</m:f>")
                }
                is Root -> {
                    out.append("<m:rad>")
                    if (node.degree == null) out.append("<m:radPr><m:degHide m:val=\"1\"/></m:radPr>")
                    tag("deg", node.degree); tag("e", node.body)
                    out.append("</m:rad>")
                }
                is Scripts -> {
                    val name = if (node.sub == null) "sSup" else if (node.sup == null) "sSub" else "sSubSup"
                    out.append("<m:").append(name).append('>')
                    tag("e", node.base)
                    node.sub?.let { tag("sub", it) }
                    node.sup?.let { tag("sup", it) }
                    out.append("</m:").append(name).append('>')
                }
                is Big -> big(node, null)
                is Limits -> {
                    if (node.over != null) out.append("<m:limUpp><m:e>")
                    if (node.under != null) {
                        out.append("<m:limLow>")
                        tag("e", node.base); tag("lim", node.under)
                        out.append("</m:limLow>")
                    } else {
                        node(node.base)
                    }
                    if (node.over != null) { out.append("</m:e>"); tag("lim", node.over); out.append("</m:limUpp>") }
                }
                is Fence -> fence(node.open, node.close) { node(node.body) }
                is Accent -> when (node.command) {
                    "overline", "underline" -> {
                        out.append("<m:bar><m:barPr>")
                        value("pos", if (node.command == "overline") "top" else "bot")
                        out.append("</m:barPr>"); tag("e", node.body); out.append("</m:bar>")
                    }
                    "overbrace", "underbrace" -> {
                        val top = node.command == "overbrace"
                        out.append("<m:groupChr><m:groupChrPr>")
                        value("chr", if (top) "⏞" else "⏟")
                        value("pos", if (top) "top" else "bot")
                        value("vertJc", if (top) "bot" else "top")
                        out.append("</m:groupChrPr>"); tag("e", node.body); out.append("</m:groupChr>")
                    }
                    else -> {
                        out.append("<m:acc><m:accPr>")
                        value("chr", MathSymbols.accents.getValue(node.command))
                        out.append("</m:accPr>"); tag("e", node.body); out.append("</m:acc>")
                    }
                }
                is Grid -> {
                    val (open, close) = MathSymbols.grids.getValue(node.kind)
                    if (open.isEmpty() && close.isEmpty()) grid(node) else fence(open, close) { grid(node) }
                }
            }
        }

        private inline fun fence(open: String, close: String, body: () -> Unit) {
            out.append("<m:d><m:dPr>")
            value("begChr", open)
            value("endChr", close)
            out.append("</m:dPr><m:e>")
            body()
            out.append("</m:e></m:d>")
        }

        private fun grid(grid: Grid) {
            if (grid.kind == "aligned" || grid.kind == "cases") {
                out.append("<m:eqArr>")
                for (row in grid.rows) {
                    out.append("<m:e>")
                    row.forEachIndexed { i, cell -> if (i > 0) run("&", ""); node(cell) }
                    out.append("</m:e>")
                }
                out.append("</m:eqArr>")
                return
            }
            val columns = grid.rows.maxOf { it.size }
            out.append("<m:m><m:mPr><m:mcs><m:mc><m:mcPr><m:count m:val=\"").append(columns)
                .append("\"/><m:mcJc m:val=\"center\"/></m:mcPr></m:mc></m:mcs></m:mPr>")
            for (row in grid.rows) {
                out.append("<m:mr>")
                for (i in 0 until columns) tag("e", row.getOrNull(i))
                out.append("</m:mr>")
            }
            out.append("</m:m>")
        }
    }

    private object Reader {
        fun row(node: XmlNode?): MathNode = Row(node?.children.orEmpty().flatMap(::items))

        private fun value(node: XmlNode, properties: String, name: String): String? = node.child(properties)?.child(name)?.let { it.attr("m:val") ?: "" }
        private fun on(node: XmlNode, properties: String, name: String) = value(node, properties, name)?.let { it != "0" && it != "off" && it != "false" } == true

        private fun items(node: XmlNode): List<MathNode> = when (node.name) {
            "m:r" -> run(node)
            "m:f" -> listOf(Fraction(row(node.child("m:num")), row(node.child("m:den")), value(node, "m:fPr", "m:type") != "noBar"))
            "m:rad" -> {
                val degree = row(node.child("m:deg")).takeIf { !on(node, "m:radPr", "m:degHide") && (it as Row).items.isNotEmpty() }
                listOf(Root(row(node.child("m:e")), degree))
            }
            "m:sSup" -> listOf(Scripts(base(node), null, row(node.child("m:sup"))))
            "m:sSub" -> listOf(Scripts(base(node), row(node.child("m:sub")), null))
            "m:sSubSup" -> listOf(Scripts(base(node), row(node.child("m:sub")), row(node.child("m:sup"))))
            "m:sPre" -> listOf(Scripts(Symbol(""), row(node.child("m:sub")), row(node.child("m:sup")))) + (row(node.child("m:e")) as Row).items
            "m:nary" -> {
                val sign = value(node, "m:naryPr", "m:chr") ?: "∫"
                fun limit(name: String, hide: String) = node.child(name)?.takeIf { !on(node, "m:naryPr", hide) }?.let(::row)?.takeIf { (it as Row).items.isNotEmpty() }
                listOf(Big(if (sign in MathSymbols.bigCommand) sign else "∑", limit("m:sub", "m:subHide"), limit("m:sup", "m:supHide"))) +
                    (row(node.child("m:e")) as Row).items
            }
            "m:limLow" -> {
                val base = base(node)
                listOf(if (base is Limits && base.under == null) base.copy(under = row(node.child("m:lim"))) else Limits(base, row(node.child("m:lim")), null))
            }
            "m:limUpp" -> {
                val base = base(node)
                listOf(if (base is Limits && base.over == null) base.copy(over = row(node.child("m:lim"))) else Limits(base, null, row(node.child("m:lim"))))
            }
            "m:func" -> (row(node.child("m:fName")) as Row).items + (row(node.child("m:e")) as Row).items
            "m:d" -> delimited(node)
            "m:bar" -> listOf(Accent(if (value(node, "m:barPr", "m:pos") == "top") "overline" else "underline", row(node.child("m:e"))))
            "m:groupChr" -> listOf(Accent(if (value(node, "m:groupChrPr", "m:pos") == "top") "overbrace" else "underbrace", row(node.child("m:e"))))
            "m:acc" -> {
                val sign = value(node, "m:accPr", "m:chr") ?: "\u0302"
                val command = if (sign == "\u0304" || sign == "\u00AF") "bar" else MathSymbols.accents.entries.firstOrNull { it.value == sign }?.key ?: "hat"
                listOf(Accent(command, row(node.child("m:e"))))
            }
            "m:m" -> listOf(Grid("matrix", node.children.filter { it.name == "m:mr" }.map { row -> row.children.filter { it.name == "m:e" }.map(::row) }))
            "m:eqArr" -> listOf(Grid("aligned", node.children.filter { it.name == "m:e" }.map { cells(row(it)) }))
            "m:box", "m:borderBox", "m:phant" -> (row(node.child("m:e")) as Row).items
            "m:oMath", "w:ins", "w:moveTo", "w:hyperlink", "w:smartTag" -> (row(node) as Row).items
            // Properties of the element around them, and anything deleted.
            else -> emptyList()
        }

        /** The one item a script hangs on, or the whole row when there are several. */
        private fun base(node: XmlNode): MathNode {
            val row = row(node.child("m:e")) as Row
            return row.items.singleOrNull() ?: row
        }

        private fun cells(row: MathNode): List<MathNode> {
            val cells = ArrayList<List<MathNode>>()
            var cell = ArrayList<MathNode>()
            for (item in (row as Row).items) if (item == Symbol("&")) { cells += cell; cell = ArrayList() } else cell += item
            return (cells + listOf(cell)).map(::Row)
        }

        private fun delimited(node: XmlNode): List<MathNode> {
            val open = value(node, "m:dPr", "m:begChr") ?: "("
            val close = value(node, "m:dPr", "m:endChr") ?: ")"
            val separator = value(node, "m:dPr", "m:sepChr") ?: "|"
            val parts = node.children.filter { it.name == "m:e" }.map { row(it) as Row }
            val body = parts.flatMapIndexed { i, part -> if (i == 0) part.items else listOf(Symbol(separator)) + part.items }
            val only = body.singleOrNull()
            if (only is Grid) {
                if (only.kind == "aligned" && open == "{" && close.isEmpty()) return listOf(only.copy(kind = "cases"))
                val kind = MathSymbols.grids.entries.firstOrNull { it.value == (open to close) && it.key.endsWith("matrix") }?.key
                if (only.kind == "matrix" && kind != null) return listOf(only.copy(kind = kind))
            }
            return listOf(Fence(open, close, Row(body)))
        }

        private fun run(node: XmlNode): List<MathNode> {
            val properties = node.child("m:rPr")
            val text = buildString { node.each("m:t") { append(it.text) } }
            if (text.isEmpty()) return emptyList()
            if (text == NOTHING) return listOf(Symbol(""))
            if (on(node, "m:rPr", "m:nor")) return listOf(Words(text))
            val script = properties?.child("m:scr")?.attr("m:val")
            val style = properties?.child("m:sty")?.attr("m:val")
            val face = when (script) {
                "double-struck" -> "mathbb"
                "script" -> "mathcal"
                "fraktur" -> "mathfrak"
                "sans-serif" -> "mathsf"
                "monospace" -> "mathtt"
                else -> when (style) { "p" -> "mathrm"; "b" -> "mathbf"; "bi" -> "boldsymbol"; else -> "" }
            }
            if (face == "mathrm" && text in MathSymbols.functions) return listOf(Symbol(text, "operatorname"))
            if (face == "mathrm" && text.length > 1 && text.all(Char::isLetter)) return listOf(Symbol(text, "mathrm"))
            return symbols(text, face)
        }

        /** Letters one by one, digits as whole numbers: the way LaTeX is read too. */
        private fun symbols(text: String, face: String): List<MathNode> {
            val out = ArrayList<MathNode>()
            var i = 0
            while (i < text.length) {
                val from = i
                val point = text.codePointAt(i)
                i += Character.charCount(point)
                if (text[from].isDigit()) while (i < text.length && (text[i].isDigit() || text[i] == '.' && text.getOrNull(i + 1)?.isDigit() == true)) i++
                val plain = Alphabets.plain(point)
                val part = plain?.first ?: text.substring(from, i)
                when {
                    part == "-" -> out += Symbol("−")
                    part == "*" -> out += Symbol("∗")
                    // Spaces typed between terms say nothing; the signs bring their own.
                    part == " " && text.isNotBlank() -> Unit
                    part[0].isDigit() && face == "mathrm" -> out += Symbol(part) // Digits are upright anyway.
                    else -> out += Symbol(part, if (part[0].isLetterOrDigit()) plain?.second ?: face else "")
                }
            }
            return out
        }
    }

    private const val NOTHING = "\u200B"
    private const val INTEGRALS = "∫∬∭∮"

    private val FACES = mapOf(
        "mathrm" to "p", "operatorname" to "p", "mathbf" to "b", "mathit" to "i", "boldsymbol" to "bi",
    ).mapValues { "<m:rPr><m:sty m:val=\"${it.value}\"/></m:rPr>" } + mapOf(
        "mathbb" to "double-struck", "mathcal" to "script", "mathscr" to "script", "mathfrak" to "fraktur",
        "mathsf" to "sans-serif", "mathtt" to "monospace",
    ).mapValues { "<m:rPr><m:scr m:val=\"${it.value}\"/><m:sty m:val=\"p\"/></m:rPr>" }
}

/** Letters of Unicode's mathematical alphabets, which some programs write instead of a font. */
internal object Alphabets {
    /** The start of each run of A-Z a-z, and the LaTeX font it stands for. */
    private val runs = listOf(
        0x1D400 to "mathbf", 0x1D434 to "", 0x1D468 to "boldsymbol", 0x1D49C to "mathcal", 0x1D4D0 to "mathcal", 0x1D504 to "mathfrak",
        0x1D538 to "mathbb", 0x1D56C to "mathfrak", 0x1D5A0 to "mathsf", 0x1D670 to "mathtt",
    )
    /** Letters that had a place in Unicode before the alphabets came. */
    private val older = mapOf(
        0x2102 to ("C" to "mathbb"), 0x210D to ("H" to "mathbb"), 0x2115 to ("N" to "mathbb"), 0x2119 to ("P" to "mathbb"),
        0x211A to ("Q" to "mathbb"), 0x211D to ("R" to "mathbb"), 0x2124 to ("Z" to "mathbb"), 0x210E to ("h" to ""),
        0x212C to ("B" to "mathcal"), 0x2130 to ("E" to "mathcal"), 0x2131 to ("F" to "mathcal"), 0x210B to ("H" to "mathcal"),
        0x2110 to ("I" to "mathcal"), 0x2112 to ("L" to "mathcal"), 0x2133 to ("M" to "mathcal"), 0x211B to ("R" to "mathcal"),
    )
    private const val GREEK = "ΑΒΓΔΕΖΗΘΙΚΛΜΝΞΟΠΡϴΣΤΥΦΧΨΩ∇αβγδεζηθικλμνξοπρςστυφχψω∂ϵϑϰϕϱϖ"

    fun plain(point: Int): Pair<String, String>? {
        older[point]?.let { return it }
        if (point !in 0x1D400..0x1D7FF) return null
        if (point in 0x1D7CE..0x1D7FF) return ('0' + (point - 0x1D7CE) % 10).toString() to if (point < 0x1D7D8) "mathbf" else ""
        if (point >= 0x1D6A8) return GREEK.getOrNull((point - 0x1D6A8) % 58)?.let { it.toString() to if ((point - 0x1D6A8) / 58 == 0) "boldsymbol" else "" }
        val (start, face) = runs.lastOrNull { it.first <= point } ?: return null
        val index = (point - start) % 52
        return (if (index < 26) 'A' + index else 'a' + index - 26).toString() to face
    }
}
