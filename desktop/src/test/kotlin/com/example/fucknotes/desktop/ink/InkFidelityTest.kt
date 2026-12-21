package com.example.fucknotes.desktop.ink

import com.example.fucknotes.desktop.CodedInk
import com.example.fucknotes.desktop.InkBatch
import com.example.fucknotes.desktop.StoredStroke
import com.example.fucknotes.desktop.outline
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/** The desktop draws strokes itself. This holds what it draws against the library the tablet uses. */
class InkFidelityTest {
    @Test
    fun everyBrushCoversWhatTheTabletsLibraryCovers() {
        assumeTrue(TabletInk.available)
        val report = StringBuilder()
        val worst = samples().map { (name, stroke, limit) ->
            val off = edgeError(name, stroke)
            report.append("%-22s %.3f pt\n".format(name, off))
            off / limit
        }
        println(report)
        assertTrue("Average distance between the two edges:\n$report", worst.all { it <= 1f })
    }

    /** The area only one of the two covers, spread along the edge: how far apart the edges are on average. */
    private fun edgeError(name: String, stored: StoredStroke): Float {
        val ours = checkNotNull(stored.outline())
        val theirs = TabletInk.stroke(stored)
        val box = ours.bounds.inflate(6f)
        val scale = 8f
        val width = (box.width * scale).toInt()
        val height = (box.height * scale).toInt()
        fun draw(paint: Paint.() -> Unit, block: (Canvas, Paint) -> Unit, on: Canvas) {
            on.save()
            on.scale(scale, scale)
            on.translate(-box.left, -box.top)
            Paint().use { it.isAntiAlias = false; it.paint(); block(on, it) }
            on.restore()
        }
        fun bitmap(block: (Canvas, Paint) -> Unit) = Bitmap().apply {
            allocN32Pixels(width, height)
            erase(Color.TRANSPARENT)
            draw({ color = Color.BLACK }, block, Canvas(this))
        }
        val a = bitmap { canvas, paint -> canvas.drawPath(ours.path, paint) }
        val b = bitmap { canvas, paint -> TabletInk.paint(canvas, theirs, paint) }
        System.getProperty("ink.pictures")?.let { folder ->
            val both = Bitmap().apply { allocN32Pixels(width, height); erase(Color.WHITE) }
            val canvas = Canvas(both)
            draw({ color = Color.makeARGB(150, 230, 30, 30) }, { c, p -> TabletInk.paint(c, theirs, p) }, canvas)
            draw({ color = Color.makeARGB(150, 30, 90, 230) }, { c, p -> c.drawPath(ours.path, p) }, canvas)
            File(folder).mkdirs()
            File(folder, "$name.png").writeBytes(Image.makeFromBitmap(both).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
        val left = checkNotNull(a.readPixels())
        val right = checkNotNull(b.readPixels())
        var differs = 0
        var edge = 0
        for (row in 1 until height) for (col in 1 until width) {
            val at = (row * width + col) * 4 + 3
            if (left[at] != right[at]) differs++
            if (right[at] != right[at - 4] || right[at] != right[at - width * 4]) edge++
        }
        return differs / edge.coerceAtLeast(1).toFloat() / scale
    }

    private data class Sample(val name: String, val stroke: StoredStroke, val limit: Float)

    private fun samples(): List<Sample> {
        fun stroke(tool: String, size: Float, shape: String? = null, batch: InkBatch) =
            StoredStroke(CodedInk.encode(batch), tool, 0xff171B23.toInt(), size, 0.05f, shape)
        val writing = handwriting()
        val zigzag = path(24, 30L) { i -> (i * 6f) to if (i % 2 == 0) 0f else 34f }
        val square = InkBatch(floatArrayOf(0f, 90f, 90f, 0f, 0f), floatArrayOf(0f, 0f, 60f, 60f, 0f),
            FloatArray(5) { it * 0.016f })
        return listOf(
            Sample("pen-writing", stroke("PEN", 2.5f, batch = writing), 0.1f),
            Sample("pen-quick-loops", stroke("PEN", 4f, batch = writing.copy(unitCm = 0.03f)), 0.1f),
            Sample("pen-mouse", stroke("PEN", 4f, batch = writing.copy(tool = 1, pressure = null)), 0.1f),
            Sample("pen-wide", stroke("PEN", 9f, batch = writing), 0.25f),
            Sample("pen-zigzag", stroke("PEN", 2.5f, batch = zigzag), 0.1f),
            Sample("marker-writing", stroke("MARKER", 6f, batch = writing), 0.1f),
            Sample("marker-zigzag", stroke("MARKER", 6f, batch = zigzag), 0.1f),
            Sample("highlighter", stroke("HIGHLIGHTER", 18f, batch = writing), 0.25f),
            Sample("highlighter-line", stroke("HIGHLIGHTER", 18f, batch = path(60, 8L) { (it * 3f) to it * 0.1f }), 0.25f),
            Sample("dashed", stroke("DASHED", 3f, batch = path(120, 8L) { i -> (i * 2f) to 30 * sin(i / 20f) }), 0.35f),
            Sample("shape-box", stroke("MARKER", 2.5f, "RECTANGLE", square), 0.05f),
        )
    }

    private fun path(count: Int, stepMs: Long, at: (Int) -> Pair<Float, Float>): InkBatch {
        val points = List(count, at)
        return InkBatch(FloatArray(count) { points[it].first }, FloatArray(count) { points[it].second },
            FloatArray(count) { it * stepMs / 1000f }, FloatArray(count) { 0.5f })
    }

    companion object {
        /** Loops of about the size and speed of a hand, with a tremble and changing force. */
        internal fun handwriting(count: Int = 260, seed: Int = 7): InkBatch {
            val random = Random(seed)
            val x = FloatArray(count)
            val y = FloatArray(count)
            for (i in 0 until count) {
                val a = i / 26f * 2 * PI
                x[i] = 20f + i * 0.55f + 7f * sin(a).toFloat() + random.nextFloat() * 0.25f
                y[i] = 40f + (11f + 4f * sin(i / 40f)) * cos(a).toFloat() + random.nextFloat() * 0.25f
            }
            var travelled = 0f
            return InkBatch(x, y, FloatArray(count) { it * 0.008f }, FloatArray(count) { i ->
                if (i > 0) travelled += hypot(x[i] - x[i - 1], y[i] - y[i - 1])
                0.72f + 0.25f * sin(travelled / 30f)
            })
        }
    }
}
