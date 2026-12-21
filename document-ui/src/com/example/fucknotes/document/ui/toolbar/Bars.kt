package com.example.fucknotes.document.ui.toolbar

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import com.example.fucknotes.document.ui.DocumentCommand
import com.example.fucknotes.document.ui.SelectionInfo
import com.example.fucknotes.document.ui.panels.WordCount
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/** Undo, the tabs, and what opens beside the page; then one row of tools for the chosen tab. */
@Composable
internal fun Ribbon(ui: EditorUi, trailing: @Composable RowScope.() -> Unit) {
    val skin = LocalSkin.current
    val c = ui.controller
    Column(Modifier.fillMaxWidth().background(skin.bar)) {
        Row(Modifier.fillMaxWidth().height(if (skin.touch) 52.dp else 40.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(Glyphs.outline, "Outline", { ui.outline = !ui.outline; c.focusPage() }, selected = ui.outline)
            if (!c.readOnly) {
                UndoRedo(ui)
                Spacer(Modifier.width(8.dp))
                Segmented(ui.tabs, ui.tab, { it.title }, { ui.popovers.clear(); ui.tab = it; c.focusPage() })
            }
            Spacer(Modifier.weight(1f))
            AreaPill(ui)
            IconButton(Glyphs.find, "Find", { if (ui.find) ui.closeFind() else ui.openFind(false) }, selected = ui.find, shortcut = ui.keys("⌘F", "Ctrl+F"))
            IconButton(Glyphs.comment, "Comments", { ui.comments = !ui.comments; c.focusPage() }, selected = ui.comments)
            if (ui.width == EditorWidth.WIDE) IconButton(Glyphs.focus, "Focus mode", { ui.focus = true; c.focusPage() })
            trailing()
        }
        if (!c.readOnly) {
            val tab = ui.tab
            val tools = remember(ui, tab, skin.touch) { ui.tools(tab, skin.touch) }
            ToolRow(tools, Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 4.dp))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(skin.line))
    }
}

@Composable
private fun UndoRedo(ui: EditorUi) {
    val c = ui.controller
    IconButton(Glyphs.undo, "Undo", { ui.run(DocumentCommand.Undo) }, enabled = c.canUndo, shortcut = ui.keys("⌘Z", "Ctrl+Z"))
    IconButton(Glyphs.redo, "Redo", { ui.run(DocumentCommand.Redo) }, enabled = c.canRedo, shortcut = ui.keys("⌘⇧Z", "Ctrl+Y"))
}

/** Typing in a header looks much like typing in the text, so the bar says so and leads back. */
@Composable
private fun AreaPill(ui: EditorUi) {
    val skin = LocalSkin.current
    val name = when (ui.controller.selection.area) {
        SelectionInfo.Area.BODY -> return
        SelectionInfo.Area.HEADER -> "Header"
        SelectionInfo.Area.FOOTER -> "Footer"
        SelectionInfo.Area.FOOTNOTE -> "Footnote"
    }
    Row(Modifier.padding(horizontal = 6.dp).height(skin.control).pressable("Leave the ${name.lowercase()}", shape = CircleShape, background = skin.selected) {
        ui.run(DocumentCommand.EditArea(SelectionInfo.Area.BODY))
    }.padding(start = 12.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(name, style = skin.strong, color = skin.accent)
        Icon(Glyphs.close, null, Modifier.padding(start = 6.dp).size(14.dp), skin.accent)
    }
}

/** On a phone the page keeps the top; only what is not about formatting stays above it. */
@Composable
internal fun PhoneTop(ui: EditorUi, trailing: @Composable RowScope.() -> Unit) {
    val skin = LocalSkin.current
    val c = ui.controller
    Column(Modifier.fillMaxWidth().background(skin.bar)) {
        Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!c.readOnly) UndoRedo(ui)
            Label("${c.stats.currentPage} / ${c.stats.pages}", Modifier.weight(1f).padding(start = 10.dp), skin.small, skin.muted)
            AreaPill(ui)
            IconButton(Glyphs.find, "Find", { if (ui.find) ui.closeFind() else ui.openFind(false) }, selected = ui.find)
            IconButton(Glyphs.outline, "Outline", { ui.outline = !ui.outline }, selected = ui.outline)
            trailing()
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(skin.line))
    }
}

