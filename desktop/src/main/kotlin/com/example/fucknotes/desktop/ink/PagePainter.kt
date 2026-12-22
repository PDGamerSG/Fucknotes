package com.example.fucknotes.desktop.ink

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.example.fucknotes.desktop.awaitedPicture
import com.example.fucknotes.desktop.nightImage
import com.example.fucknotes.desktop.rules
import com.example.fucknotes.sync.MediaRef
import kotlin.math.ceil
import kotlin.math.floor

private val NightRule = Color(0xff4A5566)
private val NightEdge = Color(0xff2C323D)
private val DayEdge = Color(0x22000000)

internal fun PaperSettings.sheetColor(night: Boolean) = if (night) Color.Black else Color(colorArgb.takeIf { it != 0 } ?: 0xffFFFFFF.toInt())
private fun PaperSettings.ruleColor(night: Boolean) = if (night) NightRule else Color(lineColorArgb.takeIf { it != 0 } ?: 0xffD5DBE4.toInt())

/** Paper, lines and page edges in [view], in page units; the caller has set the scale to [scale]. */
internal fun DrawScope.paintPaper(state: InkState, view: Rect, scale: Float, night: Boolean) {
    val paper = state.paper
    val sheet = paper.sheetColor(night)
    val rule = paper.ruleColor(night)
    if (!state.notebook) {
        drawRect(sheet, view.topLeft, view.size)
        rules(paper.paperStyle, paper.lineSpacingDp, view, Offset.Zero, 0f, scale, rule)
        return
    }
    val spec = state.spec
    val first = floor(view.top / spec.height).toInt().coerceAtLeast(0)
    val last = (ceil(view.bottom / spec.height).toInt() - 1).coerceAtMost(state.pageCount - 1)
    for (index in first..last) {
        val page = state.sheet.pageRect(index)!!
        drawRect(sheet, page.topLeft, page.size)
        val seen = page.intersect(view)
        if (seen.width > 0 && seen.height > 0) clipRect(seen.left, seen.top, seen.right, seen.bottom) {
            rules(paper.paperStyle, paper.lineSpacingDp, seen, page.topLeft, page.width, scale, rule)
        }
        if (index > 0) drawLine(if (night) NightEdge else DayEdge, page.topLeft, page.topRight, 1f / scale)
    }
    if (last >= first) {
        val all = state.bounds
        val top = maxOf(all.top, view.top - 2 / scale)
        val bottom = minOf(all.bottom, view.bottom + 2 / scale)
        drawRect(if (night) NightEdge else DayEdge, Offset(0f, top), androidx.compose.ui.geometry.Size(spec.width, bottom - top),
            style = androidx.compose.ui.graphics.drawscope.Stroke(1f / scale))
    }
}

/** The pictures in [view], each clipped to its page. One that is not here yet leaves a quiet frame. */
internal fun DrawScope.paintPictures(state: InkState, view: Rect, scale: Float, night: Boolean, bitmap: (MediaRef) -> ImageBitmap?,
                                     awaited: Set<String>,
                                     rectOf: (MediaRef) -> Rect = { PictureGeometry.rectOf(it, state.sheet) }) {
    for (ref in state.pictures) {
        val rect = rectOf(ref)
        val room = state.sheet.pageRect(state.sheet.pageAt(rect.center.y))?.intersect(view) ?: view
        if (!room.overlaps(rect)) continue
        clipRect(room.left, room.top, room.right, room.bottom) {
            val image = bitmap(ref)
            if (image == null) {
                if (ref.sha256 in awaited) awaitedPicture(rect, night) else drawRect(if (night) NightEdge else DayEdge, rect.topLeft, rect.size)
                return@clipRect
            }
            withTransform({
                translate(rect.left, rect.top)
                scale(rect.width / image.width, rect.height / image.height, Offset.Zero)
            }) {
                drawImage(image, IntOffset.Zero, IntSize(image.width, image.height), colorFilter = if (night) nightImage else null,
                    // Whole photos are shown far smaller than they are; without this they would glitter.
                    filterQuality = if (rect.width * scale < image.width) FilterQuality.Medium else FilterQuality.Low)
            }
        }
    }
}
