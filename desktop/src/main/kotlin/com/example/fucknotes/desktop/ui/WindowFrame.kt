package com.example.fucknotes.desktop.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.fucknotes.desktop.Glyph
import com.example.fucknotes.desktop.GlyphIcon
import com.example.fucknotes.desktop.LocalColors
import com.example.fucknotes.desktop.LocalMotion
import com.example.fucknotes.desktop.Type
import java.awt.Cursor
import kotlin.math.roundToInt

/** What the window around the content looks like on this system. */
internal class Chrome(
    /** Room the system's own window buttons take at the top left, when they lie on the content. */
    val buttons: Dp = 0.dp,
    /** The menu, where there is no menu bar. */
    val menu: Boolean = false,
    /** Makes a strip move the window. */
    val drag: @Composable (Modifier, @Composable () -> Unit) -> Unit = { modifier, content -> Box(modifier) { content() } },
)

private val STRIP = 38.dp
private const val SIDEBAR_MIN = 180
private const val LIST_MIN = 230

/** The three panes, the strip along their top, and everything that floats over them. */
@Composable
internal fun WindowFrame(
    bench: Workbench, covers: Covers, sync: SyncState, shell: ShellActions, chrome: Chrome, account: @Composable () -> Unit,
) {
    val desk = bench.desk
    val c = LocalColors.current
    val drag = remember { NoteDrag() }
    val settings = desk.settings.value
    val motion = LocalMotion.current
    var corner by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(
        Modifier.fillMaxSize().background(c.desk).onGloballyPositioned { corner = it.positionInWindow() }
            .onPreviewKeyEvent { if (drag.load != null && it.type == KeyEventType.KeyDown && it.key == Key.Escape) { drag.cancel(); true } else false },
    ) {
        // A narrow window has no room for three panes: there the sidebar comes over the others when asked for.
        val wide = maxWidth >= 860.dp
        val sidebar = settings.sidebar && wide
        val list = settings.list
        var floating by remember { mutableStateOf(false) }
        LaunchedEffect(wide, desk.place, desk.current) { floating = false }
        fun toggleSidebar() { if (wide) desk.settings.update { copy(sidebar = !sidebar) } else floating = !floating }
        val spare = maxWidth.value - 420
        val listWidth = settings.listWidth.coerceIn(LIST_MIN, (spare - if (sidebar) settings.sidebarWidth else 0).toInt().coerceAtLeast(LIST_MIN)).dp
        val sidebarWidth = settings.sidebarWidth.dp
        val sidebarShown by animateDpAsState(if (sidebar) sidebarWidth else 0.dp, motion.move())
        val listShown by animateDpAsState(if (list) listWidth else 0.dp, motion.move())
        Row(Modifier.fillMaxSize()) {
            if (sidebarShown > 0.dp) Pane(sidebarShown, sidebarWidth) {
                Column(Modifier.fillMaxSize().background(c.rail)) {
                    chrome.drag(Modifier.fillMaxWidth().height(STRIP)) { Strip(desk, shell, chrome, sidebarOpen = true, { toggleSidebar() }) }
                    Sidebar(desk, drag, sync, shell, Modifier.weight(1f))
                }
            }
            if (sidebar) Handle(settings.sidebarWidth, { desk.settings.remember { copy(sidebarWidth = it.coerceIn(SIDEBAR_MIN, 380)) } }, desk.settings::save)
            if (listShown > 0.dp) Pane(listShown, listWidth) {
                Column(Modifier.fillMaxSize().background(c.shelf)) {
                    if (!sidebar) chrome.drag(Modifier.fillMaxWidth().height(STRIP)) { Strip(desk, shell, chrome, sidebarOpen = false, { toggleSidebar() }) }
                    else chrome.drag(Modifier.fillMaxWidth().height(8.dp)) {}
                    NoteList(desk, drag, covers, shell, Modifier.weight(1f))
                }
            }
            if (list) Handle(settings.listWidth, { desk.settings.remember { copy(listWidth = it.coerceIn(LIST_MIN, 720)) } }, desk.settings::save)
            Column(Modifier.weight(1f).fillMaxHeight()) {
                chrome.drag(Modifier.fillMaxWidth().height(STRIP).background(c.rail)) {
                    Row(Modifier.fillMaxSize().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (!sidebar && !list) Strip(desk, shell, chrome, sidebarOpen = false, { toggleSidebar() })
                        TabStrip(desk, Modifier.weight(1f).padding(start = 8.dp))
                        IconButton(Glyph.COMMAND, "Go to anything", shortcut = Shortcut(Key.K, "K").label, size = 26.dp, icon = 15.dp) { desk.openPalette() }
                    }
                }
                Divider()
                NotePanes(bench, shell, Modifier.weight(1f).fillMaxWidth())
            }
        }
        if (floating) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { floating = false } }.background(Color.Black.copy(alpha = 0.18f))) {
            Column(
                Modifier.width(sidebarWidth).fillMaxHeight().shadow(20.dp, ambientColor = c.shadow, spotColor = c.shadow).background(c.rail).pointerInput(Unit) { detectTapGestures { } },
            ) {
                chrome.drag(Modifier.fillMaxWidth().height(STRIP)) { Strip(desk, shell, chrome, sidebarOpen = true, { toggleSidebar() }) }
                Sidebar(desk, drag, sync, shell, Modifier.weight(1f))
            }
        }
        drag.load?.let { Dragged(it, drag.pointer - corner) }
        ToastHost(desk, Modifier.align(Alignment.BottomCenter))
    }
    if (desk.palette) Palette(desk, shell)
    Dialogs(desk, account)
}

