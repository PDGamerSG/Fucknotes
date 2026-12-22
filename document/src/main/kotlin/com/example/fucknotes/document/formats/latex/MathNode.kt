package com.example.fucknotes.document.formats.latex

/** A formula, between LaTeX on one side and Word's equations on the other. */
internal sealed interface MathNode {
    data class Row(val items: List<MathNode>) : MathNode
    /** One letter, digit, sign or function name. [face] is the LaTeX font command, blank for the usual one. */
    data class Symbol(val text: String, val face: String = "") : MathNode
    data class Words(val text: String) : MathNode
    data class Fraction(val top: MathNode, val bottom: MathNode, val line: Boolean = true) : MathNode
    data class Root(val body: MathNode, val degree: MathNode? = null) : MathNode
    data class Scripts(val base: MathNode, val sub: MathNode?, val sup: MathNode?) : MathNode
    /** A sum, an integral and their like; [sign] is the character. */
    data class Big(val sign: String, val sub: MathNode?, val sup: MathNode?) : MathNode
    /** Limits under and over something that is not a [Big]: lim, max, \underset, \overset. */
    data class Limits(val base: MathNode, val under: MathNode?, val over: MathNode?) : MathNode
    /** Growing brackets; a blank one is not drawn. */
    data class Fence(val open: String, val close: String, val body: MathNode) : MathNode
    /** [command] is the LaTeX accent: hat, bar, vec, overline … */
    data class Accent(val command: String, val body: MathNode) : MathNode
    /** [kind] is the LaTeX environment. */
    data class Grid(val kind: String, val rows: List<List<MathNode>>) : MathNode
}

/** The formula uses something this app cannot turn into a Word equation. */
internal class UnsupportedMath(what: String) : Exception(what)

/** Every command the app knows by name. The page draws equations from the same tables, so what shows there can also go to Word. */
object MathSymbols {
    /** Command to character. Where two commands share a character, the first is the one written back. */
    val byCommand: Map<String, String> = """
        alpha α beta β gamma γ delta δ epsilon ϵ varepsilon ε zeta ζ eta η theta θ vartheta ϑ iota ι kappa κ lambda λ mu μ nu ν xi ξ
        pi π varpi ϖ rho ρ varrho ϱ sigma σ varsigma ς tau τ upsilon υ phi ϕ varphi φ chi χ psi ψ omega ω
        Gamma Γ Delta Δ Theta Θ Lambda Λ Xi Ξ Pi Π Sigma Σ Upsilon Υ Phi Φ Psi Ψ Omega Ω
        times × div ÷ pm ± mp ∓ cdot ⋅ ast ∗ star ⋆ circ ∘ bullet ∙ oplus ⊕ ominus ⊖ otimes ⊗ oslash ⊘ odot ⊙
        leq ≤ le ≤ geq ≥ ge ≥ neq ≠ ne ≠ approx ≈ equiv ≡ sim ∼ simeq ≃ cong ≅ propto ∝ ll ≪ gg ≫ prec ≺ succ ≻ asymp ≍ doteq ≐
        in ∈ notin ∉ ni ∋ subset ⊂ supset ⊃ subseteq ⊆ supseteq ⊇ nsubseteq ⊈ cup ∪ cap ∩ setminus ∖ emptyset ∅ varnothing ∅ sqcup ⊔ sqcap ⊓ uplus ⊎
        wedge ∧ land ∧ vee ∨ lor ∨ neg ¬ lnot ¬ forall ∀ exists ∃ nexists ∄ top ⊤ bot ⊥ perp ⊥ vdash ⊢ dashv ⊣ models ⊨ therefore ∴ because ∵
        to → rightarrow → leftarrow ← gets ← uparrow ↑ downarrow ↓ leftrightarrow ↔ updownarrow ↕ mapsto ↦ longrightarrow ⟶ longleftarrow ⟵ longmapsto ⟼
        Rightarrow ⇒ implies ⇒ Leftarrow ⇐ Leftrightarrow ⇔ iff ⇔ Uparrow ⇑ Downarrow ⇓ nearrow ↗ searrow ↘ swarrow ↙ nwarrow ↖
        hookrightarrow ↪ hookleftarrow ↩ rightleftharpoons ⇌ rightharpoonup ⇀ leftharpoonup ↼
        infty ∞ partial ∂ nabla ∇ hbar ℏ ell ℓ Re ℜ Im ℑ aleph ℵ wp ℘ angle ∠ triangle △ square □ diamond ⋄ prime ′ degree °
        ldots … dots … cdots ⋯ vdots ⋮ ddots ⋱ parallel ∥ nparallel ∦ mid ∣ nmid ∤ dagger † ddagger ‡ checkmark ✓ bigstar ★
        langle ⟨ rangle ⟩ lfloor ⌊ rfloor ⌋ lceil ⌈ rceil ⌉ lVert ‖ rVert ‖ Vert ‖ lvert | rvert | vert | backslash \ colon :
    """.trim().split(' ', '\n').filter { it.isNotBlank() }.chunked(2).associate { it[0] to it[1] }

