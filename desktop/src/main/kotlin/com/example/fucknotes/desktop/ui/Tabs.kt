package com.example.fucknotes.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.fucknotes.desktop.Glyph
import com.example.fucknotes.desktop.GlyphIcon
import com.example.fucknotes.desktop.LocalColors
import com.example.fucknotes.desktop.Type
import com.example.fucknotes.desktop.shownTitle

@Composable
internal fun TabStrip(desk: Desk, modifier: Modifier = Modifier) {
    Row(modifier.horizontalScroll(rememberScrollState()).height(28.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        for ((at, tab) in desk.tabs.withIndex()) key(tab.id) { TabChip(desk, at, tab) }
        IconButton(Glyph.PLUS, "Open another note", shortcut = Shortcut(androidx.compose.ui.input.key.Key.T, "T").label, size = 26.dp, icon = 15.dp) { desk.openPalette(newTab = true) }
    }
}

@Composable
private fun TabChip(desk: Desk, at: Int, tab: Tab) {
    val c = LocalColors.current
    val note = desk.head(tab.uid) ?: return
    val on = at == desk.active
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    var menuAt by remember { mutableStateOf<Offset?>(null) }
    val view = remember { BringIntoViewRequester() }
    LaunchedEffect(on) { if (on) view.bringIntoView() }
    Box(Modifier.bringIntoViewRequester(view)) {
        Row(
            Modifier.hoverable(source).fillMaxHeight().widthIn(min = 90.dp, max = 190.dp).pressable(rest = if (on) c.desk else androidx.compose.ui.graphics.Color.Transparent, role = Role.Tab) { desk.activate(at) }
                .onSecondaryClick(tab.id) { menuAt = it }
                .pointerInput(tab.id) {
                    awaitEachGesture {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Press && event.buttons.isTertiaryPressed) desk.closeTab(desk.tabs.indexOfFirst { it.id == tab.id })
                    }
                }.padding(start = 9.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            GlyphIcon(if (note.locked) Glyph.LOCK else kindGlyph(note.type), if (on) c.accent else c.faint, size = 14.dp)
            Text(note.shownTitle, Modifier.weight(1f, fill = false), style = Type.small, color = if (on) c.text else c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box(Modifier.size(18.dp).alpha(if (hovered || on) 1f else 0f).pressable { desk.closeTab(at) }.semantics { contentDescription = "Close tab" }, contentAlignment = Alignment.Center) {
                GlyphIcon(Glyph.CLOSE, c.faint, size = 11.dp)
            }
        }
        Menu(menuAt != null, { menuAt = null }, listOf(
            MenuItem.Action("Close tab") { desk.closeTab(at) },
            MenuItem.Action("Close other tabs", enabled = desk.tabs.size > 1) { desk.closeOtherTabs(at) },
            MenuItem.Line,
            MenuItem.Action("Move left", enabled = at > 0) { desk.moveTab(at, at - 1) },
            MenuItem.Action("Move right", enabled = at < desk.tabs.lastIndex) { desk.moveTab(at, at + 1) },
            MenuItem.Line,
            MenuItem.Action("Rename note…") { desk.dialog = DeskDialog.NoteName(tab.uid) },
        ), at = menuAt ?: Offset.Zero)
    }
}