/** A pane keeps its full width while it slides, so its text does not wrap again on every frame. */
@Composable
private fun Pane(shown: Dp, full: Dp, content: @Composable () -> Unit) =
    Box(Modifier.width(shown).fillMaxHeight().clipToBounds(), contentAlignment = Alignment.CenterEnd) { Box(Modifier.requiredWidth(full).fillMaxHeight()) { content() } }

@Composable
private fun Strip(desk: Desk, shell: ShellActions, chrome: Chrome, sidebarOpen: Boolean, toggleSidebar: () -> Unit) {
    Row(Modifier.fillMaxHeight().padding(start = chrome.buttons + 8.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (chrome.menu) {
            var open by remember { mutableStateOf(false) }
            Box {
                IconButton(Glyph.MENU, "Menu", size = 26.dp, icon = 16.dp, selected = open) { open = true }
                Menu(open, { open = false }, if (open) commandMenus(desk, shell).map { MenuItem.Sub(it.label, null, true, it.entries.asMenu()) } else emptyList())
            }
        }
        IconButton(Glyph.SIDEBAR, if (sidebarOpen) "Hide sidebar" else "Show sidebar", size = 26.dp, icon = 16.dp, onClick = toggleSidebar)
        IconButton(Glyph.LIST_PANE, if (desk.settings.value.list) "Hide note list" else "Show note list", size = 26.dp, icon = 16.dp) { desk.settings.update { copy(list = !list) } }
        // The sidebar has the button for new notes; without it, one is here.
        if (!sidebarOpen) {
            var open by remember { mutableStateOf(false) }
            Box {
                IconButton(Glyph.COMPOSE, "New", size = 26.dp, icon = 16.dp, selected = open) { open = true }
                Menu(open, { open = false }, if (open) newNoteEntries(desk).asMenu() else emptyList())
            }
        }
    }
}

/** The line between two panes. It is drawn thin and grabbed wide. */
@Composable
private fun Handle(width: Int, onWidth: (Int) -> Unit, onDone: () -> Unit) {
    val density = LocalDensity.current.density
    var from by remember { mutableStateOf(0f) }
    Box(Modifier.width(1.dp).fillMaxHeight().background(LocalColors.current.line)) {
        Spacer(
            Modifier.requiredWidth(9.dp).fillMaxHeight().pointerHoverIcon(PointerIcon(Cursor(Cursor.E_RESIZE_CURSOR))).draggable(
                rememberDraggableState { by -> from += by / density; onWidth(from.roundToInt()) }, Orientation.Horizontal,
                onDragStarted = { from = width.toFloat() }, onDragStopped = { onDone() },
            ),
        )
    }
}

@Composable
private fun Dragged(load: NoteDrag.Load, at: Offset) {
    val c = LocalColors.current
    Row(
        Modifier.offset { IntOffset(at.x.roundToInt() + 12, at.y.roundToInt() + 8) }.shadow(12.dp, RoundedCornerShape(8.dp), ambientColor = c.shadow, spotColor = c.shadow)
            .background(c.chrome, RoundedCornerShape(8.dp)).border(1.dp, if (c.dark) Color.White.copy(alpha = 0.1f) else c.line, RoundedCornerShape(8.dp)).padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GlyphIcon(if (load.folder != null) Glyph.FOLDER else Glyph.NOTE, c.accent, size = 15.dp)
        Text(load.label.ifBlank { "Untitled" }.take(40), style = Type.medium, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
