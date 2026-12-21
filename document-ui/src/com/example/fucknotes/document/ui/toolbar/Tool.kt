package com.example.fucknotes.document.ui.toolbar

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * One control of the toolbar. It is described once and drawn in two ways: as an icon in the bar, and
 * as a tile with its name in the "More" menu and the phone's format sheet.
 *
 * The lambdas read the controller when a button is drawn. Typing then redraws only the buttons whose
 * answer changed, not the bar.
 */
internal class Tool(
    val id: String,
    val label: String,
    val icon: ImageVector,
    /** Tools of one group stand together; a line or a heading parts it from the next. */
    val group: String,
    /** The lowest goes to the "More" menu first when the bar is too narrow. */
    val priority: Int = 5,
    val shortcut: String? = null,
    /** The name on a tile, where there is room for one short word. */
    val short: String = label,
    /** Shows the name beside the icon in the bar too. */
    val named: Boolean = false,
    val selected: (() -> Boolean)? = null,
    val enabled: () -> Boolean = { true },
    /** The colour it applies, drawn under the icon. Null draws an empty bar. */
    val color: (() -> Int?)? = null,
    /** Replaces the button by a control of its own, [fieldWidth] wide in the bar. */
    val fieldWidth: Dp = 0.dp,
    val field: (@Composable (Modifier) -> Unit)? = null,
    val menuWidth: Dp = 260.dp,
    /** With an [action] too, an arrow beside the button opens the menu. */
    val menu: (@Composable () -> Unit)? = null,
    val action: (() -> Unit)? = null,
)

/**
 * Which tools stay in a bar of [available] width. When not all fit, room for the "More" button is
 * kept and the lowest [priorities] leave, the rightmost first among equals. [divider] is what a change of
 * [groups] between two neighbours costs.
 */
internal fun fitTools(widths: List<Float>, priorities: List<Int>, groups: List<String>, divider: Float, available: Float, more: Float): Set<Int> {
    val kept = widths.indices.toMutableSet()
    fun taken(): Float {
        val shown = kept.sorted()
        return shown.sumOf { widths[it].toDouble() }.toFloat() + shown.zipWithNext().count { (a, b) -> groups[a] != groups[b] } * divider
    }
    if (taken() <= available) return kept
    val leaving = widths.indices.sortedWith(compareBy({ priorities[it] }, { -it }))
    for (index in leaving) {
        kept -= index
        if (taken() + more <= available) break
    }
    return kept
}

@Composable
internal fun ToolRow(tools: List<Tool>, modifier: Modifier = Modifier) {
    val skin = LocalSkin.current
    val ui = LocalEditorUi.current
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val widths = remember(tools, skin, density) { tools.map { it.barWidth(skin) { text -> with(density) { measurer.measure(text, skin.label, maxLines = 1).size.width.toDp() } } } }
    BoxWithConstraints(modifier.height(if (skin.touch) 54.dp else 42.dp), contentAlignment = Alignment.CenterStart) {
        val kept = remember(widths, maxWidth) {
            fitTools(widths.map { it.value }, tools.map { it.priority }, tools.map { it.group }, DIVIDER.value, maxWidth.value, skin.target.value)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            var before: Tool? = null
            for ((index, tool) in tools.withIndex()) {
                if (index !in kept) continue
                if (before != null && before.group != tool.group) VerticalRule(if (skin.touch) 24.dp else 18.dp, Modifier.padding(horizontal = (DIVIDER - 1.dp) / 2))
                BarTool(tool, widths[index])
                before = tool
            }
            if (kept.size < tools.size) MenuButton(ui, "more", "More tools", 344.dp, content = {
                ToolTiles(tools.filterIndexed { index, _ -> index !in kept }, headings = false)
            }) { open, onClick -> IconButton(Glyphs.more, "More tools", onClick, selected = open) }
        }
    }
}

private val DIVIDER = 13.dp

private fun Tool.barWidth(skin: Skin, text: (String) -> Dp): Dp = when {
    field != null -> fieldWidth + 6.dp + if (named) text(label) + 12.dp else 0.dp
    named -> skin.icon + text(label) + 25.dp + if (menu != null) CHEVRON else 0.dp
    menu != null && action != null -> skin.target + if (skin.touch) 26.dp else 17.dp
    menu != null -> skin.target + CHEVRON - 2.dp
    else -> skin.target
}

private val CHEVRON = 14.dp

/** Opens a menu below what [button] draws, or closes it again. */
@Composable
internal fun MenuButton(ui: EditorUi, id: String, title: String, width: Dp, content: @Composable () -> Unit,
    modifier: Modifier = Modifier, button: @Composable (open: Boolean, onClick: () -> Unit) -> Unit) {
    val place = remember { Place() }
    Box(modifier.place(place), contentAlignment = Alignment.CenterStart) {
        button(ui.popovers.any { it.id == id }) {
            if (ui.popovers.lastOrNull()?.id == id) ui.closeTop()
            else ui.open(Popover(id, title, place.coordinates, width, content = content))
        }
    }
}

