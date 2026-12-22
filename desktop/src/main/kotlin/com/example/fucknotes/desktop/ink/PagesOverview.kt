package com.example.fucknotes.desktop.ink

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.fucknotes.desktop.LocalColors
import com.example.fucknotes.sync.MediaRef
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Surface
import kotlin.math.roundToInt

private val Painting = InkWorkers.asCoroutineDispatcher()
/** Wide enough to stay sharp on a dense screen. */
private const val THUMB = 360

/** Every page at a glance: go to one, or add, double, remove and rearrange them. */
@Composable
internal fun PagesOverview(desk: InkDesk, night: Boolean, modifier: Modifier = Modifier) {
    val ink = desk.ink
    val c = LocalColors.current
    val state = ink.state
    val current = remember { ink.camera.page }
    val grid = rememberLazyGridState((current - 3).coerceAtLeast(0))
    var dragged by remember { mutableStateOf<PageDrag?>(null) }
    val latest by rememberUpdatedState(state)
    Column(modifier.fillMaxSize().background(c.desk).pointerInput(Unit) {}) {
        Row(Modifier.fillMaxWidth().height(54.dp).background(c.chrome).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Pages", color = c.text, style = MaterialTheme.typography.titleMedium)
            Text("${state.pageCount}", Modifier.padding(start = 8.dp), color = c.muted, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.weight(1f))
            ToolButton(InkIcons.Undo, "Undo", shortcut("Z"), enabled = ink.keeper.undoSteps > 0) { ink.undo() }
            ToolButton(InkIcons.Redo, "Redo", shortcut("Z", shift = true), enabled = ink.keeper.redoSteps > 0) { ink.redo() }
            Spacer(Modifier.width(8.dp))
            WordButton("Add page", InkIcons.Plus, enabled = state.pageCount < MAX_PAGES) { ink.editPages(PageEdit.Insert(state.pageCount)) }
            Spacer(Modifier.width(8.dp))
            WordButton("Done", strong = true) { desk.close() }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
        Box(Modifier.weight(1f)) {
            LazyVerticalGrid(GridCells.Adaptive(156.dp), Modifier.fillMaxSize().pointerInput(ink) {
                detectDragGestures(
                    onDragStart = { at -> grid.pageAt(at)?.let { (index, corner) -> dragged = PageDrag(index, at - corner, at) } },
                    onDrag = { change, _ -> dragged?.let { dragged = it.copy(at = change.position) }; change.consume() },
                    onDragCancel = { dragged = null },
                    onDragEnd = {
                        val drag = dragged
                        dragged = null
                        val to = drag?.let { grid.slotAt(it.at, latest.pageCount) }?.let { landing(drag.from, it) }
                        if (to != null && to != drag.from) ink.editPages(PageEdit.Move(drag.from, to))
                    },
                )
            }, grid, PaddingValues(20.dp), horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                items(state.pageCount, key = { it }) { index ->
                    PageCell(desk, index, night, index == current, Modifier.alpha(if (dragged?.from == index) 0.35f else 1f))
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(grid), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(4.dp))
            dragged?.let { drag ->
                grid.markAt(drag.at, state.pageCount)?.let { mark ->
                    Canvas(Modifier.fillMaxSize()) {
                        drawLine(c.accent, mark.topCenter, mark.bottomCenter, 3 * density, androidx.compose.ui.graphics.StrokeCap.Round)
                    }
                }
                val size = grid.layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: IntSize(300, 420)
                val density = androidx.compose.ui.platform.LocalDensity.current
                Box(Modifier.offset { (drag.at - drag.hold).let { IntOffset(it.x.roundToInt(), it.y.roundToInt()) } }.width(with(density) { size.width.toDp() })) {
                    PageThumb(desk, drag.from, night, Modifier.shadow(16.dp, RoundedCornerShape(5.dp)).border(2.dp, c.accent, RoundedCornerShape(5.dp)))
                }
                // Holding a page at the edge brings up what is beyond it.
                LaunchedEffect(Unit) {
                    while (true) withFrameNanos {
                        val at = dragged?.at?.y ?: return@withFrameNanos
                        val high = grid.layoutInfo.viewportSize.height
                        val by = if (at < 60) at - 60 else if (at > high - 60) at - high + 60 else 0f
                        if (by != 0f) grid.dispatchRawDelta(by.coerceIn(-60f, 60f) / 4)
                    }
                }
            }
        }
    }
}

private data class PageDrag(val from: Int, val hold: Offset, val at: Offset)

/** Places in the grid are counted from inside its padding, which is the same on every side. */
private fun LazyGridState.boxes() = layoutInfo.visibleItemsInfo.map { it.index to Rect(Offset(it.offset.x.toFloat(), it.offset.y.toFloat()) + Offset(1f, 1f) * layoutInfo.beforeContentPadding.toFloat(),
    androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat())) }

private fun LazyGridState.pageAt(at: Offset): Pair<Int, Offset>? = boxes().firstOrNull { it.second.contains(at) }?.let { it.first to it.second.topLeft }

/** The gap between two pages nearest to [at], counted by the page after it. */
private fun LazyGridState.slotAt(at: Offset, count: Int): Int? {
    val boxes = boxes().ifEmpty { return null }
    val row = boxes.minBy { (_, box) -> if (at.y < box.top) box.top - at.y else if (at.y > box.bottom) at.y - box.bottom else 0f }.second
    val inRow = boxes.filter { it.second.top == row.top }
    return (inRow.firstOrNull { at.x < it.second.center.x }?.first ?: (inRow.last().first + 1)).coerceIn(0, count)
}

private fun LazyGridState.markAt(at: Offset, count: Int): Rect? {
    val slot = slotAt(at, count) ?: return null
    val boxes = boxes()
    val gap = layoutInfo.mainAxisItemSpacing.toFloat()
    val after = boxes.firstOrNull { it.first == slot }?.second
    val before = boxes.firstOrNull { it.first == slot - 1 }?.second
    // At the end of a row the mark stays in the row the pointer is in.
    val box = if (before != null && (after == null || after.top != before.top) && at.y <= before.bottom) before.translate(before.width + gap / 2, 0f) else after?.translate(-gap / 2, 0f)
    return box?.let { Rect(it.left - 1, it.top, it.left + 1, it.bottom) }
}

/** Where a page ends up when it is let go in front of the page now at [slot]. */
internal fun landing(from: Int, slot: Int): Int = if (slot > from) slot - 1 else slot

@Composable
private fun PageCell(desk: InkDesk, index: Int, night: Boolean, current: Boolean, modifier: Modifier) {
    val ink = desk.ink
    val c = LocalColors.current
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Column(modifier.hoverable(source), horizontalAlignment = Alignment.CenterHorizontally) {
        Box {
            PageThumb(desk, index, night, Modifier.shadow(if (hovered) 9.dp else 3.dp, RoundedCornerShape(5.dp))
                .border(if (current) 2.dp else 1.dp, if (current) c.accent else c.line, RoundedCornerShape(5.dp))
                .button("Go to page ${index + 1}", shape = RoundedCornerShape(5.dp)) { ink.camera.showPage(index); desk.close() })
            if (hovered) Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp).floating(CircleShape).padding(2.dp)) {
                ToolButton(InkIcons.AddPage, "Add a page after this", size = 32.dp) { ink.editPages(PageEdit.Insert(index + 1)) }
                ToolButton(InkIcons.Duplicate, "Duplicate page", size = 32.dp) { ink.doublePage(index) }
                ToolButton(InkIcons.Trash, "Delete page", size = 32.dp, enabled = ink.state.pageCount > 1) { ink.editPages(PageEdit.Delete(index)) }
            }
        }
        Text("${index + 1}", Modifier.padding(top = 6.dp), color = if (current) c.accent else c.muted, style = MaterialTheme.typography.bodySmall)
    }
}