private val QUICK = listOf("bold", "italic", "underline", "color", "highlight", "bullets", "numbers", "checks", "outdent", "indent", "align", "spacing", "painter", "clear")
private val QUICK_INSERT = listOf("table", "picture", "camera", LINK, COMMENT)

/** One scrolling bar above the keyboard. "Aa" holds everything that is not on it. */
@Composable
internal fun PhoneBar(ui: EditorUi) {
    val skin = LocalSkin.current
    val selection = ui.controller.selection
    val special = when {
        selection.image != null -> Tab.PICTURE
        selection.table != null -> Tab.TABLE
        else -> null
    }
    val home = remember(ui) { homeTools(ui, touch = true).associateBy { it.id } }
    val insert = remember(ui) { insertTools(ui).associateBy { it.id } }
    val objects = remember(ui, special) { special?.let { ui.tools(it, true) }.orEmpty() }
    Column(Modifier.fillMaxWidth().background(skin.bar)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(skin.line))
        Row(Modifier.fillMaxWidth().height(50.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.padding(start = 6.dp).height(skin.control).pressable("All formatting", ui.popovers.any { it.id == "format" }, background = skin.field) {
                if (special != null) ui.tab = special
                ui.open(Popover("format", "Format", null) { FormatSheet(ui) })
            }.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Glyphs.letters, null, Modifier.size(24.dp), skin.accent) }
            VerticalRule(24.dp, Modifier.padding(start = 7.dp))
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (objects.isNotEmpty()) {
                    for (tool in objects) QuickTool(ui, tool)
                    VerticalRule(24.dp, Modifier.padding(horizontal = 5.dp))
                }
                if (selection.image == null) for (id in QUICK) home[id]?.let { QuickTool(ui, it) }
                VerticalRule(24.dp, Modifier.padding(horizontal = 5.dp))
                for (id in QUICK_INSERT) insert[id]?.let { QuickTool(ui, it) }
            }
        }
    }
}

/** Icons only, one target each. A tool with a menu besides its action opens it on a long press. */
@Composable
private fun QuickTool(ui: EditorUi, tool: Tool) {
    val skin = LocalSkin.current
    val on = tool.selected?.invoke()
    val menu = tool.menu
    fun open() { menu?.let { ui.open(Popover(tool.id, tool.label, null, tool.menuWidth, content = it)) } }
    Box(Modifier.width(46.dp).height(48.dp).padding(horizontal = 3.dp, vertical = 4.dp).pressable(tool.label, on, tool.enabled(), tip = tool.label,
        onLongClick = if (menu != null && tool.action != null) { { open() } } else null) { tool.action?.invoke() ?: open() }, contentAlignment = Alignment.Center) { ToolIcon(tool, on == true) }
}

@Composable
private fun FormatSheet(ui: EditorUi) {
    val skin = LocalSkin.current
    val tab = ui.tab
    val stats = ui.controller.stats
    Column {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            Segmented(ui.tabs, tab, { it.title }, { ui.tab = it })
        }
        val tools = remember(ui, tab) { ui.tools(tab, skin.touch) }
        ToolTiles(tools, Modifier.weight(1f, fill = false))
        Label("${stats.words} words · page ${stats.currentPage} of ${stats.pages}", Modifier.padding(start = 10.dp, top = 6.dp), skin.small, skin.muted)
    }
}

