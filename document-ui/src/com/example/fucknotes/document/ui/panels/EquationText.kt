package com.example.fucknotes.document.ui.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.fucknotes.document.ui.toolbar.Label
import com.example.fucknotes.document.ui.toolbar.LocalEditorUi
import com.example.fucknotes.document.ui.toolbar.LocalSkin
import com.example.fucknotes.document.ui.toolbar.Skin

/** The equation while it is typed, on one line. The page sets it properly once it is inserted. */
@Composable
internal fun EquationPreview(latex: String, modifier: Modifier = Modifier) {
    val skin = LocalSkin.current
    val font = LocalEditorUi.current.host.fonts.family("Cambria Math")
    val text = remember(latex) { readableEquation(latex) }
    Box(modifier.fillMaxWidth().height(58.dp).clip(Skin.control).background(skin.field).horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp), contentAlignment = Alignment.CenterStart) {
        Label(text.ifEmpty { "x = (−b ± √(b²−4ac)) / 2a" }, style = skin.label.copy(fontFamily = font, fontSize = 19.sp, lineHeight = 28.sp),
            color = if (text.isEmpty()) skin.muted.copy(alpha = 0.45f) else skin.text)
    }
}

private val COMMANDS = mapOf(
    "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "epsilon" to "ε", "varepsilon" to "ε", "zeta" to "ζ", "eta" to "η", "theta" to "θ", "iota" to "ι",
    "kappa" to "κ", "lambda" to "λ", "mu" to "μ", "nu" to "ν", "xi" to "ξ", "pi" to "π", "rho" to "ρ", "sigma" to "σ", "tau" to "τ", "upsilon" to "υ", "phi" to "φ",
    "varphi" to "φ", "chi" to "χ", "psi" to "ψ", "omega" to "ω", "Gamma" to "Γ", "Delta" to "Δ", "Theta" to "Θ", "Lambda" to "Λ", "Xi" to "Ξ", "Pi" to "Π", "Sigma" to "Σ",
    "Phi" to "Φ", "Psi" to "Ψ", "Omega" to "Ω", "sum" to "∑", "prod" to "∏", "int" to "∫", "oint" to "∮", "partial" to "∂", "nabla" to "∇", "infty" to "∞",
    "pm" to " ± ", "mp" to " ∓ ", "times" to " × ", "div" to " ÷ ", "cdot" to " · ", "le" to " ≤ ", "leq" to " ≤ ", "ge" to " ≥ ", "geq" to " ≥ ", "ne" to " ≠ ", "neq" to " ≠ ",
    "approx" to " ≈ ", "equiv" to " ≡ ", "propto" to " ∝ ", "to" to " → ", "rightarrow" to " → ", "leftarrow" to " ← ", "Rightarrow" to " ⇒ ", "Leftrightarrow" to " ⇔ ",
    "in" to " ∈ ", "notin" to " ∉ ", "forall" to "∀", "exists" to "∃", "subset" to " ⊂ ", "subseteq" to " ⊆ ", "cup" to " ∪ ", "cap" to " ∩ ", "emptyset" to "∅",
    "ldots" to "…", "cdots" to "⋯", "circ" to "∘", "angle" to "∠", "perp" to " ⊥ ", "quad" to "  ", "qquad" to "    ",
)
private const val PLAIN = "0123456789+-=()aeoxhklmnpstijruvβγρφχ"
private val SUPERS = "0123456789+-=()abcdefghijklmnoprstuvwxyz".zip("⁰¹²³⁴⁵⁶⁷⁸⁹⁺⁻⁼⁽⁾ᵃᵇᶜᵈᵉᶠᵍʰⁱʲᵏˡᵐⁿᵒᵖʳˢᵗᵘᵛʷˣʸᶻ").toMap()
private val SUBS = PLAIN.zip("₀₁₂₃₄₅₆₇₈₉₊₋₌₍₎ₐₑₒₓₕₖₗₘₙₚₛₜᵢⱼᵣᵤᵥᵦᵧᵨᵩᵪ").toMap()
private val ACCENTS = mapOf("bar" to "\u0304", "hat" to "\u0302", "vec" to "\u20D7", "dot" to "\u0307", "ddot" to "\u0308", "tilde" to "\u0303", "overline" to "\u0305")

/** LaTeX as a line of text a person can read. Half-typed source gives a half-finished line, never an error. */
internal fun readableEquation(latex: String): String = EquationReader(latex).run { read(null) }.replace(Regex(" {2,}(?! )"), " ").trim()

private class EquationReader(private val source: String) {
    private var at = 0

    fun read(until: Char?): String = buildString {
        while (at < source.length) {
            val c = source[at]
            if (c == until) { at++; return@buildString }
            when (c) {
                '\\' -> append(command())
                '^' -> { at++; append(raised(argument(), SUPERS, "^")) }
                '_' -> { at++; append(raised(argument(), SUBS, "_")) }
                '{' -> { at++; append(read('}')) }
                '}' -> at++
                '&' -> { at++; append("  ") }
                '-' -> { at++; append('−') }
                else -> { at++; append(c) }
            }
        }
    }

    private fun argument(): String {
        while (at < source.length && source[at] == ' ') at++
        if (at >= source.length) return ""
        return when (source[at]) {
            '{' -> { at++; read('}') }
            '\\' -> command()
            else -> source[at++].toString()
        }
    }

    private fun command(): String {
        at++
        if (at >= source.length) return ""
        if (!source[at].isLetter()) return when (source[at++]) { '\\' -> "; "; ',', ';', ' ', ':' -> " "; '!' -> ""; else -> source[at - 1].toString() }
        val from = at
        while (at < source.length && source[at].isLetter()) at++
        val name = source.substring(from, at)
        return when (name) {
            "frac", "dfrac", "tfrac" -> { val top = argument(); val bottom = argument(); "${grouped(top)}/${grouped(bottom)}" }
            "sqrt" -> {
                val root = if (at < source.length && source[at] == '[') { at++; read(']') } else ""
                (if (root.isEmpty()) "" else raised(root, SUPERS, "")) + "√" + grouped(argument())
            }
            in ACCENTS -> argument() + ACCENTS.getValue(name)
            "left", "right", "displaystyle", "limits" -> ""
            "begin" -> { val kind = argument(); when (kind) { "cases" -> "{ "; "pmatrix" -> "("; "vmatrix" -> "|"; else -> "[" } }
            "end" -> { val kind = argument(); when (kind) { "cases" -> ""; "pmatrix" -> ")"; "vmatrix" -> "|"; else -> "]" } }
            "text", "mathrm", "mathbf", "mathit", "operatorname" -> argument()
            else -> COMMANDS[name] ?: name
        }
    }

    private fun grouped(part: String) = if (part.length > 1 && part.any { !it.isLetterOrDigit() }) "($part)" else part

    private fun raised(part: String, signs: Map<Char, Char>, mark: String): String {
        val plain = part.replace('−', '-').filter { it != ' ' }
        return if (plain.all { it in signs }) plain.map { signs.getValue(it) }.joinToString("") else mark + grouped(part)
    }
}
