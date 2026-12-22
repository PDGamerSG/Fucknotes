package com.example.fucknotes.document.ui.panels

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.TableCell
import com.example.fucknotes.document.ui.DocumentCommand
import com.example.fucknotes.document.ui.TablePosition
import com.example.fucknotes.document.ui.toolbar.Field
import com.example.fucknotes.document.ui.toolbar.Glyphs
import com.example.fucknotes.document.ui.toolbar.Label
import com.example.fucknotes.document.ui.toolbar.LocalEditorUi
import com.example.fucknotes.document.ui.toolbar.LocalSkin
import com.example.fucknotes.document.ui.toolbar.MenuRow
import com.example.fucknotes.document.ui.toolbar.Recents
import com.example.fucknotes.document.ui.toolbar.Section
import com.example.fucknotes.document.ui.toolbar.TextButton
import com.example.fucknotes.document.ui.toolbar.pressable

internal enum class ColorUse(val none: String) {
    TEXT("Automatic"), HIGHLIGHT("No highlight"), SHADING("No shading"), CELLS("No shading"), PAGE("No colour")
}

/** Word's theme since 2023, light to dark, so that a colour picked here is one Word shows as its own. */
private val THEME = listOf(
    0xFFFFFFFF to "White", 0xFF000000 to "Black", 0xFFE8E8E8 to "Light grey", 0xFF0E2841 to "Navy", 0xFF156082 to "Teal blue",
    0xFFE97132 to "Orange", 0xFF196B24 to "Green", 0xFF0F9ED5 to "Blue", 0xFFA02B93 to "Purple", 0xFF4EA72E to "Lime green",
).map { (argb, name) -> argb.toInt() to name }

private val STANDARD = listOf(
    0xFFC00000 to "Dark red", 0xFFFF0000 to "Red", 0xFFFFC000 to "Amber", 0xFFFFFF00 to "Yellow", 0xFF92D050 to "Light green",
    0xFF00B050 to "Green", 0xFF00B0F0 to "Light blue", 0xFF0070C0 to "Blue", 0xFF002060 to "Dark blue", 0xFF7030A0 to "Purple",
).map { (argb, name) -> argb.toInt() to name }

/** Soft ones first: they keep black text readable. The bright ones are Word's own marker colours. */
private val MARKERS = listOf(
    0xFFFFF176 to "Yellow", 0xFFFFD59A to "Apricot", 0xFFFFC1CC to "Pink", 0xFFE3CCFF to "Lilac", 0xFFBFDDFF to "Sky",
    0xFFB8F0E4 to "Mint", 0xFFC9EFB1 to "Leaf", 0xFFE6E6E6 to "Grey", 0xFFFFE8D6 to "Sand", 0xFFD7E3EA to "Mist",
    0xFFFFFF00 to "Bright yellow", 0xFF00FF00 to "Bright green", 0xFF00FFFF to "Turquoise", 0xFFFF00FF to "Bright pink", 0xFFFF0000 to "Red",
    0xFF0000FF to "Blue", 0xFF008080 to "Teal", 0xFF008000 to "Green", 0xFF800080 to "Violet", 0xFF808000 to "Olive",
).map { (argb, name) -> argb.toInt() to name }

private fun tints(argb: Int): List<Int> {
    val color = Color(argb)
    val toWhite = { by: Float -> lerp(color, Color.White, by).toArgb() }
    val toBlack = { by: Float -> lerp(color, Color.Black, by).toArgb() }
    return when {
        color.luminance() > 0.7f -> listOf(0.05f, 0.15f, 0.25f, 0.35f, 0.5f).map(toBlack)
        color.luminance() < 0.001f -> listOf(0.5f, 0.35f, 0.25f, 0.15f, 0.05f).map(toWhite)
        else -> listOf(0.8f, 0.6f, 0.4f).map(toWhite) + listOf(0.25f, 0.5f).map(toBlack)
    }
}

