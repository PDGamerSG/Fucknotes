package com.example.fucknotes.document.ui.engine

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.fucknotes.document.Comment
import com.example.fucknotes.document.ImageWrap
import com.example.fucknotes.document.edit.PasteStyle
import com.example.fucknotes.document.edit.align
import com.example.fucknotes.document.ui.DocumentCommand
import com.example.fucknotes.document.ui.PageRequest
import com.example.fucknotes.document.ui.TableEdit
import kotlin.math.roundToInt

/** What floats over the page: the bar a finger works with, the menu of the right button, the paste chip. */
@Composable
internal fun BoxScope.FloatingTools(editing: Editing, pointer: PointerWork) {
    if (pointer.bar) TouchBar(editing, pointer)
    CodeTools(editing, pointer)
    editing.offer?.let { PasteChip(editing, it) }
    ContextMenu(editing, pointer)
}

private class Tool(val label: String, val enabled: Boolean = true, /** Starts a new group in a menu. */ val group: Boolean = false, val run: () -> Unit)

/** Bounds of the selection on the screen, for things that keep out of its way. */
private fun selectionBounds(editing: Editing): Rect? {
    val shown = editing.geometry ?: return null
    editing.pictureFrame()?.let { f -> return Rect(f.center, maxOf(f.width, f.height) / 2) }
    val (parts, cells) = editing.covered
    val rects = if (parts.isEmpty() && cells == null) listOfNotNull(shown.caret(editing.state.caret, editing.marginPage)?.let { editing.view.toScreen(it.page, it.rect) })
        else editing.view.visible.flatMap { page -> shown.selectionOn(page, parts, cells, editing.marginPage).map { editing.view.toScreen(page, it) } }
    if (rects.isEmpty()) return null
    return Rect(rects.minOf { it.left }, rects.minOf { it.top }, rects.maxOf { it.right }, rects.maxOf { it.bottom })
}

/** Places its content by the selection, above it if there is room, always inside the window. */
private fun Modifier.besideSelection(editing: Editing, above: Boolean) = layout { measurable, constraints ->
    val placed = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
    layout(constraints.maxWidth, constraints.maxHeight) {
        val room = 12.dp.toPx()
        val bounds = selectionBounds(editing) ?: Rect(0f, 0f, 0f, 0f)
        val x = if (above) bounds.center.x - placed.width / 2 else bounds.right + 4.dp.toPx()
        val over = bounds.top - placed.height - room
        val under = bounds.bottom + if (above) 34.dp.toPx() else 6.dp.toPx()
        val y = if (above && over >= room) over else under
        placed.place(x.coerceIn(room, maxOf(room, constraints.maxWidth - placed.width - room)).roundToInt(), y.coerceIn(room, maxOf(room, constraints.maxHeight - placed.height - room)).roundToInt())
    }
}

