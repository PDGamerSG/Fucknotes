package com.example.fucknotes.desktop.ink

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Color
import org.jetbrains.skia.Surface
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

class InkLayerTest {
    private companion object {
        /** Skia rounds the edge of a shape a little differently when only part of the shape is in reach. */
        const val EDGE = 16
        /** The seams of a long stroke's stretches differ in a few places; a whole word would change many hundreds. */
        const val FEW = 150
    }

    private val size = Size(900f, 700f)

    private fun pixels(draw: (Canvas) -> Unit): ByteArray = Surface.makeRasterN32Premul(size.width.toInt(), size.height.toInt()).use { surface ->
        surface.canvas.clear(Color.WHITE)
        draw(surface.canvas)
        Bitmap().use { it.allocN32Pixels(size.width.toInt(), size.height.toInt()); surface.readPixels(it, 0, 0); it.readPixels()!! }
    }

    private fun different(a: ByteArray, b: ByteArray) = a.indices.count { abs((a[it].toInt() and 255) - (b[it].toInt() and 255)) > EDGE }

    /** Whatever is done to the strokes, the squares show what drawing all of them afresh would. */
    @Test
    fun squaresShowWhatIsOnThePage() {
        val random = Random(9)
        val all = Samples.page(random, 0f, 22) + Samples.page(random, 842f, 22)
        // The work waits until it is asked for, so the frames before and after it are both seen.
        val work = ArrayDeque<Runnable>()
        val layer = InkLayer { work.add(it) }
        var strokes = all
        var scale = 1.5f
        var origin = Offset(0f, 100f)
        repeat(45) { round ->
            var zoomed = false
            when (random.nextInt(6)) {
                0 -> strokes = strokes + Samples.line(InkTool.HIGHLIGHTER, 0xFFFFDF43, 14f, random.nextInt(300).toFloat(), random.nextInt(900).toFloat(), 500f)
                1 -> strokes = strokes.filter { random.nextInt(20) != 0 }
                2 -> strokes = strokes.map { if (random.nextInt(30) == 0) it.moved(12f, 30f) else it }
                3 -> strokes = strokes.map { if (random.nextInt(30) == 0) it.recolored(0xFF299B62.toInt()) else it }
                4 -> origin = Offset(random.nextInt(200) / scale, random.nextInt(1200) / scale)
                5 -> { zoomed = true; scale = listOf(1f, 1.5f, 2f, 0.8f).random(random); origin = Offset((origin.x * scale).toInt() / scale, (origin.y * scale).toInt() / scale) }
            }
            val expected = pixels { canvas ->
                canvas.translate(-origin.x * scale, -origin.y * scale)
                canvas.scale(scale, scale)
                paintStrokes(canvas, StrokeBlocks.Empty.with(strokes), Rect(origin, size / scale), false)
            }
            layer.show(strokes, false)
            // A square that could not be made at once shows its strokes one by one, so even this first frame is right.
            // Only after a zoom it is the old squares, stretched.
            val first = pixels { layer.draw(it, origin, scale, size, true) }
            if (!zoomed) assertTrue("round $round, at once: ${different(expected, first)}", different(expected, first) <= FEW)
            repeat(4) { while (work.isNotEmpty()) work.removeFirst().run(); pixels { layer.draw(it, origin, scale, size, true) } }
            assertTrue(layer.complete)
            val last = pixels { layer.draw(it, origin, scale, size, true) }
            assertTrue("round $round, ready: ${different(expected, last)}", different(expected, last) <= FEW)
        }
        layer.close()
    }

    /** Nothing moves when the pen lifts, at whatever moment it does. */
    @Test
    fun theLiveStrokeLooksLikeTheFinishedOne() {
        for (tool in listOf(InkTool.PEN, InkTool.MARKER, InkTool.HIGHLIGHTER, InkTool.DASHED)) for (points in listOf(1, 2, 9, 130, 700)) {
            val live = LiveStroke(tool, 0xFF171B23.toInt(), if (tool == InkTool.HIGHLIGHTER) 14f else 3f, 0.05f, 0f)
            for (i in 0 until points) {
                live.add(40f + i * 1.1f, 200f + 60 * sin(i / 11f), i * 0.004f, 0.84f + 0.05f * sin(i / 40f))
                // Drawn all along, as it would be on screen: that is when stretches are put aside.
                if (i % 3 == 0) pixels { live.draw(it, false) }
            }
            val shown = pixels { live.draw(it, false) }
            val stroke = live.finish()
            val stored = pixels { paintStrokes(it, StrokeBlocks.Empty.with(listOf(stroke)), Rect(Offset.Zero, size), false) }
            assertTrue("$tool of $points: ${different(shown, stored)} values differ", different(shown, stored) <= FEW)
            live.close()
        }
    }
}
