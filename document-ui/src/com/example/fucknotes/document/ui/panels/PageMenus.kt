package com.example.fucknotes.document.ui.panels

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.fucknotes.document.Align
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.Field
import com.example.fucknotes.document.PageSetup
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.Span
import com.example.fucknotes.document.ui.DocumentCommand
import com.example.fucknotes.document.ui.SelectionInfo
import com.example.fucknotes.document.ui.toolbar.Check
import com.example.fucknotes.document.ui.toolbar.Glyphs
import com.example.fucknotes.document.ui.toolbar.LocalEditorUi
import com.example.fucknotes.document.ui.toolbar.MenuButton
import com.example.fucknotes.document.ui.toolbar.MenuRow
import com.example.fucknotes.document.ui.toolbar.Rule
import com.example.fucknotes.document.ui.toolbar.Section
import com.example.fucknotes.document.ui.toolbar.Segmented
import com.example.fucknotes.document.ui.toolbar.Setting
import com.example.fucknotes.document.ui.toolbar.number
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Width and height upright, in points. */
private val SIZES = listOf(
    Triple("A4", 595.3f, 841.9f), Triple("A5", 419.5f, 595.3f), Triple("A3", 841.9f, 1190.6f), Triple("B5", 498.9f, 708.7f),
    Triple("Letter", 612f, 792f), Triple("Legal", 612f, 1008f), Triple("Tabloid", 792f, 1224f), Triple("Executive", 522f, 756f),
)

private class Margins(val name: String, val top: Float, val side: Float)

private val MARGINS = listOf(Margins("Normal", 72f, 72f), Margins("Narrow", 36f, 36f), Margins("Moderate", 72f, 54f), Margins("Wide", 72f, 144f))

private val PageSetup.landscape get() = width > height

private fun size(points: Float) = number(Measure.of(points))

@Composable
internal fun PageSizeMenu() {
    val ui = LocalEditorUi.current
    val setup = ui.controller.document.setup
    Column(Modifier.verticalScroll(rememberScrollState()).padding(6.dp)) {
        for ((name, width, height) in SIZES) {
            val on = abs(min(setup.width, setup.height) - width) < 1.5f && abs(max(setup.width, setup.height) - height) < 1.5f
            MenuRow(name, { ui.choose(DocumentCommand.SetPage(if (setup.landscape) setup.copy(width = height, height = width) else setup.copy(width = width, height = height))) },
                selected = on, detail = "${size(width)} × ${size(height)}${Measure.unit}")
        }
        Rule()
        // The page must keep room for text between its margins.
        Setting("Width") { LengthField(setup.width, { ui.controller.perform(DocumentCommand.SetPage(setup.copy(width = it))) }, "Page width", from = setup.marginLeft + setup.marginRight + 72f, to = 1584f) }
        Setting("Height") { LengthField(setup.height, { ui.controller.perform(DocumentCommand.SetPage(setup.copy(height = it))) }, "Page height", from = setup.marginTop + setup.marginBottom + 72f, to = 1584f) }
    }
}

@Composable
internal fun OrientationMenu() {
    val ui = LocalEditorUi.current
    val setup = ui.controller.document.setup
    fun turn(landscape: Boolean) = if (landscape == setup.landscape) ui.closeAll()
        // The margins turn with the sheet, as they do on paper.
        else ui.choose(DocumentCommand.SetPage(setup.copy(width = setup.height, height = setup.width, marginTop = setup.marginLeft, marginLeft = setup.marginBottom,
            marginBottom = setup.marginRight, marginRight = setup.marginTop)))
    Column(Modifier.padding(6.dp)) {
        MenuRow("Portrait", { turn(false) }, icon = Glyphs.pageSize, selected = !setup.landscape)
        MenuRow("Landscape", { turn(true) }, icon = Glyphs.orientation, selected = setup.landscape)
    }
}

@Composable
internal fun MarginsMenu() {
    val ui = LocalEditorUi.current
    val setup = ui.controller.document.setup
    fun set(setup: PageSetup) = ui.controller.perform(DocumentCommand.SetPage(setup))
    Column(Modifier.verticalScroll(rememberScrollState()).padding(6.dp)) {
        for (margins in MARGINS) MenuRow(margins.name, {
            ui.choose(DocumentCommand.SetPage(setup.copy(marginTop = margins.top, marginBottom = margins.top, marginLeft = margins.side, marginRight = margins.side)))
        }, selected = setup.marginTop == margins.top && setup.marginBottom == margins.top && setup.marginLeft == margins.side && setup.marginRight == margins.side,
            detail = if (margins.top == margins.side) "${size(margins.top)}${Measure.unit}" else "${size(margins.top)}, ${size(margins.side)}${Measure.unit}")
        Rule()
        val wide = setup.width - 72f
        val high = setup.height - 72f
        Setting("Top") { LengthField(setup.marginTop, { set(setup.copy(marginTop = it)) }, "Top margin", to = high - setup.marginBottom) }
        Setting("Bottom") { LengthField(setup.marginBottom, { set(setup.copy(marginBottom = it)) }, "Bottom margin", to = high - setup.marginTop) }
        Setting("Left") { LengthField(setup.marginLeft, { set(setup.copy(marginLeft = it)) }, "Left margin", to = wide - setup.marginRight) }
        Setting("Right") { LengthField(setup.marginRight, { set(setup.copy(marginRight = it)) }, "Right margin", to = wide - setup.marginLeft) }
    }
}