@Composable
private fun BarTool(tool: Tool, width: Dp) {
    val skin = LocalSkin.current
    val ui = LocalEditorUi.current
    if (tool.field != null) return Row(Modifier.width(width).padding(horizontal = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        if (tool.named) Label(tool.label, Modifier.padding(start = 4.dp, end = 8.dp), color = skin.muted)
        tool.field.invoke(Modifier.weight(1f))
    }
    val on = tool.selected?.invoke()
    val enabled = tool.enabled()
    val menu = tool.menu
    if (menu == null) {
        if (tool.named) NamedButton(tool, on, enabled, Modifier.width(width), tool.action!!)
        else IconButton(tool.icon, tool.label, tool.action!!, selected = on, enabled = enabled, shortcut = tool.shortcut)
        return
    }
    MenuButton(ui, tool.id, tool.label, tool.menuWidth, menu, Modifier.width(width).height(skin.target)) { open, toggle ->
        when {
            tool.named -> NamedButton(tool, open || on == true, enabled, Modifier.fillMaxWidth(), toggle)
            tool.action != null -> Row(Modifier.fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                val inset = (skin.target - skin.control) / 2
                Box(Modifier.padding(start = inset).size(skin.control)
                    .pressable(tool.label, on, enabled, RoundedCornerShape(topStart = 7.dp, bottomStart = 7.dp), tool.label, tool.shortcut, onClick = tool.action),
                    contentAlignment = Alignment.Center) { ToolIcon(tool, on == true) }
                Box(Modifier.width(if (skin.touch) 26.dp else 17.dp).height(skin.control)
                    .pressable("${tool.label} options", open.takeIf { it }, enabled, RoundedCornerShape(topEnd = 7.dp, bottomEnd = 7.dp), "${tool.label} options", onClick = toggle),
                    contentAlignment = Alignment.Center) { Chevron() }
            }
            else -> Box(Modifier.fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
                Row(Modifier.padding(start = 2.dp).height(skin.control).fillMaxWidth()
                    .pressable(tool.label, open || on == true, enabled, tip = tool.label, shortcut = tool.shortcut, onClick = toggle),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    ToolIcon(tool, on == true)
                    Chevron(Modifier.padding(start = 1.dp))
                }
            }
        }
    }
}

@Composable
internal fun Chevron(modifier: Modifier = Modifier) =
    Icon(Glyphs.down, null, modifier.size(12.dp), LocalSkin.current.muted)

@Composable
private fun NamedButton(tool: Tool, on: Boolean?, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val skin = LocalSkin.current
    Row(modifier.height(skin.control).pressable(tool.label, on, enabled, tip = tool.shortcut?.let { tool.label }, shortcut = tool.shortcut, onClick = onClick)
        .padding(horizontal = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        ToolIcon(tool, on == true)
        Spacer(Modifier.width(7.dp))
        Label(tool.label, color = if (on == true) skin.accent else skin.text)
        if (tool.menu != null) Chevron(Modifier.padding(start = 2.dp))
    }
}

@Composable
internal fun ToolIcon(tool: Tool, on: Boolean) {
    val skin = LocalSkin.current
    Box(contentAlignment = Alignment.BottomCenter) {
        val color = tool.color
        Icon(tool.icon, null, Modifier.offset(y = if (color != null) (-1.5).dp else 0.dp).size(skin.icon), if (on) skin.accent else skin.text.copy(alpha = 0.82f))
        if (color != null) {
            val shown = color()?.let { Color(it) }
            Box(Modifier.width(skin.icon - 3.dp).height(3.dp).clip(RoundedCornerShape(1.5.dp))
                .background(shown?.let { legible(it, skin.bar, it) } ?: skin.muted.copy(alpha = 0.4f)))
        }
    }
}

/** Tools with their names, in groups. Tools with a control of their own take a full line. */
@Composable
internal fun ToolTiles(tools: List<Tool>, modifier: Modifier = Modifier, headings: Boolean = true) {
    val skin = LocalSkin.current
    Column(modifier.verticalScroll(rememberScrollState()).padding(6.dp)) {
        tools.groupBy { it.group }.entries.forEachIndexed { index, (name, members) ->
            // A field says its own name, so a heading of its own would only repeat it.
            if (headings) { if (members.any { it.field == null }) Section(name) } else if (index > 0) Rule()
            for (tool in members.filter { it.field != null }) Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(tool.label, Modifier.width(104.dp).padding(start = 4.dp), color = skin.muted)
                tool.field!!(Modifier.weight(1f))
            }
            for (row in members.filter { it.field == null }.chunked(4)) Row(Modifier.fillMaxWidth()) {
                for (tool in row) Tile(tool, Modifier.weight(1f))
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Tile(tool: Tool, modifier: Modifier) {
    val skin = LocalSkin.current
    val ui = LocalEditorUi.current
    val on = tool.selected?.invoke()
    val menu = tool.menu
    val draw = @Composable { open: Boolean, onClick: () -> Unit ->
        Column(Modifier.fillMaxWidth().padding(2.dp).height(if (skin.touch) 62.dp else 52.dp)
            .pressable(tool.label, open || on == true, tool.enabled(), onClick = onClick).padding(horizontal = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (menu != null) Spacer(Modifier.width(12.dp))
                ToolIcon(tool, on == true)
                if (menu != null) Chevron()
            }
            Label(tool.short, Modifier.padding(top = 5.dp), skin.small, if (on == true) skin.accent else skin.muted)
        }
    }
    if (menu != null) MenuButton(ui, tool.id, tool.label, tool.menuWidth, menu, modifier) { open, toggle -> draw(open, toggle) }
    else Box(modifier) { draw(false, tool.action!!) }
}
