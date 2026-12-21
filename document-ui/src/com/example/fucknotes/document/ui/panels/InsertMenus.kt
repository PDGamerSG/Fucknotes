package com.example.fucknotes.document.ui.panels

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.fucknotes.document.ui.DocumentCommand
import com.example.fucknotes.document.ui.PageRequest
import com.example.fucknotes.document.ui.toolbar.EditorWidth
import com.example.fucknotes.document.ui.toolbar.Field
import com.example.fucknotes.document.ui.toolbar.Glyphs
import com.example.fucknotes.document.ui.toolbar.Label
import com.example.fucknotes.document.ui.toolbar.LocalEditorUi
import com.example.fucknotes.document.ui.toolbar.LocalSkin
import com.example.fucknotes.document.ui.toolbar.MenuRow
import com.example.fucknotes.document.ui.toolbar.NumberField
import com.example.fucknotes.document.ui.toolbar.Recents
import com.example.fucknotes.document.ui.toolbar.Rule
import com.example.fucknotes.document.ui.toolbar.Section
import com.example.fucknotes.document.ui.toolbar.Segmented
import com.example.fucknotes.document.ui.toolbar.Setting
import com.example.fucknotes.document.ui.toolbar.TextButton
import com.example.fucknotes.document.ui.toolbar.pressable

private const val GRID = 8

/** Slide over the squares and let go. Larger tables are typed below. */
@Composable
internal fun TableGrid() {
    val ui = LocalEditorUi.current
    val skin = LocalSkin.current
    var over by remember { mutableStateOf(IntOffset(0, 0)) }
    var rows by remember { mutableFloatStateOf(3f) }
    var columns by remember { mutableFloatStateOf(3f) }
    fun insert(rows: Int, columns: Int) = ui.choose(DocumentCommand.InsertTable(rows, columns))
    Column(Modifier.verticalScroll(rememberScrollState()).padding(10.dp)) {
        Label(if (over.x == 0) "Table" else "${over.y} rows, ${over.x} columns", Modifier.padding(start = 4.dp, bottom = 8.dp), skin.strong)
        Canvas(Modifier.fillMaxWidth().aspectRatio(1.25f).semantics { contentDescription = "Table size" }.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    val at = event.changes.first().position
                    val inside = at.x >= 0 && at.y >= 0 && at.x < size.width && at.y < size.height
                    when (event.type) {
                        PointerEventType.Exit -> over = IntOffset(0, 0)
                        PointerEventType.Press, PointerEventType.Move, PointerEventType.Enter ->
                            over = if (inside) IntOffset((at.x / size.width * GRID).toInt() + 1, (at.y / size.height * GRID).toInt() + 1) else IntOffset(0, 0)
                        PointerEventType.Release -> if (inside && over.x > 0) insert(over.y, over.x)
                    }
                    event.changes.forEach { it.consume() }
                }
            }
        }) {
            val gap = 3.dp.toPx()
            val cell = Size(size.width / GRID - gap, size.height / GRID - gap)
            for (y in 0 until GRID) for (x in 0 until GRID) {
                val on = x < over.x && y < over.y
                val at = Offset(x * (cell.width + gap) + gap / 2, y * (cell.height + gap) + gap / 2)
                drawRoundRect(if (on) skin.selected else skin.field, at, cell, CornerRadius(3.dp.toPx()))
                drawRoundRect(if (on) skin.accent else skin.line, at, cell, CornerRadius(3.dp.toPx()), style = Stroke(1.dp.toPx()))
            }
        }
        Rule(Modifier.padding(top = 6.dp))
        Setting("Rows") { NumberField(rows, { rows = it }, "Rows", range = 1f..500f) }
        Setting("Columns") { NumberField(columns, { columns = it }, "Columns", range = 1f..30f) }
        TextButton("Insert table", { insert(rows.toInt(), columns.toInt()) }, Modifier.fillMaxWidth().padding(top = 6.dp), filled = true)
    }
}

