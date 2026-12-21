package com.example.fucknotes.document.ui.engine

import com.example.fucknotes.document.edit.length

/** What an equation is made of, before anything has a size. */
internal sealed interface MathNode {
    data class Row(val items: List<MathNode>) : MathNode
    data class Glyph(val text: String, val kind: Kind, val italic: Boolean = false, val bold: Boolean = false) : MathNode
    data class Words(val text: String, val italic: Boolean = false, val bold: Boolean = false) : MathNode
    data class Fraction(val top: MathNode, val bottom: MathNode, val bar: Boolean = true) : MathNode
    data class Root(val body: MathNode, val index: MathNode?) : MathNode
    data class Scripts(val base: MathNode, val above: MathNode?, val below: MathNode?) : MathNode
    /** Sums, products, limits: what is above and below them stands over and under, integrals beside. */
    data class Operator(val text: String, val large: Boolean, val stacked: Boolean) : MathNode
    data class Matrix(val rows: List<List<MathNode>>, val open: String, val close: String, val leftAligned: Boolean = false) : MathNode
    data class Fence(val open: String, val body: MathNode, val close: String) : MathNode
    data class Accent(val mark: Mark, val body: MathNode) : MathNode
    /** In ems. */
    data class Space(val width: Float) : MathNode

    enum class Kind { ORDINARY, BINARY, RELATION, OPEN, CLOSE, PUNCTUATION }
    enum class Mark { BAR, HAT, TILDE, VECTOR, DOT, DOUBLE_DOT, UNDERLINE }
}