/** What a page's picture is made of; the same parts in the same order make the same picture. */
private class PageContent(val strokes: List<InkStroke>) {
    override fun hashCode() = strokes.size
    override fun equals(other: Any?) = other is PageContent && strokes.size == other.strokes.size && strokes.indices.all { strokes[it] === other.strokes[it] }
}

@Composable
private fun PageThumb(desk: InkDesk, index: Int, night: Boolean, modifier: Modifier) {
    val state = desk.ink.state
    if (index >= state.pageCount) return
    val spec = state.spec
    val page = state.sheet.pageRect(index)!!
    val content = PageContent(desk.ink.blocks.inside(page))
    val drawing by produceState<ImageBitmap?>(null, content, spec, night, index) {
        value = withContext(Painting) {
            val scale = THUMB / spec.width
            Surface.makeRasterN32Premul(THUMB, (spec.height * scale).roundToInt().coerceAtLeast(1)).use { surface ->
                surface.canvas.scale(scale, scale)
                surface.canvas.translate(0f, -page.top)
                paintStrokes(surface.canvas, StrokeBlocks.Empty.with(content.strokes), page, night)
                surface.makeImageSnapshot().toComposeImageBitmap()
            }
        }
    }
    Canvas(modifier.fillMaxWidth().aspectRatio(spec.width / spec.height).background(state.paper.sheetColor(night), RoundedCornerShape(5.dp))) {
        val scale = size.width / spec.width
        clipRect {
            withTransform({ scale(scale, scale, Offset.Zero); translate(0f, -page.top) }) {
                paintPaper(state, page, scale, night)
                paintPictures(state, page, scale, night, { ref: MediaRef -> desk.bitmap(ref) }, desk.awaited)
            }
            drawing?.let { drawImage(it, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium) }
        }
    }
}