/** The colours for one use, wired to its command. */
@Composable
internal fun ColorMenu(use: ColorUse) {
    val ui = LocalEditorUi.current
    val c = ui.controller
    val selection = c.selection
    val current = when (use) {
        ColorUse.TEXT -> selection.char.color
        ColorUse.HIGHLIGHT -> selection.char.highlight
        ColorUse.SHADING -> selection.paragraph.shading
        ColorUse.CELLS -> selection.table?.let { cellAt(it)?.shading }
        ColorUse.PAGE -> c.document.setup.pageColor.takeIf { it != 0 }
    }
    Palette(use, current) { argb ->
        when (use) {
            ColorUse.TEXT -> { if (argb != null) Recents.textColor = argb }
            ColorUse.HIGHLIGHT -> { if (argb != null) Recents.highlight = argb }
            else -> Unit
        }
        ui.choose(when (use) {
            ColorUse.TEXT -> if (argb == null) DocumentCommand.ClearColor(highlight = false) else DocumentCommand.Format(CharFormat(color = argb))
            ColorUse.HIGHLIGHT -> if (argb == null) DocumentCommand.ClearColor(highlight = true) else DocumentCommand.Format(CharFormat(highlight = argb))
            ColorUse.SHADING -> DocumentCommand.SetShading(argb)
            ColorUse.CELLS -> DocumentCommand.ShadeCells(argb)
            ColorUse.PAGE -> DocumentCommand.SetPage(c.document.setup.copy(pageColor = argb ?: 0))
        })
    }
}

/** The cell that covers a place in the grid, which merged cells make differ from its place in the row. */
internal fun cellAt(at: TablePosition): TableCell? {
    // For each column, how many more rows a cell from above reaches down.
    val taken = IntArray(at.table.columns.size)
    val above = arrayOfNulls<TableCell>(at.table.columns.size)
    for ((index, row) in at.table.rows.withIndex()) {
        val cells = row.cells.iterator()
        var column = 0
        while (column < taken.size) {
            if (taken[column] > 0) { taken[column]--; column++; continue }
            val cell = if (cells.hasNext()) cells.next() else break
            for (x in column until minOf(column + cell.columnSpan, taken.size)) { taken[x] = cell.rowSpan - 1; above[x] = cell }
            column += cell.columnSpan
        }
        if (index == at.row) return above.getOrNull(at.column)
    }
    return null
}

@Composable
internal fun Palette(use: ColorUse, current: Int?, onPick: (Int?) -> Unit) {
    var custom by remember { mutableStateOf(false) }
    val recent = remember { Recents.colors.toList() }
    fun pick(argb: Int) { Recents.color(argb); onPick(argb) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(6.dp)) {
        if (custom) return@Column CustomColor(current ?: 0xFF156082.toInt(), { custom = false }, { pick(it) })
        MenuRow(use.none, { onPick(null) }, selected = current == null, icon = Glyphs.close)
        if (use == ColorUse.HIGHLIGHT) {
            Section("Markers")
            for (row in MARKERS.chunked(10)) Swatches(row, current, { pick(it) })
        } else {
            Section("Theme colours")
            Swatches(THEME, current, { pick(it) })
            Spacer(Modifier.height(3.dp))
            val shades = remember { THEME.map { (argb, name) -> tints(argb) to name } }
            for (step in 0 until 5) Swatches(shades.map { (tints, name) -> tints[step] to "$name, shade ${step + 1}" }, current, { pick(it) }, joined = true)
            Section("Standard colours")
            Swatches(STANDARD, current, { pick(it) })
        }
        if (recent.isNotEmpty()) {
            Section("Recent")
            Swatches(recent.map { it to "#" + hex(it) }, current, { pick(it) })
        }
        Spacer(Modifier.height(4.dp))
        MenuRow("Custom colour…", { custom = true }, more = true)
    }
}

@Composable
private fun Swatches(colors: List<Pair<Int, String>>, current: Int?, onPick: (Int) -> Unit, joined: Boolean = false) {
    val skin = LocalSkin.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
        for ((argb, name) in colors) {
            val on = argb == current
            val shape = RoundedCornerShape(if (joined) 3.dp else 5.dp)
            Box(Modifier.weight(1f).height(if (skin.touch) 30.dp else 23.dp).pressable(name, on, tip = name, selectedColor = Color.Transparent) { onPick(argb) }
                .padding(horizontal = 2.dp, vertical = if (joined) 1.dp else 2.dp)) {
                Box(Modifier.fillMaxSize().clip(shape).background(Color(argb))
                    .border(if (on) 2.dp else 1.dp, if (on) skin.accent else skin.text.copy(alpha = 0.14f), shape), contentAlignment = Alignment.Center) {
                    if (on) Icon(Glyphs.check, null, Modifier.size(12.dp), if (Color(argb).luminance() > 0.45f) Color.Black else Color.White)
                }
            }
        }
        repeat(10 - colors.size) { Spacer(Modifier.weight(1f)) }
    }
}

