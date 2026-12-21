package com.example.fucknotes.desktop.ink

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Canvas
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.fucknotes.desktop.InkBatch
import com.example.fucknotes.desktop.LocalColors
import com.example.fucknotes.desktop.inkColors
import com.example.fucknotes.desktop.nibOutline
import org.jetbrains.skia.Paint
import kotlin.math.roundToInt
import kotlin.math.sin

/** The panel that is open under the bar, if one is. The overview of the pages covers the page instead. */
@Composable
internal fun InkPanelContent(desk: InkDesk, panel: InkPanel, night: Boolean, mostHeight: Dp) {
    val shape = RoundedCornerShape(16.dp)
    Column(Modifier.floating(shape).width(if (panel == InkPanel.TRAY) 246.dp else 268.dp).heightIn(max = mostHeight)
        .verticalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) {
        when (panel) {
            InkPanel.PEN -> PenPanel(desk.ink, night)
            InkPanel.TRAY -> TrayPanel(desk, night)
            InkPanel.SHAPES -> ShapesPanel(desk.ink)
            InkPanel.ERASER -> EraserPanel(desk.ink)
            InkPanel.PAPER -> PaperPanel(desk.ink, night)
            InkPanel.MORE -> MorePanel(desk)
            InkPanel.PAGES, InkPanel.GO_TO -> Unit
        }
    }
}

@Composable
private fun PenPanel(ink: InkController, night: Boolean) {
    val pen = ink.choice.preset
    fun change(next: PenPreset) = ink.choose { it.withPreset(next) }
    Label("Pen")
    Choices {
        for (kind in listOf(InkTool.PEN, InkTool.MARKER, InkTool.HIGHLIGHTER, InkTool.DASHED))
            Choice(pen.copy(tool = kind).label, pen.tool == kind, kindIcon(kind)) { change(pen.copy(tool = kind)) }
    }
    Label("Colour")
    Swatches(InkColors, pen.colorArgb, { shown(it, pen.tool, night) }) { change(pen.copy(colorArgb = it)) }
    Label("Nib · ${points(pen.widthDp)}")
    Knob("Nib width", pen.widthDp, pen.widthRange) { change(pen.copy(widthDp = (it * 10).roundToInt() / 10f)) }
    Sample(pen, night)
}

/** A stroke of the pen as it will look on the page, drawn by the same code. */
@Composable
private fun Sample(pen: PenPreset, night: Boolean) {
    val shape = RoundedCornerShape(9.dp)
    val path = remember(pen.tool, pen.widthDp) {
        val n = 120
        val batch = InkBatch(FloatArray(n) { it * 1.75f }, FloatArray(n) { 9 * sin(it / 13f) }, FloatArray(n) { it * 0.009f },
            FloatArray(n) { Hand.QUICK + (Hand.SLOW - Hand.QUICK) * (0.5f + 0.5f * sin(it / 6.5f)) })
        nibOutline(pen.tool.name, pen.widthDp, 0.05f, false, batch).toPath()
    }
    Canvas(Modifier.fillMaxWidth().padding(top = 8.dp).height(58.dp).background(if (night) Color.Black else Color.White, shape)
        .border(1.dp, LocalColors.current.line, shape)) {
        val (day, dark) = inkColors(pen.tool.name, InkStroke.stored(pen.tool, pen.colorArgb))
        val canvas = drawContext.canvas.nativeCanvas
        canvas.save()
        canvas.translate(size.width / 2 - 104 * density, size.height / 2)
        canvas.scale(density, density)
        Paint().use { it.isAntiAlias = true; it.color = if (night) dark else day; canvas.drawPath(path, it) }
        canvas.restore()
    }
}

@Composable
internal fun Swatches(colors: List<Int>, chosen: Int, shown: (Int) -> Color, onPick: (Int) -> Unit) {
    for (row in colors.chunked(8)) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        for (argb in row) Swatch(shown(argb), argb == chosen, "Colour #%06x".format(argb and 0xffffff), 24.dp) { onPick(argb) }
    }
}

@Composable
private fun Knob(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onDone: () -> Unit = {}, onChange: (Float) -> Unit) =
    Slider(value, onChange, Modifier.height(30.dp).focusProperties { canFocus = false }.semantics { contentDescription = label },
        valueRange = range, onValueChangeFinished = onDone)