/** Finding, and with one more line replacing. The page marks the matches while it is open. */
@Composable
internal fun FindBar(ui: EditorUi) {
    val skin = LocalSkin.current
    val c = ui.controller
    val find = c.find
    val narrow = ui.width == EditorWidth.PHONE
    var query by remember { mutableStateOf(c.selection.text.takeIf { it.isNotBlank() && it.length < 60 && '\n' !in it } ?: find.query) }
    var with by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    fun search(text: String = query, case: Boolean = c.find.matchCase, whole: Boolean = c.find.wholeWord) = c.perform(DocumentCommand.Find(text, case, whole))
    LaunchedEffect(Unit) {
        if (query.isNotEmpty()) search()
        runCatching { focus.requestFocus() }
    }
    val count = when {
        query.isEmpty() -> ""
        find.matches == 0 -> "No matches"
        find.current < 0 -> "${find.matches} found"
        else -> "${find.current + 1} of ${find.matches}"
    }
    val steps = @Composable {
        IconButton(Glyphs.up, "Previous match", { c.perform(DocumentCommand.FindNext(backwards = true)) }, enabled = find.matches > 0, shortcut = ui.keys("⌘⇧G", "Shift+F3"))
        IconButton(Glyphs.down, "Next match", { c.perform(DocumentCommand.FindNext()) }, enabled = find.matches > 0, shortcut = ui.keys("⌘G", "F3"))
    }
    val options = @Composable {
        Toggle("Match case", find.matchCase) { search(case = !c.find.matchCase) }
        Toggle("Whole words", find.wholeWord) { search(whole = !c.find.wholeWord) }
    }
    val field = @Composable { modifier: Modifier ->
        Field(query, { query = it; search(it) }, "Find in document", modifier, Glyphs.find, focus = focus, onDone = { c.perform(DocumentCommand.FindNext(it)) },
            trailing = { Label(count, Modifier.padding(horizontal = 7.dp), skin.small, skin.muted) })
    }
    val replacing = @Composable { modifier: Modifier ->
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Field(with, { with = it }, "Replace with", Modifier.weight(1f), Glyphs.replace, onDone = { c.perform(DocumentCommand.Replace(with)) })
            TextButton("Replace", { c.perform(DocumentCommand.Replace(with)) }, enabled = find.matches > 0)
            TextButton("All", { c.perform(DocumentCommand.Replace(with, all = true)) }, enabled = find.matches > 0)
        }
    }
    val canReplace = ui.replace && !c.readOnly
    Column(Modifier.fillMaxWidth().background(skin.bar)) {
        val pad = Modifier.fillMaxWidth().padding(horizontal = if (narrow) 6.dp else 10.dp, vertical = 5.dp)
        if (narrow) {
            Row(pad, verticalAlignment = Alignment.CenterVertically) {
                field(Modifier.weight(1f))
                steps()
                IconButton(Glyphs.close, "Close find", ui::closeFind)
            }
            Row(pad.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                options()
                if (!c.readOnly) Toggle("Replace", ui.replace) { ui.replace = !ui.replace }
            }
            if (canReplace) replacing(pad)
        } else {
            val wide = ui.width == EditorWidth.WIDE
            Row(pad, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                field(if (canReplace && wide) Modifier.weight(1f) else Modifier.width(300.dp))
                Row { steps() }
                options()
                if (canReplace && wide) replacing(Modifier.weight(1.3f)) else Spacer(Modifier.weight(1f))
                if (!c.readOnly && !canReplace) TextButton("Replace…", { ui.replace = true })
                IconButton(Glyphs.close, "Close find", ui::closeFind)
            }
            if (canReplace && !wide) replacing(pad)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(skin.line))
    }
}

@Composable
private fun Toggle(text: String, on: Boolean, onClick: () -> Unit) {
    val skin = LocalSkin.current
    Box(Modifier.height(if (skin.touch) 40.dp else 28.dp).pressable(text, on, onClick = onClick).padding(horizontal = 9.dp), contentAlignment = Alignment.Center) {
        Label(text, color = if (on) skin.accent else skin.muted)
    }
}

/** Zoom runs from a quarter to five times. The slider is even in steps of "twice as large". */
internal const val ZOOM_MIN = 0.25f
internal const val ZOOM_MAX = 5f
private fun toSlider(zoom: Float) = (ln(zoom / ZOOM_MIN) / ln(ZOOM_MAX / ZOOM_MIN)).coerceIn(0f, 1f)
private fun toZoom(slider: Float) = (ZOOM_MIN * (ZOOM_MAX / ZOOM_MIN).pow(slider)).let { if (abs(it - 1f) < 0.05f) 1f else it }

