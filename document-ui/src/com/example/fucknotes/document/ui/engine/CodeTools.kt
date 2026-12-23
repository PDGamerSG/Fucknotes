package com.example.fucknotes.document.ui.engine

import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.fucknotes.document.code.CodeLanguages
import com.example.fucknotes.document.edit.CodeBlock
import com.example.fucknotes.document.edit.codeBlock
import com.example.fucknotes.document.ui.DocumentCommand
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** On the top edge of the block of code under the mouse, or of the one being written: its language, and Copy. */
@Composable
internal fun CodeTools(editing: Editing, pointer: PointerWork) {
    val mouse = remember { MutableInteractionSource() }
    val held by mouse.collectIsHoveredAsState()
    var open by remember { mutableStateOf(false) }
    val last = remember(editing) { arrayOfNulls<String>(1) }
    val under = (pointer.hover as? Target.Text)?.position?.block
    val document = editing.document
    // Going to the chip takes the mouse off the page, and the chip must not vanish for that.
    val block = (if (held || open) last[0]?.let(document::codeBlock) else null)
        ?: under?.let(document::codeBlock) ?: editing.state.caret.block.takeIf { !editing.readOnly || editing.touch }?.let(document::codeBlock)
    SideEffect { last[0] = block?.lines?.first()?.id }
    if (block == null || block.lines.all { it.text.isEmpty() } && editing.readOnly) return

    val line = block.lines.first().id
    var copied by remember(line) { mutableStateOf(false) }
    if (copied) LaunchedEffect(line) { delay(1500); copied = false }
    val found = editing.layout?.numbering?.code?.get(line)?.language
    val name = block.language?.let(CodeLanguages::title) ?: found?.name ?: "Code"
    val colors = MaterialTheme.colorScheme
    Box(Modifier.onCode(editing, block)) {
        Surface(Modifier.hoverable(mouse).pointerHoverIcon(PointerIcon.Default).testTag("code-tools"), shape = RoundedCornerShape(6.dp), color = colors.surfaceContainerHigh, contentColor = colors.onSurfaceVariant) {
            val room = Modifier.heightIn(min = if (editing.touch) 32.dp else 22.dp).padding(horizontal = if (editing.touch) 12.dp else 8.dp)
            Row {
                Box((if (editing.readOnly) Modifier else Modifier.clickable(onClickLabel = "Change language") { open = true }).then(room), contentAlignment = Alignment.Center) {
                    Text(if (editing.readOnly) name else "$name  \u25BE", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
                Box(Modifier.clickable { editing.perform(DocumentCommand.CopyCode(line)); copied = true; if (!editing.touch) editing.focusPage() }.then(room), contentAlignment = Alignment.Center) {
                    Text(if (copied) "Copied" else "Copy", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
        }
        DropdownMenu(open, { open = false; editing.focusPage() }, Modifier.heightIn(max = 360.dp)) {
            fun choose(id: String?) { open = false; editing.perform(DocumentCommand.SetCodeLanguage(id, line)); editing.focusPage() }
            Choice(if (block.language == null && found != null) "Auto-detect (${found.name})" else "Auto-detect", block.language == null, editing.touch) { choose(null) }
            Choice(CodeLanguages.plain.name, block.language == CodeLanguages.plain.id, editing.touch) { choose(CodeLanguages.plain.id) }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            for (language in CodeLanguages.all) Choice(language.name, block.language == language.id, editing.touch) { choose(language.id) }
        }
    }
}

@Composable
private fun Choice(label: String, chosen: Boolean, touch: Boolean, choose: () -> Unit) {
    Box(Modifier.fillMaxWidth().clickable(onClick = choose).heightIn(min = if (touch) 44.dp else 28.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
    }
}

/** The box around a block on the screen, from its first page to its last; null while it is not laid out. */
internal fun codeBounds(editing: Editing, block: CodeBlock): Rect? {
    val shown = editing.geometry ?: return null
    fun edge(id: String, last: Boolean): Rect? {
        val pieces = shown.pieces(id, editing.marginPage)
        val (page, placed) = (if (last) pieces.lastOrNull() else pieces.firstOrNull()) ?: return null
        val box = placed.code?.let { PagePainter.codeBox(placed, it) } ?: shown.box(placed)
        return editing.view.toScreen(page, box)
    }
    val first = edge(block.lines.first().id, last = false) ?: return null
    val end = edge(block.lines.last().id, last = true) ?: first
    return Rect(first.left, first.top, first.right, maxOf(first.bottom, end.bottom))
}

/** At the right end of the box's top edge, clear of its first line; it stays in sight while the block is. */
private fun Modifier.onCode(editing: Editing, block: CodeBlock) = layout { measurable, constraints ->
    val placed = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
    layout(constraints.maxWidth, constraints.maxHeight) {
        val box = codeBounds(editing, block) ?: return@layout
        val edge = 4.dp.toPx()
        val free = CodeEdges.ABOVE * editing.view.scale
        val y = box.top + minOf((free - placed.height) / 2, free - placed.height)
        val stays = y.coerceAtLeast(edge).coerceAtMost(maxOf(y, box.bottom - placed.height - edge))
        if (box.bottom < placed.height || box.top > constraints.maxHeight) return@layout
        val x = (box.right - placed.width - edge).coerceAtMost(constraints.maxWidth - placed.width - edge).coerceAtLeast(edge)
        placed.place(x.roundToInt(), stays.roundToInt())
    }
}
