package com.example.fucknotes.document.ui.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.example.fucknotes.document.Align
import com.example.fucknotes.document.ListItem
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.ParagraphBorder
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.ui.DocumentCommand
import com.example.fucknotes.document.ui.toolbar.Check
import com.example.fucknotes.document.ui.toolbar.Glyphs
import com.example.fucknotes.document.ui.toolbar.Label
import com.example.fucknotes.document.ui.toolbar.LocalEditorUi
import com.example.fucknotes.document.ui.toolbar.LocalSkin
import com.example.fucknotes.document.ui.toolbar.MenuButton
import com.example.fucknotes.document.ui.toolbar.MenuRow
import com.example.fucknotes.document.ui.toolbar.NumberField
import com.example.fucknotes.document.ui.toolbar.Rule
import com.example.fucknotes.document.ui.toolbar.Section
import com.example.fucknotes.document.ui.toolbar.Segmented
import com.example.fucknotes.document.ui.toolbar.Setting
import com.example.fucknotes.document.ui.toolbar.Skin
import com.example.fucknotes.document.ui.toolbar.keys
import com.example.fucknotes.document.ui.toolbar.number
import com.example.fucknotes.document.ui.toolbar.pressable
import java.util.Locale
import kotlin.math.abs

/** Lengths as the reader measures them. The document itself counts in points. */
internal object Measure {
    private val inches = Locale.getDefault().country in setOf("US", "LR", "MM")
    val unit = if (inches) " in" else " cm"
    private val points = if (inches) 72f else 72f / 2.54f
    val step = if (inches) 0.1f else 0.25f
    fun of(points: Float) = points / this.points
    fun toPoints(value: Float) = value * points
}

@Composable
internal fun LengthField(points: Float?, onCommit: (Float) -> Unit, label: String, modifier: Modifier = Modifier, from: Float = 0f, to: Float = 1500f) =
    NumberField(points?.let(Measure::of), { onCommit(Measure.toPoints(it)) }, label, modifier, Measure.unit, Measure.step, Measure.of(from)..Measure.of(to))

internal fun alignName(align: Align) = when (align) {
    Align.START -> "Align left"
    Align.CENTER -> "Centre"
    Align.END -> "Align right"
    Align.JUSTIFY -> "Justify"
}

internal fun alignIcon(align: Align): ImageVector = when (align) {
    Align.START -> Glyphs.alignStart
    Align.CENTER -> Glyphs.alignCenter
    Align.END -> Glyphs.alignEnd
    Align.JUSTIFY -> Glyphs.justify
}

@Composable
internal fun AlignMenu() {
    val ui = LocalEditorUi.current
    val current = ui.controller.selection.paragraph.align
    Column(Modifier.padding(6.dp)) {
        for (align in Align.entries) MenuRow(alignName(align), { ui.choose(DocumentCommand.SetAlign(align)) }, icon = alignIcon(align), selected = align == current)
    }
}

@Composable
internal fun SortMenu() {
    val ui = LocalEditorUi.current
    Column(Modifier.padding(6.dp)) {
        MenuRow("Sort A to Z", { ui.choose(DocumentCommand.SortParagraphs(descending = false)) })
        MenuRow("Sort Z to A", { ui.choose(DocumentCommand.SortParagraphs(descending = true)) })
    }
}

private val BULLETS = listOf("disc" to "•", "circle" to "○", "square" to "▪", "dash" to "–", "arrow" to "➤", "check" to "✓")
private val NUMBERS = listOf("1." to "1. 2. 3.", "1)" to "1) 2) 3)", "a." to "a. b. c.", "A." to "A. B. C.", "i." to "i. ii. iii.", "I." to "I. II. III.", "1.1." to "1. 1.1. 1.1.1.")