@Composable
private fun TouchBar(editing: Editing, pointer: PointerWork) {
    val nothing = editing.state.selection.collapsed
    val link = editing.selection.char.link
    val tools = buildList {
        if (link != null) add(Tool("Open link") { editing.follow(link) })
        if (!nothing) {
            if (!editing.readOnly) add(Tool("Cut") { editing.perform(DocumentCommand.Cut) })
            add(Tool("Copy") { editing.perform(DocumentCommand.Copy) })
        }
        if (!editing.readOnly) add(Tool("Paste") { editing.perform(DocumentCommand.Paste()) })
        if (nothing) add(Tool("Select all") { editing.perform(DocumentCommand.SelectAll) })
        if (editing.selectedImage != null && !editing.readOnly) add(Tool("Delete") { editing.perform(DocumentCommand.Delete) })
    }
    Surface(Modifier.besideSelection(editing, above = true).testTag("document-bar"), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 6.dp) {
        Row(Modifier.padding(horizontal = 4.dp)) {
            for (tool in tools) Box(Modifier.clickable { val stays = tool.label == "Select all"; tool.run(); if (!stays) pointer.bar = false }.heightIn(min = 48.dp).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                Text(tool.label, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** After a paste: how it should look, as Word's little clipboard asks. */
@Composable
private fun PasteChip(editing: Editing, offer: PasteOffer) {
    var open by remember(offer.before) { mutableStateOf(false) }
    Box(Modifier.besideSelection(editing, above = false)) {
        Surface(Modifier.testTag("paste-options"), shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 3.dp) {
            Text("Paste options", Modifier.clickable { open = true }.padding(horizontal = 10.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium)
        }
        DropdownMenu(open, { open = false; editing.focusPage() }) {
            for ((style, label) in listOf(PasteStyle.SOURCE to "Keep source formatting", PasteStyle.MERGE to "Merge formatting", PasteStyle.TEXT to "Keep text only")) {
                DropdownMenuItem({ Text(label, color = if (style == offer.style) MaterialTheme.colorScheme.primary else Color.Unspecified) }, { open = false; editing.pasteInstead(style); editing.focusPage() })
            }
        }
    }
}

@Composable
private fun ContextMenu(editing: Editing, pointer: PointerWork) {
    val at = pointer.menu
    val density = LocalDensity.current
    // An anchor of no size where the button was pressed; the menu keeps itself in the window.
    Box(Modifier.offset { (at ?: Offset.Zero).let { IntOffset(it.x.roundToInt(), it.y.roundToInt()) } }.size(with(density) { 1f.toDp() })) {
        DropdownMenu(at != null, { pointer.menu = null; editing.focusPage() }) {
            if (at != null) for (tool in contextTools(editing)) {
                if (tool.group) HorizontalDivider(Modifier.padding(vertical = 4.dp))
                // Rows as high as a mouse needs, which is less than the finger's that the library's own have.
                Box(Modifier.fillMaxWidth().clickable(tool.enabled) { pointer.menu = null; tool.run(); editing.focusPage() }.heightIn(min = 30.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                    Text(tool.label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (tool.enabled) 1f else 0.38f))
                }
            }
        }
    }
}

private fun contextTools(editing: Editing): List<Tool> = buildList {
    val selection = editing.selection
    val some = !selection.collapsed
    val writes = !editing.readOnly
    fun command(label: String, command: DocumentCommand, enabled: Boolean = true, group: Boolean = false) = add(Tool(label, enabled, group) { editing.perform(command) })
    if (writes) command("Cut", DocumentCommand.Cut, some)
    command("Copy", DocumentCommand.Copy, some)
    if (writes) {
        command("Paste", DocumentCommand.Paste())
        command("Paste as text", DocumentCommand.Paste(plain = true))
    }
    command("Select all", DocumentCommand.SelectAll)
    selection.char.link?.let { link ->
        add(Tool("Open link", group = true) { editing.follow(link) })
        if (writes) { add(Tool("Edit link") { editing.askForLink() }); command("Remove link", DocumentCommand.SetLink(null)) }
    }
    if (!writes) return@buildList
    val image = selection.image
    if (image != null) {
        command("In line with text", DocumentCommand.UpdateImage(image.copy(wrap = ImageWrap.BLOCK)), image.wrap != ImageWrap.BLOCK, group = true)
        command("Text beside, picture left", DocumentCommand.UpdateImage(image.copy(wrap = ImageWrap.SQUARE_START)), image.wrap != ImageWrap.SQUARE_START)
        command("Text beside, picture right", DocumentCommand.UpdateImage(image.copy(wrap = ImageWrap.SQUARE_END)), image.wrap != ImageWrap.SQUARE_END)
        if (image.rotation != 0f) command("Turn upright", DocumentCommand.UpdateImage(image.copy(rotation = 0f)))
        command("Delete picture", DocumentCommand.Delete)
        return@buildList
    }
    if (selection.char.link == null) add(Tool("Link", group = true) { editing.askForLink() })
    add(Tool("Comment", enabled = some) { editing.ask(PageRequest.Comment) })
    command(if (editing.inCode) "Code to text" else "Code block", DocumentCommand.ToggleCode)
    if (selection.table != null) {
        command("Insert row above", DocumentCommand.EditTable(TableEdit.ROW_ABOVE), group = true)
        command("Insert row below", DocumentCommand.EditTable(TableEdit.ROW_BELOW))
        command("Insert column left", DocumentCommand.EditTable(TableEdit.COLUMN_BEFORE))
        command("Insert column right", DocumentCommand.EditTable(TableEdit.COLUMN_AFTER))
        command("Delete row", DocumentCommand.EditTable(TableEdit.DELETE_ROW), group = true)
        command("Delete column", DocumentCommand.EditTable(TableEdit.DELETE_COLUMN))
        command("Delete table", DocumentCommand.EditTable(TableEdit.DELETE_TABLE))
        if (editing.covered.second != null) command("Merge cells", DocumentCommand.EditTable(TableEdit.MERGE_CELLS)) else command("Split cell", DocumentCommand.EditTable(TableEdit.SPLIT_CELL))
    }
}

/** Thin bars that show where in the document the window is; the mouse can take hold of them. */
@Composable
internal fun BoxScope.Scrollbars(view: Viewport, night: Boolean) {
    val color = (if (night) Color.White else Color.Black).copy(alpha = 0.28f)
    if (view.maxScrollY > 0f) Box(Modifier.align(Alignment.TopEnd).fillMaxHeight().width(14.dp).pointerHoverIcon(PointerIcon.Default).pointerInput(view) {
        detectDragGestures { change, drag ->
            change.consume()
            val travel = size.height - thumb(view.height.toFloat(), view.contentHeight, 32.dp.toPx())
            view.scrollToFraction(view.scrollY / view.maxScrollY + drag.y / travel.coerceAtLeast(1f))
        }
    }.drawBehind {
        val length = thumb(size.height, view.contentHeight, 32.dp.toPx())
        val top = (size.height - length) * (view.scrollY / view.maxScrollY.coerceAtLeast(1f))
        drawRoundRect(color, Offset(size.width - 9.dp.toPx(), top + 2.dp.toPx()), Size(6.dp.toPx(), length - 4.dp.toPx()), CornerRadius(3.dp.toPx()))
    })
    if (view.maxScrollX > 1f) Spacer(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(9.dp).drawBehind {
        val length = thumb(size.width, size.width + view.maxScrollX, 32.dp.toPx())
        drawRoundRect(color, Offset((size.width - length) * (view.scrollX / view.maxScrollX) + 2.dp.toPx(), 1.dp.toPx()), Size(length - 4.dp.toPx(), 5.dp.toPx()), CornerRadius(3.dp.toPx()))
    })
}

private fun thumb(window: Float, content: Float, least: Float) = (window * window / content.coerceAtLeast(1f)).coerceIn(minOf(least, window), window)