    val commandOf: Map<String, String> = buildMap {
        for ((command, sign) in byCommand) if (sign !in this && sign !in setOf("|", ":")) put(sign, command)
        put("ϵ", "epsilon"); put("−", "-"); put("·", "cdot"); put("•", "bullet"); put("‖", "Vert"); put("‾", "overline")
    }

    val big: Map<String, String> = """
        sum ∑ prod ∏ coprod ∐ int ∫ iint ∬ iiint ∭ oint ∮ bigcup ⋃ bigcap ⋂ bigvee ⋁ bigwedge ⋀ bigoplus ⨁ bigotimes ⨂ bigodot ⨀ bigsqcup ⨆ biguplus ⨄
    """.trim().split(' ').chunked(2).associate { it[0] to it[1] }
    val bigCommand = big.entries.associate { it.value to it.key }

    val functions = setOf(
        "sin", "cos", "tan", "cot", "sec", "csc", "arcsin", "arccos", "arctan", "sinh", "cosh", "tanh", "coth", "log", "ln", "lg", "exp",
        "lim", "limsup", "liminf", "max", "min", "sup", "inf", "arg", "det", "dim", "gcd", "hom", "ker", "deg", "Pr",
    )
    /** Functions whose subscript goes underneath. */
    val limitFunctions = setOf("lim", "limsup", "liminf", "max", "min", "sup", "inf", "det", "gcd", "Pr")

    /** Accent command to the combining character Word uses. */
    val accents = mapOf(
        "hat" to "\u0302", "widehat" to "\u0302", "tilde" to "\u0303", "widetilde" to "\u0303", "bar" to "\u0305", "vec" to "\u20D7",
        "dot" to "\u0307", "ddot" to "\u0308", "dddot" to "\u20DB", "check" to "\u030C", "breve" to "\u0306", "acute" to "\u0301",
        "grave" to "\u0300", "mathring" to "\u030A",
    )
    /** Lines and braces over or under something, which Word keeps apart from accents. */
    val bars = setOf("overline", "underline", "overbrace", "underbrace")

    val faces = setOf("mathrm", "mathbf", "mathit", "mathsf", "mathtt", "mathbb", "mathcal", "mathscr", "mathfrak", "boldsymbol", "operatorname")

    /** Environment to its brackets. */
    val grids = mapOf(
        "matrix" to ("" to ""), "pmatrix" to ("(" to ")"), "bmatrix" to ("[" to "]"), "Bmatrix" to ("{" to "}"),
        "vmatrix" to ("|" to "|"), "Vmatrix" to ("‖" to "‖"), "cases" to ("{" to ""), "aligned" to ("" to ""), "array" to ("" to ""),
    )

    val spaces = mapOf("," to "\u2009", ":" to "\u2005", ";" to "\u2004", " " to " ", "quad" to "\u2003", "qquad" to "\u2003\u2003", "!" to "")
}