@Composable
internal fun ListMenu(kind: ListKind) {
    val ui = LocalEditorUi.current
    val skin = LocalSkin.current
    val list = ui.controller.selection.paragraph.list?.takeIf { it.kind == kind }
    val marker = list?.marker ?: if (list == null) null else if (kind == ListKind.BULLET) "disc" else "1."
    fun choose(name: String) {
        // Toggling with the marker that is there already would take the list away.
        if (name == marker) ui.closeAll() else ui.choose(DocumentCommand.ToggleList(kind, name))
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(8.dp)) {
        if (kind == ListKind.BULLET) for (row in BULLETS.chunked(3)) Row(Modifier.fillMaxWidth()) {
            for ((name, sign) in row) Box(Modifier.weight(1f).padding(3.dp).height(46.dp).pressable("Bullet $name", name == marker, background = skin.field) { choose(name) },
                contentAlignment = Alignment.Center) { Label(sign, style = skin.label.copy(fontSize = skin.label.fontSize * 1.35f)) }
        } else for (row in NUMBERS.chunked(2)) Row(Modifier.fillMaxWidth()) {
            for ((name, sign) in row) Box(Modifier.weight(1f).padding(3.dp).height(if (skin.touch) 46.dp else 36.dp)
                .pressable("Numbers $name", name == marker, background = skin.field) { choose(name) }, contentAlignment = Alignment.Center) { Label(sign) }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
        if (list == null) return@Column
        Rule()
        if (kind == ListKind.NUMBER) {
            Setting("Start at") {
                NumberField((list.startAt ?: 1).toFloat(), { ui.controller.perform(DocumentCommand.SetList(list.copy(startAt = it.toInt()))) }, "Start at", range = 1f..9999f)
            }
            if (list.startAt != null) MenuRow("Continue from the list before", { ui.choose(DocumentCommand.SetList(list.copy(startAt = null))) })
        }
        MenuRow("One level down", { ui.controller.perform(DocumentCommand.Indent(1)) }, icon = Glyphs.indent, enabled = list.level < 8)
        MenuRow("One level up", { ui.controller.perform(DocumentCommand.Indent(-1)) }, icon = Glyphs.outdent, enabled = list.level > 0)
        MenuRow("Remove the list", { ui.choose(DocumentCommand.SetList(null)) }, icon = Glyphs.close)
    }
}

@Composable
internal fun SpacingMenu() {
    val ui = LocalEditorUi.current
    val format = ui.controller.selection.paragraph
    Column(Modifier.verticalScroll(rememberScrollState()).padding(6.dp)) {
        val shortcuts = mapOf(1f to ui.keys("⌘1", "Ctrl+1"), 1.5f to ui.keys("⌘5", "Ctrl+5"), 2f to ui.keys("⌘2", "Ctrl+2"))
        for (lines in listOf(1f, 1.15f, 1.5f, 2f, 2.5f, 3f)) MenuRow(number(lines), { ui.choose(DocumentCommand.FormatParagraph(ParagraphFormat(lineSpacing = lines))) },
            selected = format.lineSpacing?.let { abs(it - lines) < 0.01f } == true, detail = shortcuts[lines])
        Rule()
        val before = (format.spaceBefore ?: 0f) > 0f
        val after = (format.spaceAfter ?: 0f) > 0f
        MenuRow(if (before) "Remove space before" else "Add space before", { ui.choose(DocumentCommand.FormatParagraph(ParagraphFormat(spaceBefore = if (before) 0f else 12f))) })
        MenuRow(if (after) "Remove space after" else "Add space after", { ui.choose(DocumentCommand.FormatParagraph(ParagraphFormat(spaceAfter = if (after) 0f else 8f))) })
        Rule()
        MenuButton(ui, "paragraph", "Paragraph", 312.dp, { ParagraphForm() }) { _, toggle -> MenuRow("Paragraph options", toggle, icon = Glyphs.pilcrow, more = true) }
    }
}

/** The numbers that the Layout tab shows as fields. */
internal enum class ParagraphNumber(val title: String, val isIndent: Boolean) {
    LEFT("Indent left", true), RIGHT("Indent right", true), BEFORE("Space before", false), AFTER("Space after", false);

    @Composable
    fun Field(modifier: Modifier) {
        val ui = LocalEditorUi.current
        val now = ui.controller.selection.paragraph
        fun set(format: ParagraphFormat) = ui.controller.perform(DocumentCommand.FormatParagraph(format))
        when (this) {
            LEFT -> LengthField(now.indentStart, { set(ParagraphFormat(indentStart = it)) }, "Indent from the left", modifier, to = 400f)
            RIGHT -> LengthField(now.indentEnd, { set(ParagraphFormat(indentEnd = it)) }, "Indent from the right", modifier, to = 400f)
            BEFORE -> NumberField(now.spaceBefore, { set(ParagraphFormat(spaceBefore = it)) }, "Space before", modifier, " pt", range = 0f..200f)
            AFTER -> NumberField(now.spaceAfter, { set(ParagraphFormat(spaceAfter = it)) }, "Space after", modifier, " pt", range = 0f..200f)
        }
    }
}

@Composable
internal fun ParagraphForm() {
    val ui = LocalEditorUi.current
    val now = ui.controller.selection.paragraph
    fun set(format: ParagraphFormat) = ui.controller.perform(DocumentCommand.FormatParagraph(format))
    Column(Modifier.verticalScroll(rememberScrollState()).padding(8.dp)) {
        Setting("Alignment") { Segmented(Align.entries, now.align, ::alignName, { ui.controller.perform(DocumentCommand.SetAlign(it)) }, icon = ::alignIcon) }
        Section("Indent")
        Setting("Left") { ParagraphNumber.LEFT.Field(Modifier) }
        Setting("Right") { ParagraphNumber.RIGHT.Field(Modifier) }
        val first = now.firstLine ?: 0f
        Setting("First line") {
            val kinds = listOf("None", "Indent", "Hang")
            Segmented(kinds, kinds[if (first > 0f) 1 else if (first < 0f) 2 else 0], { it }, {
                set(ParagraphFormat(firstLine = when (it) { "Indent" -> 36f; "Hang" -> -36f; else -> 0f }))
            })
        }
        if (first != 0f) Setting("By") { LengthField(abs(first), { set(ParagraphFormat(firstLine = if (first < 0f) -it else it)) }, "First line by", to = 300f) }
        Section("Spacing")
        Setting("Before") { ParagraphNumber.BEFORE.Field(Modifier) }
        Setting("After") { ParagraphNumber.AFTER.Field(Modifier) }
        Setting("Lines") { NumberField(now.lineSpacing, { set(ParagraphFormat(lineSpacing = it)) }, "Line spacing", step = 0.05f, range = 0.7f..5f) }
        Rule()
        Check("Keep with the next paragraph", now.keepWithNext == true, { set(ParagraphFormat(keepWithNext = it)) })
        Check("Start on a new page", now.pageBreakBefore == true, { set(ParagraphFormat(pageBreakBefore = it)) })
    }
}

@Composable
internal fun BorderMenu() {
    val ui = LocalEditorUi.current
    val skin = LocalSkin.current
    val now = ui.controller.selection.paragraph
    var color by remember { mutableStateOf(now.border?.color ?: 0xFF000000.toInt()) }
    var width by remember { mutableStateOf(now.border?.width ?: 0.75f) }
    val kinds = listOf(
        "No border" to ParagraphBorder(0), "Below" to ParagraphBorder(0, bottom = true), "Above" to ParagraphBorder(0, top = true),
        "Two lines" to ParagraphBorder(0, top = true, bottom = true), "Side bar" to ParagraphBorder(0, start = true),
        "Box" to ParagraphBorder(0, top = true, bottom = true, start = true, end = true),
    )
    fun sides(border: ParagraphBorder?) = border?.let { listOf(it.top, it.bottom, it.start, it.end) } ?: List(4) { false }
    fun apply(sides: ParagraphBorder) = ui.controller.perform(DocumentCommand.SetBorder(
        if (sides(sides).none { it }) null else sides.copy(color = color, width = width)))
    fun restyle() { now.border?.takeIf { sides(it).any { on -> on } }?.let(::apply) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(8.dp)) {
        for (row in kinds.chunked(3)) Row(Modifier.fillMaxWidth()) {
            for ((name, border) in row) {
                val on = sides(border) == sides(now.border)
                Column(Modifier.weight(1f).padding(2.dp).height(if (skin.touch) 72.dp else 64.dp).pressable(name, on) { apply(border) },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Box(Modifier.size(34.dp, 24.dp).drawBehind {
                        drawRect(skin.field)
                        val w = 2.dp.toPx()
                        fun line(a: Offset, b: Offset) = drawLine(if (on) skin.accent else skin.text, a, b, w)
                        if (border.top) line(Offset.Zero, Offset(size.width, 0f))
                        if (border.bottom) line(Offset(0f, size.height), Offset(size.width, size.height))
                        if (border.start) line(Offset.Zero, Offset(0f, size.height))
                        if (border.end) line(Offset(size.width, 0f), Offset(size.width, size.height))
                    })
                    Label(name, Modifier.padding(top = 6.dp), skin.small, skin.muted)
                }
            }
        }
        Setting("Line") {
            ColorChoice(color, "Border colour") { color = it ?: 0xFF000000.toInt(); restyle() }
            NumberField(width, { width = it; restyle() }, "Border width", unit = " pt", step = 0.25f, range = 0.25f..12f)
        }
        Rule()
        Setting("Shading") {
            ColorChoice(now.shading, "Shading colour") { ui.controller.perform(DocumentCommand.SetShading(it)) }
        }
    }
}

/** A swatch that opens the colours. Null is no colour at all. */
@Composable
internal fun ColorChoice(color: Int?, label: String, onPick: (Int?) -> Unit) {
    val ui = LocalEditorUi.current
    val skin = LocalSkin.current
    MenuButton(ui, "color-$label", label, 272.dp, { Palette(ColorUse.SHADING, color) { onPick(it); ui.closeTop() } }) { _, toggle ->
        Box(Modifier.size(skin.target).pressable(label, tip = label, onClick = toggle), contentAlignment = Alignment.Center) {
            val shape = RoundedCornerShape(5.dp)
            Box(Modifier.size(20.dp).clip(shape).background(color?.let(::Color) ?: Color.Transparent).border(1.dp, skin.text.copy(alpha = 0.3f), shape).drawBehind {
                if (color == null) drawLine(skin.muted, Offset(0f, size.height), Offset(size.width, 0f), 1.5.dp.toPx())
            })
        }
    }
    Spacer(Modifier.width(4.dp))
}