@Composable
internal fun LinkForm(asked: PageRequest.Link? = null) {
    val ui = LocalEditorUi.current
    val skin = LocalSkin.current
    val selection = remember { ui.controller.selection }
    val existing = asked?.address ?: selection.char.link
    val words = asked?.text ?: selection.text
    var address by remember { mutableStateOf(existing.orEmpty()) }
    var text by remember { mutableStateOf(words) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val headings = ui.controller.outline
    val inside = headings.firstOrNull { "#${it.blockId}" == address.trim() }
    fun save() {
        val clean = completeAddress(address)
        if (clean.isEmpty()) return
        ui.choose(DocumentCommand.SetLink(clean, text.takeIf { it.isNotBlank() && it != words }
            ?: if (selection.collapsed && existing == null) inside?.text ?: clean else null))
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Field(if (inside != null) inside.text else address, { address = it }, "Web address, e-mail or heading", Modifier.fillMaxWidth(), icon = Glyphs.link, focus = focus, onDone = { save() })
        Field(text, { text = it }, "Text to show", Modifier.fillMaxWidth(), icon = Glyphs.pencil, onDone = { save() })
        if (headings.isNotEmpty() && inside == null && existing == null) {
            Section("A heading in this document")
            for (heading in headings.filter { address.isBlank() || it.text.contains(address, true) }.take(6))
                MenuRow(heading.text, { address = "#${heading.blockId}"; save() }, icon = Glyphs.outline, detail = "Page ${heading.page}")
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            if (existing != null) {
                TextButton("Open", {
                    ui.closeAll()
                    if (existing.startsWith("#")) ui.controller.goTo(existing.drop(1)) else ui.host.openLink(existing)
                })
                TextButton("Remove", { ui.choose(DocumentCommand.SetLink(null)) })
            }
            TextButton(if (existing != null) "Change" else "Add link", { save() }, filled = true, enabled = address.isNotBlank())
        }
    }
}

/** What people type is rarely a whole address: "example.com" is a page and "me@example.com" is mail. */
internal fun completeAddress(typed: String): String {
    val text = typed.trim()
    return when {
        text.isEmpty() || text.startsWith("#") || "://" in text || text.substringBefore(':', "").lowercase() in setOf("mailto", "tel", "sms") -> text
        Regex("^[^\\s@/]+@[^\\s@/]+\\.[^\\s@/]+$").matches(text) -> "mailto:$text"
        else -> "https://$text"
    }
}

@Composable
internal fun CommentForm() {
    val ui = LocalEditorUi.current
    val skin = LocalSkin.current
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val quoted = remember { ui.controller.selection.text.trim() }
    fun save() {
        if (text.isBlank()) return
        ui.choose(DocumentCommand.AddComment(text.trim()))
        if (ui.width == EditorWidth.WIDE) ui.comments = true
    }
    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (quoted.isNotEmpty()) Label("On “$quoted”", Modifier.padding(horizontal = 2.dp), skin.small, skin.muted, maxLines = 2)
        Field(text, { text = it }, "Write a comment", Modifier.fillMaxWidth(), lines = 3, focus = focus, onDone = { save() })
        TextButton("Comment", { save() }, Modifier.align(Alignment.End), filled = true, enabled = text.isNotBlank())
    }
}

