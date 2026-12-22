package com.example.fucknotes.desktop.ink

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import com.example.fucknotes.desktop.LocalColors
import com.example.fucknotes.desktop.nightInk
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * The page, in two sheets: what is written lies on the lower one, and what is happening right now
 * on the upper one. While a stroke is written only the upper one is drawn again.
 */
@Composable
internal fun InkCanvas(desk: InkDesk, night: Boolean, modifier: Modifier = Modifier) {
    val ink = desk.ink
    val layer = remember(ink) { InkLayer() }
    val lifted = remember(ink) { InkLayer() }
    DisposableEffect(layer) { onDispose { layer.close(); lifted.close() } }
    // The scale last at rest: sharp ink is only made for a zoom that has settled.
    var settled by remember(ink) { mutableFloatStateOf(0f) }
    LaunchedEffect(ink) {
        snapshotFlow { ink.camera.scale }.collectLatest { scale ->
            if (settled != 0f) delay(120)
            settled = scale
        }
    }
    Box(modifier) {
        Canvas(Modifier.fillMaxSize().graphicsLayer {}) {
            if (size.minDimension < 1f) return@Canvas
            val state = ink.state
            val camera = ink.camera
            val scale = camera.scale
            val origin = camera.origin
            val view = Rect(origin, size / scale)
            clipRect {
                withTransform({ scale(scale, scale, Offset.Zero); translate(-origin.x, -origin.y) }) {
                    paintPaper(state, view, scale, night)
                    paintPictures(state, view, scale, night, desk::bitmap, desk.awaited, ink::shownRect)
                }
                val room = if (state.notebook) camera.toScreen(state.bounds) else Rect(Offset.Zero, size)
                clipRect(room.left, room.top, room.right, room.bottom) {
                    val canvas = drawContext.canvas.nativeCanvas
                    val resting = settled == 0f || scale == settled
                    layer.show(ink.resting, night)
                    layer.draw(canvas, origin, scale, size, resting)
                    val move = ink.gesture as? Gesture.Move
                    // Kept up to date while something is selected, so that a drag starts at once.
                    lifted.show(ink.selection?.strokes.orEmpty(), night)
                    if (move != null) lifted.draw(canvas, origin - move.by, scale, size, resting)
                }
            }
        }
        InkOverlay(ink, night)
    }
}

private val GlowRed = Color(0xffFF2D3D)
private val GlowCore = Color(0xffFFF3F1)

@Composable
private fun InkOverlay(ink: InkController, night: Boolean) {
    val accent = LocalColors.current.accent
    var now by remember { mutableLongStateOf(0L) }
    val fading = ink.trails.isNotEmpty() && ink.gesture !is Gesture.Glow
    LaunchedEffect(fading) {
        while (fading && ink.trails.isNotEmpty()) withFrameMillis {
            now = System.currentTimeMillis()
            ink.trails.removeAll { it.alphaAt(now) <= 0f }
        }
    }
    val dark by rememberUpdatedState(night)
    Canvas(Modifier.fillMaxSize().graphicsLayer {}) {
        clipRect {
            val camera = ink.camera
            val scale = camera.scale
            val origin = camera.origin
            fun screen(points: List<Offset>) = Path().apply {
                points.forEachIndexed { i, p -> ((p - origin) * scale).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }
                if (points.size == 1) ((points[0] - origin) * scale).let { lineTo(it.x + 0.01f, it.y) }
            }
            /** Bends through the middles between the points, so that a quick hand leaves no corners. */
            fun curve(points: List<Offset>) = if (points.size < 3) screen(points) else Path().apply {
                fun at(i: Int) = (points[i] - origin) * scale
                at(0).let { moveTo(it.x, it.y) }
                for (i in 1 until points.size - 1) {
                    val here = at(i)
                    val middle = if (i == points.size - 2) at(i + 1) else (here + at(i + 1)) / 2f
                    quadraticTo(here.x, here.y, middle.x, middle.y)
                }
            }
            fun glow(points: List<Offset>, alpha: Float) {
                // A lit tube: a soft glow, a red body and a near-white core, so it reads as light on the page.
                val path = curve(points)
                fun line(color: Color, width: Float) = drawPath(path, color, style = Stroke(width * scale, cap = StrokeCap.Round, join = StrokeJoin.Round))
                line(GlowRed.copy(alpha = 0.10f * alpha), 15f)
                line(GlowRed.copy(alpha = 0.20f * alpha), 9.5f)
                line(GlowRed.copy(alpha = 0.95f * alpha), 5.2f)
                line(GlowCore.copy(alpha = alpha), 2.2f)
            }
            for (trail in ink.trails) glow(trail.points, if (ink.gesture is Gesture.Glow) 1f else trail.alphaAt(maxOf(now, trail.finishedAt)))
            when (val gesture = ink.gesture) {
                is Gesture.Write -> {
                    ink.written
                    val state = ink.state
                    val canvas = drawContext.canvas.nativeCanvas
                    val room = if (state.notebook) camera.toScreen(state.bounds) else Rect(Offset.Zero, size)
                    clipRect(room.left, room.top, room.right, room.bottom) {
                        canvas.save()
                        canvas.scale(scale, scale)
                        canvas.translate(-origin.x, -origin.y)
                        gesture.stroke.draw(canvas, dark)
                        canvas.restore()
                    }
                }
                is Gesture.Draw -> if (gesture.points.isNotEmpty()) drawPath(screen(gesture.points),
                    Color(if (dark) nightInk(gesture.color, false) else gesture.color),
                    style = Stroke(gesture.size * scale, cap = StrokeCap.Round, join = StrokeJoin.Round))
                is Gesture.Glow -> glow(gesture.points, 1f)
                is Gesture.Loop -> if (gesture.points.size > 1) {
                    val path = screen(gesture.points)
                    drawPath(Path().apply { addPath(path); close() }, accent.copy(alpha = 0.10f))
                    drawPath(path, accent, style = Stroke(1.6f * density, cap = StrokeCap.Round, join = StrokeJoin.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6 * density, 5 * density))))
                }
                else -> Unit
            }
            selected(ink, accent)
            if (ink.choice.tool == InkTool.ERASER && !ink.spaceHeld) ink.hover?.let { at ->
                val radius = ink.choice.eraserRadius * scale
                drawCircle(Color.White.copy(alpha = 0.9f), radius, at, style = Stroke(2.6f * density))
                drawCircle(Color(0xff55516B), radius, at, style = Stroke(1.2f * density))
            }
        }
    }
}