/** A square of saturation and brightness, a strip of hues, and the number for those who have one. */
@Composable
private fun CustomColor(start: Int, onBack: () -> Unit, onPick: (Int) -> Unit) {
    val skin = LocalSkin.current
    val first = remember { hsv(start) }
    var hue by remember { mutableFloatStateOf(first[0]) }
    var saturation by remember { mutableFloatStateOf(first[1]) }
    var value by remember { mutableFloatStateOf(first[2]) }
    val color = Color.hsv(hue, saturation, value)
    var typed by remember { mutableStateOf<String?>(null) }
    MenuRow("All colours", onBack, icon = Glyphs.left)
    Canvas(Modifier.fillMaxWidth().padding(8.dp).aspectRatio(1.55f).clip(RoundedCornerShape(8.dp)).semantics { contentDescription = "Saturation and brightness" }
        .slide { at -> saturation = at.x; value = 1f - at.y; typed = null }) {
        drawRect(Brush.horizontalGradient(listOf(Color.White, Color.hsv(hue, 1f, 1f))))
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
        val at = Offset(saturation * size.width, (1 - value) * size.height)
        drawCircle(Color.Black.copy(alpha = 0.35f), 8.dp.toPx(), at, style = Stroke(1.dp.toPx()))
        drawCircle(Color.White, 7.dp.toPx(), at, style = Stroke(2.dp.toPx()))
    }
    Canvas(Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(if (skin.touch) 28.dp else 18.dp).clip(RoundedCornerShape(6.dp))
        .semantics { contentDescription = "Hue" }.slide { hue = (it.x * 360f).coerceIn(0f, 359.9f); typed = null }) {
        drawRect(Brush.horizontalGradient((0..6).map { Color.hsv((it * 60f).coerceAtMost(359.9f), 1f, 1f) }))
        drawCircle(Color.White, size.height / 2 - 2.dp.toPx(), Offset((hue / 360f * size.width).coerceIn(size.height / 2, size.width - size.height / 2), size.height / 2), style = Stroke(2.5.dp.toPx()))
    }
    Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        val box: Dp = if (skin.touch) 44.dp else 30.dp
        Box(Modifier.size(box).clip(RoundedCornerShape(7.dp)).background(color).border(1.dp, skin.line, RoundedCornerShape(7.dp)))
        Field(typed ?: hex(color.toArgb()), { text ->
            typed = text.removePrefix("#").filter { it.isLetterOrDigit() }.take(6).uppercase()
            parseHex(typed!!)?.let { hsv(it).let { (h, s, v) -> if (s > 0f && v > 0f) hue = h; saturation = s; value = v } }
        }, "Hex colour", Modifier.weight(1f), onDone = { onPick(typed?.let(::parseHex) ?: color.toArgb()) })
        TextButton("Use", { onPick(typed?.let(::parseHex) ?: color.toArgb()) }, filled = true)
    }
}

/** Follows the pointer from the press on, as fractions of the control. */
private fun Modifier.slide(onMove: (Offset) -> Unit) = pointerInput(Unit) {
    awaitEachGesture {
        fun report(at: Offset) = onMove(Offset((at.x / size.width).coerceIn(0f, 1f), (at.y / size.height).coerceIn(0f, 1f)))
        val down = awaitFirstDown()
        down.consume()
        report(down.position)
        drag(down.id) { it.consume(); report(it.position) }
    }
}

internal fun hex(argb: Int): String = (argb and 0xFFFFFF).toString(16).uppercase().padStart(6, '0')

/** Six digits, or the short form with three. */
internal fun parseHex(text: String): Int? {
    val digits = text.removePrefix("#").let { if (it.length == 3) it.map { d -> "$d$d" }.joinToString("") else it }
    return if (digits.length == 6) digits.toIntOrNull(16)?.let { it or (0xFF shl 24) } else null
}

internal fun hsv(argb: Int): FloatArray {
    val r = (argb shr 16 and 255) / 255f
    val g = (argb shr 8 and 255) / 255f
    val b = (argb and 255) / 255f
    val high = maxOf(r, g, b)
    val range = high - minOf(r, g, b)
    val hue = when {
        range == 0f -> 0f
        high == r -> 60f * (((g - b) / range + 6f) % 6f)
        high == g -> 60f * ((b - r) / range + 2f)
        else -> 60f * ((r - g) / range + 4f)
    }
    return floatArrayOf(hue, if (high == 0f) 0f else range / high, high)
}