/** None of those that some systems draw as a coloured emoji. */
private val SYMBOLS = listOf(
    "Common" to "– — … • · ° © ® ™ § ¶ † ‡ № ‰ ′ ″ « » ‹ › “ ” ‘ ’ ¿ ¡ ¼ ½ ¾ ⅓ ⅔",
    "Money" to "₹ € £ ¥ ¢ $ ₩ ₽ ₺ ₫ ₦ ₴ ₱ ฿",
    "Maths" to "± × ÷ ≈ ≠ ≤ ≥ ∞ √ ∑ ∏ ∫ ∂ ∆ ∇ ∈ ∉ ⊂ ⊆ ∪ ∩ ∅ ∀ ∃ ¬ ∧ ∨ ⇒ ⇔ ∴ ∵ ⊥ ∠ ∝ ² ³ ⁿ",
    "Greek" to "α β γ δ ε ζ η θ ι κ λ μ ν ξ π ρ σ τ υ φ χ ψ ω Γ Δ Θ Λ Ξ Π Σ Φ Ψ Ω",
    "Arrows" to "← → ↑ ↓ ↖ ↗ ↘ ↙ ⇐ ⇒ ⇑ ⇓ ⇔ ⇕ ↦ ⇄ ↻ ↺",
    "Shapes" to "■ □ ● ○ ◆ ◇ ▲ △ ▼ ▽ ★ ☆ ✓ ✗ ✘ ♪ ♫ ♡ ♢ ♤ ♧ ❖ ✦ ✧",
    "Letters" to "à á â ã ä å æ ç è é ê ë ì í î ï ñ ò ó ô õ ö ø œ ß š ù ú û ü ý ÿ ž À É Ñ Ö Ø Ü",
).map { (name, signs) -> name to signs.split(' ') }

@Composable
internal fun SymbolMenu() {
    val ui = LocalEditorUi.current
    val recent = remember { Recents.symbols.toList() }
    fun insert(sign: String) {
        Recents.symbol(sign)
        // The menu stays: signs are often wanted in pairs.
        ui.controller.perform(DocumentCommand.InsertText(sign))
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(8.dp)) {
        if (recent.isNotEmpty()) Signs("Recent", recent, { insert(it) })
        for ((name, signs) in SYMBOLS) Signs(name, signs, { insert(it) })
    }
}

@Composable
private fun Signs(name: String, signs: List<String>, onPick: (String) -> Unit) {
    val skin = LocalSkin.current
    val across = if (skin.touch) 8 else 10
    Section(name)
    for (row in signs.chunked(across)) Row(Modifier.fillMaxWidth()) {
        for (sign in row) Box(Modifier.weight(1f).height(if (skin.touch) 42.dp else 30.dp).pressable("Insert $sign") { onPick(sign) }, contentAlignment = Alignment.Center) {
            Label(sign, style = skin.label.copy(fontSize = skin.label.fontSize * 1.2f))
        }
        repeat(across - row.size) { Spacer(Modifier.weight(1f)) }
    }
}

/** What a button of the equation palette writes, and where the caret goes: at the first empty pair of braces. */
private class Piece(val shown: String, val latex: String)

private val PIECES = listOf(
    "Build" to listOf(Piece("a⁄b", "\\frac{}{}"), Piece("x²", "^{}"), Piece("xₙ", "_{}"), Piece("√x", "\\sqrt{}"), Piece("ⁿ√x", "\\sqrt[n]{}"), Piece("( )", "\\left( \\right)"),
        Piece("|x|", "\\left| \\right|"), Piece("x̄", "\\bar{}"), Piece("x⃗", "\\vec{}"), Piece("x̂", "\\hat{}"), Piece("[ ]", "\\begin{bmatrix} a & b \\\\ c & d \\end{bmatrix}"), Piece("{ ", "\\begin{cases} a & x > 0 \\\\ b & x \\le 0 \\end{cases}")),
    "Sums" to listOf(Piece("∑", "\\sum_{i=1}^{n} "), Piece("∏", "\\prod_{i=1}^{n} "), Piece("∫", "\\int_{a}^{b} "), Piece("∮", "\\oint "), Piece("lim", "\\lim_{x \\to 0} "),
        Piece("∂", "\\partial "), Piece("∇", "\\nabla "), Piece("∞", "\\infty "), Piece("log", "\\log "), Piece("sin", "\\sin "), Piece("cos", "\\cos "), Piece("tan", "\\tan ")),
    "Signs" to listOf(Piece("±", "\\pm "), Piece("×", "\\times "), Piece("÷", "\\div "), Piece("·", "\\cdot "), Piece("≤", "\\le "), Piece("≥", "\\ge "), Piece("≠", "\\ne "), Piece("≈", "\\approx "),
        Piece("→", "\\to "), Piece("⇒", "\\Rightarrow "), Piece("∈", "\\in "), Piece("∀", "\\forall "), Piece("∃", "\\exists "), Piece("⊂", "\\subset "), Piece("∪", "\\cup "), Piece("∩", "\\cap ")),
    "Greek" to listOf("alpha", "beta", "gamma", "delta", "epsilon", "theta", "lambda", "mu", "pi", "rho", "sigma", "tau", "phi", "psi", "omega", "Gamma", "Delta", "Theta", "Lambda", "Pi", "Sigma", "Phi", "Psi", "Omega")
        .map { Piece(readableEquation("\\$it"), "\\$it ") },
)