/**
 * The part of LaTeX people write in notes. It never fails: a command it does not know shows as
 * written, and a missing brace closes itself.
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
        return MathNode.Scripts(base, above, below)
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
        greek[name]?.let { return MathNode.Glyph(it, MathNode.Kind.ORDINARY, italic = name[0].isLowerCase()) }
        symbols[name]?.let { return it }
        return when (name) {
            "frac", "dfrac", "tfrac", "cfrac" -> MathNode.Fraction(argument(), argument())
            "binom" -> MathNode.Fence("(", MathNode.Fraction(argument(), argument(), bar = false), ")")
            "sqrt" -> {
                skipSpace()
                val index = if (source.getOrNull(at) == '[') { at++; row { source[at] == ']' }.also { if (at < source.length) at++ } } else null
                MathNode.Root(argument(), index)
            }
            "text", "textrm", "mathrm", "operatorname", "mbox" -> MathNode.Words(name())
            "textbf", "mathbf", "boldsymbol", "bm" -> MathNode.Words(name().let { inner -> greek[inner.removePrefix("\\")] ?: inner }, bold = true)
            "textit", "mathit" -> MathNode.Words(name(), italic = true)
            "mathbb" -> MathNode.Glyph(name().map { doubled[it] ?: it.toString() }.joinToString(""), MathNode.Kind.ORDINARY)
            "mathcal", "mathscr", "mathfrak" -> MathNode.Words(name(), italic = true)
            "bar", "overline" -> MathNode.Accent(MathNode.Mark.BAR, argument())
            "hat", "widehat" -> MathNode.Accent(MathNode.Mark.HAT, argument())
            "tilde", "widetilde" -> MathNode.Accent(MathNode.Mark.TILDE, argument())
            "vec", "overrightarrow" -> MathNode.Accent(MathNode.Mark.VECTOR, argument())
            "dot" -> MathNode.Accent(MathNode.Mark.DOT, argument())
            "ddot" -> MathNode.Accent(MathNode.Mark.DOUBLE_DOT, argument())
            "underline" -> MathNode.Accent(MathNode.Mark.UNDERLINE, argument())
            "left" -> fence()
            "right" -> { delimiter(); null }
            "big", "Big", "bigg", "Bigg", "bigl", "bigr", "Bigl", "Bigr", "displaystyle", "textstyle", "limits", "nolimits", "nonumber" -> null
            "quad" -> MathNode.Space(1f)
            "qquad" -> MathNode.Space(2f)
            "begin" -> environment(name())
            "end" -> { name(); null }
            in functions -> MathNode.Operator(name, large = false, stacked = name in stackedFunctions)
            else -> MathNode.Words("\\$name")
        }
    }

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
        return when (source.substring(start, at)) {
            "langle" -> "\u27E8"; "rangle" -> "\u27E9"; "lfloor" -> "\u230A"; "rfloor" -> "\u230B"
            "lceil" -> "\u2308"; "rceil" -> "\u2309"; "vert", "lvert", "rvert" -> "|"; "Vert" -> "\u2016"
            "lbrace" -> "{"; "rbrace" -> "}"
            else -> ""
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
        val (open, close) = when (name.trimEnd('*')) {
            "pmatrix" -> "(" to ")"
            "bmatrix" -> "[" to "]"
            "Bmatrix" -> "{" to "}"
            "vmatrix" -> "|" to "|"
            "Vmatrix" -> "\u2016" to "\u2016"
            "cases" -> "{" to ""
            else -> "" to ""
        }
        return MathNode.Matrix(rows, open, close, leftAligned = name == "cases" || name.startsWith("align"))
    }

    private companion object {
        private const val DEEPEST = 60
        val greek = mapOf("alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "epsilon" to "ϵ", "varepsilon" to "ε", "zeta" to "ζ",
            "eta" to "η", "theta" to "θ", "vartheta" to "ϑ", "iota" to "ι", "kappa" to "κ", "lambda" to "λ", "mu" to "μ", "nu" to "ν", "xi" to "ξ",
            "pi" to "π", "varpi" to "ϖ", "rho" to "ρ", "varrho" to "ϱ", "sigma" to "σ", "varsigma" to "ς", "tau" to "τ", "upsilon" to "υ",
            "phi" to "ϕ", "varphi" to "φ", "chi" to "χ", "psi" to "ψ", "omega" to "ω", "Gamma" to "Γ", "Delta" to "Δ", "Theta" to "Θ",
            "Lambda" to "Λ", "Xi" to "Ξ", "Pi" to "Π", "Sigma" to "Σ", "Upsilon" to "Υ", "Phi" to "Φ", "Psi" to "Ψ", "Omega" to "Ω")

        val doubled = mapOf('R' to "ℝ", 'N' to "ℕ", 'Z' to "ℤ", 'Q' to "ℚ", 'C' to "ℂ", 'P' to "ℙ", 'H' to "ℍ")
        val functions = setOf("sin", "cos", "tan", "cot", "sec", "csc", "arcsin", "arccos", "arctan", "sinh", "cosh", "tanh", "log", "ln", "lg", "exp",
            "det", "dim", "ker", "gcd", "deg", "arg", "hom", "Pr", "lim", "max", "min", "sup", "inf", "limsup", "liminf", "argmax", "argmin")
        val stackedFunctions = setOf("lim", "max", "min", "sup", "inf", "limsup", "liminf", "det", "gcd", "Pr", "argmax", "argmin")

        private fun all(kind: MathNode.Kind, pairs: String) = pairs.trim().split(Regex("\\s+")).associate { pair ->
            val (name, sign) = pair.split('=', limit = 2)
            name to MathNode.Glyph(sign, kind)
        }

        val symbols: Map<String, MathNode> =
            all(MathNode.Kind.BINARY, "pm=± mp=∓ times=× div=÷ cdot=⋅ ast=∗ star=⋆ circ=∘ bullet=∙ cap=∩ cup=∪ wedge=∧ land=∧ vee=∨ lor=∨ oplus=⊕ ominus=⊖ otimes=⊗ setminus=∖") +
                all(MathNode.Kind.RELATION, "leq=≤ le=≤ geq=≥ ge=≥ neq=≠ ne=≠ equiv=≡ approx=≈ sim=∼ simeq=≃ cong=≅ propto=∝ ll=≪ gg=≫ in=∈ notin=∉ ni=∋ " +
                    "subset=⊂ supset=⊃ subseteq=⊆ supseteq=⊇ mid=∣ parallel=∥ perp=⊥ to=→ rightarrow=→ leftarrow=← gets=← leftrightarrow=↔ Rightarrow=⇒ implies=⇒ " +
                    "Leftarrow=⇐ Leftrightarrow=⇔ iff=⇔ mapsto=↦ longrightarrow=⟶ uparrow=↑ downarrow=↓ vdash=⊢ models=⊨ colon=:") +
                all(MathNode.Kind.ORDINARY, "infty=∞ partial=∂ nabla=∇ forall=∀ exists=∃ neg=¬ lnot=¬ emptyset=∅ varnothing=∅ hbar=ℏ ell=ℓ Re=ℜ Im=ℑ aleph=ℵ angle=∠ " +
                    "triangle=△ prime=′ dots=… ldots=… cdots=⋯ vdots=⋮ ddots=⋱ degree=° therefore=∴ because=∵ square=□ checkmark=✓ dagger=† ") +
                all(MathNode.Kind.OPEN, "langle=⟨ lfloor=⌊ lceil=⌈ lbrace={") + all(MathNode.Kind.CLOSE, "rangle=⟩ rfloor=⌋ rceil=⌉ rbrace=}") +
                listOf("sum" to "∑", "prod" to "∏", "coprod" to "∐", "bigcup" to "⋃", "bigcap" to "⋂", "bigoplus" to "⨁", "bigotimes" to "⨂")
                    .associate { (name, sign) -> name to MathNode.Operator(sign, large = true, stacked = true) } +
                listOf("int" to "∫", "iint" to "∬", "iiint" to "∭", "oint" to "∮")
                    .associate { (name, sign) -> name to MathNode.Operator(sign, large = true, stacked = false) }
    }
}