@Composable
internal fun HeaderFooterMenu() {
    val ui = LocalEditorUi.current
    val document = ui.controller.document
    val area = ui.controller.selection.area
    Column(Modifier.verticalScroll(rememberScrollState()).padding(6.dp)) {
        MenuRow("Edit header", { ui.choose(DocumentCommand.EditArea(SelectionInfo.Area.HEADER)) }, icon = Glyphs.header, selected = area == SelectionInfo.Area.HEADER)
        MenuRow("Edit footer", { ui.choose(DocumentCommand.EditArea(SelectionInfo.Area.FOOTER)) }, icon = Glyphs.footer, selected = area == SelectionInfo.Area.FOOTER)
        if (area != SelectionInfo.Area.BODY) MenuRow("Back to the text", { ui.choose(DocumentCommand.EditArea(SelectionInfo.Area.BODY)) }, icon = Glyphs.left)
        MenuButton(ui, "numbering-from-header", "Page number", 280.dp, { PageNumberMenu() }) { _, toggle -> MenuRow("Page number", toggle, icon = Glyphs.pageNumber, more = true) }
        Rule()
        Check("Different on the first page", document.setup.differentFirstPage, { ui.controller.perform(DocumentCommand.SetPage(document.setup.copy(differentFirstPage = it))) })
        Section("From the edge of the paper")
        Setting("Header") { LengthField(document.setup.headerDistance, { ui.controller.perform(DocumentCommand.SetPage(document.setup.copy(headerDistance = it))) }, "Header from edge", to = 200f) }
        Setting("Footer") { LengthField(document.setup.footerDistance, { ui.controller.perform(DocumentCommand.SetPage(document.setup.copy(footerDistance = it))) }, "Footer from edge", to = 200f) }
        if (document.header.isNotEmpty() || document.footer.isNotEmpty()) {
            Rule()
            if (document.header.isNotEmpty()) MenuRow("Remove header", { ui.choose(DocumentCommand.SetHeaderFooter(header = emptyList())) }, icon = Glyphs.trash, danger = true)
            if (document.footer.isNotEmpty()) MenuRow("Remove footer", { ui.choose(DocumentCommand.SetHeaderFooter(footer = emptyList())) }, icon = Glyphs.trash, danger = true)
        }
    }
}

/** How a page number reads. */
internal enum class NumberStyle(val sample: String) { PLAIN("1"), PAGE("Page 1"), OF("1 of 9"), PAGE_OF("Page 1 of 9") }

@Composable
internal fun PageNumberMenu() {
    val ui = LocalEditorUi.current
    val document = ui.controller.document
    val inHeader = document.header.any(::isPageNumber)
    var top by remember { mutableStateOf(inHeader) }
    var style by remember { mutableStateOf(NumberStyle.PLAIN) }
    val now = (if (top) document.header else document.footer).firstOrNull(::isPageNumber)
    fun apply(align: Align?) {
        val number = align?.let { pageNumber(style, it) }
        ui.controller.perform(DocumentCommand.SetHeaderFooter(
            header = if (top || inHeader) withPageNumber(document.header, number.takeIf { top }) else null,
            footer = if (!top || document.footer.any(::isPageNumber)) withPageNumber(document.footer, number.takeIf { !top }) else null,
        ))
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(8.dp)) {
        Segmented(listOf(true, false), top, { if (it) "At the top" else "At the bottom" }, { top = it }, Modifier.fillMaxWidth(), fill = true)
        Section("Shown as")
        for (row in NumberStyle.entries.chunked(2)) Row(Modifier.fillMaxWidth()) {
            for (kind in row) MenuRow(kind.sample, { style = kind }, Modifier.weight(1f), selected = kind == style)
        }
        Section("Place it")
        Segmented(listOf(Align.START, Align.CENTER, Align.END), now?.let { it.format.align ?: Align.START }, ::alignName, { apply(it); ui.closeAll() }, Modifier.fillMaxWidth(), icon = ::alignIcon, fill = true)
        if (now != null) {
            Rule()
            MenuRow("Remove page numbers", { apply(null); ui.closeAll() }, icon = Glyphs.trash, danger = true)
        }
    }
}

internal fun isPageNumber(paragraph: Paragraph) = paragraph.spans.any { it.format.field == Field.PAGE }

internal fun pageNumber(style: NumberStyle, align: Align): Paragraph {
    val sign = CharFormat.OBJECT
    val text = when (style) {
        NumberStyle.PLAIN -> "$sign"
        NumberStyle.PAGE -> "Page $sign"
        NumberStyle.OF -> "$sign of $sign"
        NumberStyle.PAGE_OF -> "Page $sign of $sign"
    }
    val places = text.indices.filter { text[it] == sign }
    return Paragraph(text = text, format = ParagraphFormat(align = align),
        spans = places.mapIndexed { index, at -> Span(at, at + 1, CharFormat(field = if (index == 0) Field.PAGE else Field.PAGES)) })
}

/** Puts the number in the place of the one before, or below what the header already says. Null takes it out. */
internal fun withPageNumber(paragraphs: List<Paragraph>, number: Paragraph?): List<Paragraph> {
    val at = paragraphs.indexOfFirst(::isPageNumber)
    val others = paragraphs.filterNot(::isPageNumber)
    if (number == null) return others
    val words = others.filter { it.text.isNotBlank() }
    return if (words.isEmpty()) listOf(number) else if (at >= 0) others.toMutableList().apply { add(at.coerceAtMost(size), number) } else others + number
}
