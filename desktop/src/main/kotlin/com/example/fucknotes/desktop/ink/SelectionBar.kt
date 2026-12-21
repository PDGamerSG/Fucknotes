package com.example.fucknotes.desktop.ink

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** What can be done with what is selected, next to it. */
@Composable
internal fun SelectionBar(desk: InkDesk, night: Boolean, modifier: Modifier = Modifier) {
    val ink = desk.ink
    val selection = ink.selection ?: return
    // It would only be in the way of the drag.
    if (ink.gesture != null) return
    var coloring by remember(selection) { mutableStateOf(false) }
    Layout(modifier = modifier, content = {
        Column(Modifier.floating(RoundedCornerShape(if (coloring) 18.dp else 22.dp)).padding(horizontal = 6.dp, vertical = 3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val picture = selection.picture
                if (ink.crop != null) {
                    WordButton("Cancel") { ink.cancelCrop() }
                    BarRule()
                    WordButton("Crop", InkIcons.Done, strong = true) { desk.applyCrop() }
                    return@Row
                }
                if (picture != null) {
                    ToolButton(InkIcons.FitPage, "Fit to page", enabled = ink.state.notebook) { ink.fitPicture() }
                    ToolButton(InkIcons.Crop, "Crop") { ink.startCrop() }
                    ToolButton(InkIcons.Turn, "Rotate") { desk.turnPicture() }
                    BarRule()
                }
                if (selection.strokes.isNotEmpty()) ToolButton(InkIcons.Colors, "Colour", on = coloring) { coloring = !coloring }
                ToolButton(InkIcons.Duplicate, "Duplicate", shortcut("D")) { ink.duplicate() }
                ToolButton(InkIcons.Copy, "Copy", shortcut("C")) { desk.copy() }
                ToolButton(InkIcons.Trash, "Delete", "Del") { ink.delete() }
            }
            if (coloring) Column(Modifier.width(252.dp).padding(horizontal = 6.dp, vertical = 6.dp)) {
                val colors = selection.strokes.mapTo(HashSet()) { it.colorArgb or 0xff000000.toInt() }
                val tool = if (selection.strokes.all { it.tool == "HIGHLIGHTER" }) InkTool.HIGHLIGHTER else InkTool.PEN
                Swatches(InkColors, colors.singleOrNull() ?: 0, { shown(it, tool, night) }) { ink.recolor(it) }
            }
        }
    }) { measurables, constraints ->
        val bar = measurables.single().measure(constraints.copy(minWidth = 0, minHeight = 0))
        layout(constraints.maxWidth, constraints.maxHeight) {
            val box = ink.camera.toScreen(selection.bounds)
            val gap = 16.dp.toPx()
            val edge = 10.dp.toPx()
            val top = ink.camera.topRoom + edge / 2
            val above = box.top - gap - bar.height
            val below = box.bottom + gap
            // Over the selection if there is room, else under it, else inside it.
            val y = if (above >= top) above else if (below + bar.height + edge <= constraints.maxHeight) below else top
            val x = (box.center.x - bar.width / 2).coerceIn(edge, maxOf(edge, constraints.maxWidth - bar.width - edge))
            // Out of sight with the thing it belongs to.
            if (box.bottom > 0 && box.top < constraints.maxHeight) bar.place(IntOffset(x.roundToInt(), y.roundToInt()))
        }
    }
}