@Composable
internal fun StatusBar(ui: EditorUi, fitWidth: () -> Unit) {
    val skin = LocalSkin.current
    val c = ui.controller
    val stats = c.stats
    Column(Modifier.fillMaxWidth().background(skin.bar)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(skin.line))
        Row(Modifier.fillMaxWidth().height(if (skin.touch) 40.dp else 27.dp).padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Label("Page ${stats.currentPage} of ${stats.pages}", style = skin.small, color = skin.muted)
            MenuButton(ui, "status-count", "Word count", 230.dp, { WordCount() }, Modifier.padding(start = 10.dp)) { _, toggle ->
                Box(Modifier.height(if (skin.touch) 36.dp else 22.dp).pressable(null, tip = "Word count", onClick = toggle).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                    Label(if (stats.selectedWords > 0) "${stats.selectedWords} of ${words(stats.words)}" else words(stats.words), style = skin.small, color = skin.muted)
                }
            }
            Spacer(Modifier.weight(1f))
            StatusIcon(Glyphs.minus, "Zoom out") { c.setZoom(step(c.zoom, -1)) }
            ZoomSlider(c.zoom, c::setZoom)
            StatusIcon(Glyphs.plus, "Zoom in") { c.setZoom(step(c.zoom, 1)) }
            MenuButton(ui, "zoom", "Zoom", 170.dp, {
                Column(Modifier.padding(6.dp)) {
                    MenuRow("Page width", { ui.closeAll(); fitWidth() }, icon = Glyphs.fitWidth)
                    Rule()
                    for (percent in listOf(50, 75, 100, 125, 150, 200)) MenuRow("$percent%", { ui.closeAll(); c.setZoom(percent / 100f) }, selected = (c.zoom * 100).roundToInt() == percent)
                }
            }) { _, toggle ->
                Box(Modifier.width(if (skin.touch) 56.dp else 46.dp).height(if (skin.touch) 36.dp else 22.dp).pressable("Zoom, ${(c.zoom * 100).roundToInt()} percent", tip = "Zoom", onClick = toggle),
                    contentAlignment = Alignment.Center) { Label("${(c.zoom * 100).roundToInt()}%", style = skin.small, color = skin.text) }
            }
        }
    }
}

internal fun words(count: Int) = if (count == 1) "1 word" else "${"%,d".format(count)} words"

/** The next round tenth in that direction. */
internal fun step(zoom: Float, by: Int): Float {
    val tenths = zoom * 10f
    val next = if (by > 0) floor(tenths + 0.001f) + 1 else ceil(tenths - 0.001f) - 1
    return (next / 10f).coerceIn(ZOOM_MIN, ZOOM_MAX)
}

@Composable
private fun StatusIcon(icon: ImageVector, label: String, onClick: () -> Unit) {
    val skin = LocalSkin.current
    Box(Modifier.size(if (skin.touch) 36.dp else 22.dp).pressable(label, tip = label, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(if (skin.touch) 17.dp else 14.dp), skin.muted)
    }
}

@Composable
private fun ZoomSlider(zoom: Float, onChange: (Float) -> Unit) {
    val skin = LocalSkin.current
    val change by rememberUpdatedState(onChange)
    Box(Modifier.padding(horizontal = 4.dp).width(if (skin.touch) 130.dp else 104.dp).height(if (skin.touch) 36.dp else 22.dp)
        .semantics {
            contentDescription = "Zoom"
            progressBarRangeInfo = ProgressBarRangeInfo(toSlider(zoom), 0f..1f)
            setProgress { change(toZoom(it)); true }
        }
        .pointerInput(Unit) {
            awaitEachGesture {
                val inset = 7.dp.toPx()
                fun report(x: Float) = change(toZoom(((x - inset) / (size.width - 2 * inset)).coerceIn(0f, 1f)))
                val down = awaitFirstDown()
                down.consume()
                report(down.position.x)
                drag(down.id) { it.consume(); report(it.position.x) }
            }
        }
        .drawBehind {
            val inset = 7.dp.toPx()
            val y = size.height / 2
            val h = 3.dp.toPx()
            val at = inset + toSlider(zoom) * (size.width - 2 * inset)
            drawRoundRect(skin.text.copy(alpha = 0.16f), Offset(inset, y - h / 2), Size(size.width - 2 * inset, h), CornerRadius(h))
            drawRoundRect(skin.accent, Offset(inset, y - h / 2), Size(at - inset, h), CornerRadius(h))
            val whole = inset + toSlider(1f) * (size.width - 2 * inset)
            drawCircle(skin.text.copy(alpha = 0.35f), 1.5.dp.toPx(), Offset(whole, y + 6.dp.toPx()))
            drawCircle(skin.accent, (if (skin.touch) 7.dp else 5.5.dp).toPx(), Offset(at, y))
        })
}
