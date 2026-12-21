package com.example.fucknotes.desktop.ink

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The buttons besides the pens, in the order they give way when the window is narrow: last first. */
internal enum class BarItem(val label: String, val key: String?, val icon: () -> ImageVector) {
    SELECT("Select", "V", { InkIcons.Lasso }),
    ERASER("Eraser", "E", { InkIcons.Eraser }),
    PAGES("Pages", null, { InkIcons.Pages }),
    PAPER("Paper", null, { InkIcons.Paper }),
    PICTURE("Add a picture", null, { InkIcons.Picture }),
    SHAPES("Shapes", "S", { InkIcons.Shapes }),
    ADD_PAGE("Add a page", null, { InkIcons.AddPage }),
    LASER("Temporary red highlighter (fades after you stop writing)", "R", { InkIcons.Highlighter }),
    HAND("Move the page", "G", { InkIcons.Hand });

    val notebookOnly: Boolean get() = this == PAGES || this == ADD_PAGE

    companion object {
        /** Left and right of the pens. */
        val Tools = listOf(SELECT, HAND, ERASER, SHAPES, LASER)
        val Page = listOf(PICTURE, PAPER, PAGES, ADD_PAGE)
    }
}

/** What fits on the bar, by width alone, so it can be checked without a window. */
internal data class BarPlan(val slot: Float, val items: Set<BarItem>, val pens: List<Int>) {
    val folded: Boolean get() = items.size < BarItem.entries.size

    companion object {
        const val SLOT = 38f
        const val TIGHT = 34f
        const val RULE = 9f
        const val PADDING = 5f

        /** The first four pens and two highlighters, as on the tablet, and always the pen in hand. */
        private fun slots(choice: ToolChoice): List<Int> {
            val all = choice.tray.indices
            val shown = all.filter { choice.tray[it].tool == InkTool.PEN }.take(4) + all.filter { choice.tray[it].tool == InkTool.HIGHLIGHTER }.take(2)
            return if (choice.pen in shown) shown else shown + choice.pen
        }

        private fun width(slot: Float, items: Int, pens: Int, more: Boolean) =
            // Undo, redo and the whole tray are always there.
            2 * PADDING + 3 * RULE + slot * (items + pens + 3 + if (more) 1 else 0)

        fun fit(width: Float, notebook: Boolean, choice: ToolChoice): BarPlan {
            val items = BarItem.entries.filter { notebook || !it.notebookOnly }
            val gone = BarItem.entries - items.toSet()
            val pens = slots(choice)
            for (slot in listOf(SLOT, TIGHT)) if (width(slot, items.size, pens.size, false) <= width) return BarPlan(slot, items.toSet() + gone, pens)
            // First the rare tools go behind "More", then the pens that can be found in the tray, then the rest.
            val few = pens.take(3).let { if (choice.pen in it) it else it.take(2) + choice.pen }
            for ((shown, least) in listOf(pens to 5, few to 4, listOf(choice.pen) to 0))
                for (count in items.size - 1 downTo least) if (width(TIGHT, count, shown.size, true) <= width) return BarPlan(TIGHT, items.take(count).toSet(), shown)
            return BarPlan(TIGHT, emptySet(), listOf(choice.pen))
        }
    }
}

@Composable
internal fun InkBar(desk: InkDesk, plan: BarPlan, night: Boolean, modifier: Modifier = Modifier) {
    val ink = desk.ink
    val choice = ink.choice
    val slot = plan.slot.dp
    val notebook = ink.state.notebook
    fun shown(items: List<BarItem>) = items.filter { it in plan.items && (notebook || !it.notebookOnly) }
    Row(modifier.floating(CircleShape).padding(BarPlan.PADDING.dp), verticalAlignment = Alignment.CenterVertically) {
        val tools = shown(BarItem.Tools)
        for (item in tools) Item(desk, item, slot)
        if (tools.isNotEmpty()) BarRule()
        for (index in plan.pens) {
            val pen = choice.tray[index]
            val on = choice.pen == index && choice.tool.isBrush
            Anchored { at ->
                PenButton(pen, on, night, slot, if (index < 9) "${index + 1}" else null) {
                    // The pen in hand opens to be changed; any other is picked up.
                    if (on) desk.toggle(InkPanel.PEN, at()) else { desk.close(); ink.usePen(index) }
                }
            }
        }
        Anchored { at -> ToolButton(InkIcons.Down, "All pens", on = desk.panel == InkPanel.TRAY, size = slot) { desk.toggle(InkPanel.TRAY, at()) } }
        BarRule()
        ToolButton(InkIcons.Undo, "Undo", shortcut("Z"), enabled = ink.keeper.undoSteps > 0, size = slot) { desk.close(); ink.undo() }
        ToolButton(InkIcons.Redo, "Redo", shortcut("Z", shift = true), enabled = ink.keeper.redoSteps > 0, size = slot) { desk.close(); ink.redo() }
        val page = shown(BarItem.Page)
        if (page.isNotEmpty() || plan.folded) BarRule()
        for (item in page) Item(desk, item, slot)
        if (plan.folded) Anchored { at -> ToolButton(InkIcons.More, "More tools", on = desk.panel == InkPanel.MORE, size = slot) { desk.toggle(InkPanel.MORE, at()) } }
    }
}

@Composable
private fun Item(desk: InkDesk, item: BarItem, slot: Dp) = Anchored { at ->
    ToolButton(item.icon(), item.label, item.key, on = desk.holds(item), size = slot,
        tint = if (item == BarItem.LASER) Color(0xffE84158) else null) { desk.press(item, at()) }
}

internal fun InkDesk.holds(item: BarItem): Boolean = when (item) {
    BarItem.SELECT -> ink.choice.tool == InkTool.LASSO
    BarItem.HAND -> ink.choice.tool == InkTool.PAN || ink.spaceHeld
    BarItem.ERASER -> ink.choice.tool == InkTool.ERASER
    BarItem.SHAPES -> ink.choice.tool == InkTool.SHAPE
    BarItem.LASER -> ink.choice.tool == InkTool.LASER
    BarItem.PAPER -> panel == InkPanel.PAPER
    BarItem.PAGES -> panel == InkPanel.PAGES
    BarItem.PICTURE, BarItem.ADD_PAGE -> false
}

/** A tool is taken in hand; the eraser and the shapes open their choices when they already are. */
internal fun InkDesk.press(item: BarItem, at: Float) {
    fun take(tool: InkTool, options: InkPanel? = null) {
        if (options != null && ink.choice.tool == tool) toggle(options, at) else { close(); ink.use(tool) }
    }
    when (item) {
        BarItem.SELECT -> take(InkTool.LASSO)
        BarItem.HAND -> take(InkTool.PAN)
        BarItem.LASER -> take(InkTool.LASER)
        BarItem.ERASER -> take(InkTool.ERASER, InkPanel.ERASER)
        BarItem.SHAPES -> { ink.use(InkTool.SHAPE); toggle(InkPanel.SHAPES, at) }
        BarItem.PICTURE -> choosePictures()
        BarItem.PAPER -> toggle(InkPanel.PAPER, at)
        BarItem.PAGES -> toggle(InkPanel.PAGES, at)
        BarItem.ADD_PAGE -> { close(); ink.addPage() }
    }
}

/** Tells a button where its middle is, so that what it opens appears under it. */
@Composable
private fun Anchored(content: @Composable (at: () -> Float) -> Unit) {
    val middle = remember { floatArrayOf(0f) }
    Box(Modifier.onGloballyPositioned { middle[0] = it.boundsInRoot().center.x }) { content { middle[0] } }
}