@Composable
internal fun EquationForm() {
    val ui = LocalEditorUi.current
    val skin = LocalSkin.current
    val existing = remember { ui.controller.selection.char.equation }
    var source by remember { mutableStateOf(TextFieldValue(existing.orEmpty(), TextRange(existing.orEmpty().length))) }
    var group by remember { mutableStateOf(PIECES.first().first) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    fun save() { if (source.text.isNotBlank()) ui.choose(DocumentCommand.InsertEquation(source.text.trim())) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        EquationPreview(source.text)
        Field(source, { source = it }, "LaTeX source", Modifier.fillMaxWidth(), placeholder = "Type LaTeX, or build it below", lines = 2, font = ui.host.fonts.family("Cousine"), focus = focus, onDone = { save() })
        Segmented(PIECES.map { it.first }, group, { it }, { group = it }, Modifier.fillMaxWidth(), fill = true)
        val across = if (skin.touch) 6 else 8
        Column(Modifier.height((if (skin.touch) 46.dp else 34.dp) * if (skin.touch) 4 else 3)) {
            for (row in PIECES.first { it.first == group }.second.chunked(across)) Row(Modifier.fillMaxWidth()) {
                for (piece in row) Box(Modifier.weight(1f).height(if (skin.touch) 46.dp else 34.dp).pressable(piece.latex.trim(), tip = piece.latex.trim()) {
                    source = insertPiece(source, piece.latex)
                    runCatching { focus.requestFocus() }
                }, contentAlignment = Alignment.Center) { Label(piece.shown, style = skin.label.copy(fontSize = skin.label.fontSize * 1.15f)) }
                repeat(across - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        TextButton(if (existing != null) "Change" else "Insert", { save() }, Modifier.align(Alignment.End), filled = true, enabled = source.text.isNotBlank())
    }
}

/** Puts a piece at the caret. Selected source goes into its first empty braces: select x, press √, get √x. */
internal fun insertPiece(source: TextFieldValue, latex: String): TextFieldValue {
    val from = source.selection.min
    val picked = source.text.substring(from, source.selection.max)
    val hole = latex.indexOf("{}")
    val piece = if (hole >= 0) latex.substring(0, hole + 1) + picked + latex.substring(hole + 1) else picked + latex
    val next = piece.indexOf("{}")
    val caret = if (next >= 0) next + 1 else piece.length
    return TextFieldValue(source.text.replaceRange(from, source.selection.max, piece), TextRange(from + caret))
}

@Composable
internal fun WordCount() {
    val ui = LocalEditorUi.current
    val stats = ui.controller.stats
    Column(Modifier.padding(8.dp)) {
        val minutes = (stats.words / 220f).let { if (it < 1f) "Under a minute" else "${it.toInt()} min" }
        for ((name, value) in listOf("Words" to "${stats.words}", "Selected words" to "${stats.selectedWords}", "Characters" to "${stats.characters}",
            "Pages" to "${stats.pages}", "Reading time" to minutes)) Setting(name) { Label(value, style = LocalSkin.current.strong) }
    }
}