/** The frame around what is selected, and the handles of a picture. */
private fun DrawScope.selected(ink: InkController, accent: Color) {
    val selection = ink.selection ?: return
    val crop = ink.crop
    val picture = selection.picture
    if (crop != null && picture != null) {
        val whole = ink.camera.toScreen(PictureGeometry.rectOf(picture, ink.state.sheet))
        val kept = ink.cropOnScreen(crop) ?: return
        val shade = Color.Black.copy(alpha = 0.5f)
        drawRect(shade, whole.topLeft, Size(whole.width, kept.top - whole.top))
        drawRect(shade, Offset(whole.left, kept.bottom), Size(whole.width, whole.bottom - kept.bottom))
        drawRect(shade, Offset(whole.left, kept.top), Size(kept.left - whole.left, kept.height))
        drawRect(shade, Offset(kept.right, kept.top), Size(whole.right - kept.right, kept.height))
        for (i in 1..2) {
            val x = kept.left + kept.width * i / 3
            val y = kept.top + kept.height * i / 3
            drawLine(Color.White.copy(alpha = 0.45f), Offset(x, kept.top), Offset(x, kept.bottom), density)
            drawLine(Color.White.copy(alpha = 0.45f), Offset(kept.left, y), Offset(kept.right, y), density)
        }
        frame(kept, accent)
        return
    }
    val moved = (ink.gesture as? Gesture.Move)?.by ?: Offset.Zero
    val box = if (picture != null) ink.camera.toScreen(ink.shownRect(picture)) else ink.camera.toScreen(selection.bounds.translate(moved))
    if (picture != null) frame(box, accent) else {
        val around = box.inflate(6 * density)
        drawRoundRect(accent.copy(alpha = 0.07f), around.topLeft, around.size, androidx.compose.ui.geometry.CornerRadius(5 * density))
        drawRoundRect(accent, around.topLeft, around.size, androidx.compose.ui.geometry.CornerRadius(5 * density),
            Stroke(1.4f * density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6 * density, 4 * density))))
    }
}

private fun DrawScope.frame(box: Rect, accent: Color) {
    drawRect(accent, box.topLeft, box.size, style = Stroke(1.6f * density))
    for (grip in PictureGeometry.grips(box, 60 * density)) {
        val at = grip.on(box)
        val long = 9 * density
        val thin = 3.5f * density
        val half = if (grip.corner) Offset(5 * density, 5 * density) else if (grip.x == 0) Offset(long, thin) else Offset(thin, long)
        val round = androidx.compose.ui.geometry.CornerRadius(minOf(half.x, half.y))
        drawRoundRect(accent, at - half, Size(half.x * 2, half.y * 2), round)
        val inner = half - Offset(1.6f, 1.6f) * density
        drawRoundRect(Color.White, at - inner, Size(inner.x * 2, inner.y * 2), round)
    }
}