@Composable
private fun TrayPanel(desk: InkDesk, night: Boolean) {
    val ink = desk.ink
    val choice = ink.choice
    Label("All pens")
    for (row in choice.tray.indices.chunked(5)) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        for (index in row) PenButton(choice.tray[index], choice.pen == index && choice.tool.isBrush, night, 42.dp, if (index < 9) "${index + 1}" else null) {
            ink.usePen(index)
            desk.close()
        }
        repeat(5 - row.size) { Spacer(Modifier.size(42.dp)) }
    }
    Text("Click the pen in hand on the bar to change its colour and nib.", Modifier.padding(top = 8.dp),
        color = LocalColors.current.muted, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun ShapesPanel(ink: InkController) {
    val choice = ink.choice
    Label("Shape")
    Choices {
        for (shape in InkShape.entries) Choice(shape.label, choice.shape == shape, when (shape) {
            InkShape.LINE -> InkIcons.Line
            InkShape.ARROW -> InkIcons.Arrow
            InkShape.RECTANGLE -> InkIcons.Rectangle
            InkShape.CIRCLE -> InkIcons.Circle
        }) { ink.choose { it.copy(shape = shape) } }
    }
    Spacer(Modifier.height(8.dp))
    SwitchRow("Clean lines", choice.cleanShapes) { on -> ink.choose { it.copy(cleanShapes = on) } }
    Text("Shapes take the colour and nib of the last pen. Hold Shift for squares, circles and round angles.",
        Modifier.padding(top = 6.dp), color = LocalColors.current.muted, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun EraserPanel(ink: InkController) {
    val c = LocalColors.current
    val radius = ink.choice.eraserRadius
    Label("Eraser size · ${radius * 2} pt")
    Knob("Eraser size", radius.toFloat(), EraserRadiusRange.first.toFloat()..EraserRadiusRange.last.toFloat()) { value ->
        ink.choose { it.copy(eraserRadius = value.roundToInt()) }
    }
    Box(Modifier.fillMaxWidth().height(82.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(c.text.copy(alpha = 0.06f), radius * density)
            drawCircle(c.muted, radius * density, style = androidx.compose.ui.graphics.drawscope.Stroke(1.4f * density))
        }
    }
    Text("The eraser removes every stroke it touches.", color = c.muted, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun PaperPanel(ink: InkController, night: Boolean) {
    val state = ink.state
    val paper = state.paper
    Label("Paper")
    Choices {
        for ((style, label) in listOf("PLAIN" to "Plain", "LINED" to "Rule", "GRID" to "Grid", "DOTTED" to "Dot"))
            Choice(label, paper.paperStyle == style) { ink.paper { it.copy(paperStyle = style) } }
    }
    Label("Page appearance")
    Choices {
        Choice("Light", !night, InkIcons.Sun) { ink.paper { it.copy(appearance = "LIGHT") } }
        Choice("Dark", night, InkIcons.Moon) { ink.paper { it.copy(appearance = "DARK") } }
    }
    Label("Paper colour")
    // A colour only shows on a light page, so picking one turns the page light, as on the tablet.
    Tones(PaperColors, paper.colorArgb.takeIf { it != 0 } ?: 0xffffffff.toInt()) { argb -> ink.paper { it.copy(colorArgb = argb, appearance = "LIGHT") } }
    if (paper.paperStyle != "PLAIN") {
        Label("Line colour")
        Tones(LineColors, paper.lineColorArgb) { argb -> ink.paper { it.copy(lineColorArgb = argb) } }
        val stored = paper.lineSpacingDp.takeIf { it > 0 } ?: DEFAULT_RULE_SPACING
        // Dragging shows the number only; the page changes once, as one step to undo.
        var dragged by remember(stored) { mutableStateOf<Int?>(null) }
        Label("Line spacing · ${dragged ?: stored} pt")
        Knob("Line spacing", (dragged ?: stored).toFloat().coerceIn(RuleSpacingRange.first.toFloat(), RuleSpacingRange.last.toFloat()),
            RuleSpacingRange.first.toFloat()..RuleSpacingRange.last.toFloat(),
            onDone = { dragged?.let { spacing -> ink.paper { it.copy(lineSpacingDp = spacing) } } }) { dragged = it.roundToInt() }
    }
    // The pages of an imported PDF have a size of their own, which nothing should change.
    val spec = state.spec
    if (state.notebook && spec.custom == null) {
        Label("Page size")
        Choices {
            for (format in PageFormat.entries) Choice(format.label, spec.format == format) { ink.paper { it.copy(pageFormat = spec.copy(format = format).encode()) } }
        }
        Spacer(Modifier.height(6.dp))
        Choices {
            Choice("Portrait", !spec.landscape) { ink.paper { it.copy(pageFormat = spec.copy(landscape = false).encode()) } }
            Choice("Landscape", spec.landscape) { ink.paper { it.copy(pageFormat = spec.copy(landscape = true).encode()) } }
        }
    }
}

@Composable
private fun Tones(colors: List<Int>, chosen: Int, onPick: (Int) -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    for (argb in colors) Swatch(Color(argb), argb == chosen, "Colour #%06x".format(argb and 0xffffff)) { onPick(argb) }
}

/** What did not fit on the bar. */
@Composable
private fun MorePanel(desk: InkDesk) {
    val c = LocalColors.current
    val plan = BarPlan.fit(desk.barRoom, desk.ink.state.notebook, desk.ink.choice)
    Spacer(Modifier.height(8.dp))
    for (item in BarItem.Tools + BarItem.Page) {
        if (item in plan.items || (item.notebookOnly && !desk.ink.state.notebook)) continue
        val on = desk.holds(item)
        Row(Modifier.fillMaxWidth().height(38.dp).button(item.label, on = on, shape = RoundedCornerShape(9.dp)) { desk.press(item, desk.anchor) }
            .padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(item.icon(), null, Modifier.size(20.dp), tint = if (item == BarItem.LASER) Color(0xffE84158) else if (on) c.accent else c.text)
            Text(item.label.substringBefore(" ("), Modifier.padding(start = 11.dp).weight(1f), color = c.text, style = MaterialTheme.typography.bodyMedium)
            if (item.key != null) Text(item.key, color = c.muted, style = MaterialTheme.typography.bodySmall)
        }
    }
}
