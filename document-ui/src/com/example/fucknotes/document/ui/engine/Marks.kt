package com.example.fucknotes.document.ui.engine

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import com.example.fucknotes.document.ui.SelectionInfo
import kotlinx.coroutines.delay

/** Selection, caret, handles and whatever is being dragged: drawn over the pages, so none of it draws them again. */
@Composable
internal fun Marks(editing: Editing, pointer: PointerWork, focused: Boolean, night: Boolean) {
    val accent = MaterialTheme.colorScheme.primary
    var lit by remember { mutableStateOf(true) }
    LaunchedEffect(editing.beat, focused) {
        lit = true
        // Half a second on, half a second off; after a minute of nothing it stays on and lets the device sleep.
        if (focused) repeat(60) { delay(530); lit = !lit }
        lit = true
    }
    Spacer(Modifier.fillMaxSize().drawBehind {
        val view = editing.view
        val shown = editing.geometry ?: return@drawBehind
        val ink = accent.copy(alpha = if (night) 0.38f else 0.26f)
        val (parts, cells) = editing.covered
        val picture = editing.pictureFrame()
        if (picture == null && (parts.isNotEmpty() || cells != null)) for (page in view.visible) {
            for (rect in shown.selectionOn(page, parts, cells, editing.marginPage)) {
                val r = view.toScreen(page, rect)
                drawRect(ink, r.topLeft, r.size)
            }
        }
        if (editing.state.selection.collapsed && focused && lit && !editing.readOnly) shown.caret(editing.state.caret, editing.marginPage)?.let { caret ->
            val top = view.toScreen(caret.page, caret.x, caret.top)
            val bottom = view.toScreen(caret.page, caret.x, caret.bottom)
            drawLine(if (pointer.touch) accent else Color(if (night) 0xFFE0E0E0 else 0xFF111111), top, bottom, strokeWidth = maxOf(1f, (if (pointer.touch) 2f else 1.4f) * density))
        }
        if (editing.area == SelectionInfo.Area.HEADER || editing.area == SelectionInfo.Area.FOOTER) marginLines(editing, shown, accent)
        if (focused) for ((handle, at) in pointer.handlePlaces()) drawHandle(handle, at, accent)
        when (val drag = pointer.dragging) {
            is Dragging.Reshape -> with(editing.painter) {
                val zoomed = drag.frame.width / drag.frame.block.width.coerceAtLeast(1f)
                val look = PageLook(night) { editing.pictures.get(it, view.scale) }
                withTransform({ translate(drag.frame.center.x, drag.frame.center.y); scale(zoomed, zoomed, Offset.Zero) }) { picture(drag.picture, 0f, 0f, drag.picture.width, drag.picture.height, look) }
                drawFrame(PictureFrame(drag.picture, drag.frame.page, drag.frame.center, drag.picture.width * zoomed, drag.picture.height * zoomed, density), accent, grips = false)
            }
            is Dragging.Move -> {
                drag.line?.let { val r = view.toScreen(drag.page, it); drawRect(accent, r.topLeft, Size(r.width, 2.5f * density)) }
                val zoomed = drag.frame.width / drag.picture.width.coerceAtLeast(1f)
                val by = drag.at - drag.frame.center
                with(editing.painter) {
                    drawIntoCanvas { it.saveLayer(Rect(Offset.Zero, size), Paint().apply { alpha = 0.6f }) }
                    withTransform({ translate(drag.frame.center.x + by.x, drag.frame.center.y + by.y); scale(zoomed * 0.6f, zoomed * 0.6f, Offset.Zero) }) {
                        picture(drag.picture, 0f, 0f, drag.picture.width, drag.picture.height, PageLook(night) { editing.pictures.get(it, view.scale) })
                    }
                    drawIntoCanvas { it.restore() }
                }
            }
            is Dragging.Column -> {
                val x = drag.from.x + drag.by * view.scale
                drawLine(accent, Offset(x, 0f), Offset(x, size.height), density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f * density, 3f * density)))
            }
            null -> if (picture != null) drawFrame(picture, accent, grips = !editing.readOnly)
        }
    })
}

private fun DrawScope.drawFrame(frame: PictureFrame, accent: Color, grips: Boolean) {
    val corners = listOf(Grip.TOP_LEFT, Grip.TOP_RIGHT, Grip.BOTTOM_RIGHT, Grip.BOTTOM_LEFT).map(frame::place)
    for (i in corners.indices) drawLine(accent, corners[i], corners[(i + 1) % 4], 1.5f * density)
    if (!grips) return
    drawLine(accent, frame.place(Grip.TOP), frame.place(Grip.ROTATE), density)
    for (grip in Grip.entries) {
        val at = frame.place(grip)
        drawCircle(Color.Black.copy(alpha = 0.18f), 6f * density, at + Offset(0f, density * 0.7f))
        drawCircle(Color.White, 5f * density, at)
        drawCircle(accent, 5f * density, at, style = Stroke(1.5f * density))
    }
}

/** The drop under an end of the selection: round, with its point at the text. */
private fun DrawScope.drawHandle(handle: PointerWork.Handle, at: Offset, accent: Color) {
    val r = 8f * density
    val center = at + Offset(0f, r * 1.35f)
    val path = Path().apply {
        moveTo(at.x, at.y)
        lineTo(center.x + r * 0.72f, center.y - r * 0.69f)
        lineTo(center.x - r * 0.72f, center.y - r * 0.69f)
        close()
    }
    drawPath(path, accent)
    drawCircle(accent, r, center)
    if (handle != PointerWork.Handle.CARET) drawLine(accent, at, at - Offset(0f, 2f * density), 2f * density)
}

/** Dashed edges with "Header" and "Footer" while either is written. */
private fun DrawScope.marginLines(editing: Editing, shown: Geometry, accent: Color) {
    val view = editing.view
    val dashes = PathEffect.dashPathEffect(floatArrayOf(5f * density, 4f * density))
    for (page in view.visible) for (y in listOf(shown.layout.bodyTop - 4f, shown.layout.bodyBottom + 4f)) {
        val from = view.toScreen(page, 0f, y)
        drawLine(accent.copy(alpha = 0.7f), from, Offset(from.x + view.pageWidth, from.y), density, pathEffect = dashes)
    }
}
