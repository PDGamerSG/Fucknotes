package com.example.fucknotes.desktop.ink

import com.example.fucknotes.desktop.CodedInk
import com.example.fucknotes.desktop.InkBatch
import com.example.fucknotes.sync.MediaRef
import com.example.fucknotes.sync.NoteDoc
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import java.security.MessageDigest
import java.util.HexFormat
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** A note that lives as long as the test does. */
internal class MemorySession(doc: NoteDoc) : InkSession {
    private val content = MutableStateFlow(doc)
    override val note: StateFlow<NoteDoc> = content
    val pictures = HashMap<String, ByteArray>()
    var edits = 0
        private set

    override fun edit(change: (NoteDoc) -> NoteDoc) {
        edits++
        content.value = change(content.value)
    }

    override suspend fun addPicture(bytes: ByteArray, extension: String): MediaRef {
        val sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
        pictures[sha] = bytes
        return MediaRef(sha, extension, "IMAGE", createdAt = System.currentTimeMillis())
    }
}

/** Notes with something on them, the same on every run. */
internal object Samples {
    private val inks = listOf(0xFF171B23, 0xFF2386DC, 0xFFE84158, 0xFF299B62).map { it.toInt() }

    /** A line of joined-up letters from [x] to [right] along [y]. */
    fun words(random: Random, x: Float, right: Float, y: Float, argb: Int = inks[0], size: Float = 2.5f): List<InkStroke> = buildList {
        var at = x
        while (at < right - 20) {
            val letters = 2 + random.nextInt(5)
            val points = letters * 14
            val xs = FloatArray(points); val ys = FloatArray(points)
            val tall = random.nextFloat() * 2 * PI
            for (i in 0 until points) {
                val turn = i / 14f * 2 * PI
                xs[i] = at + i * 0.62f + 2.6f * sin(turn).toFloat()
                ys[i] = y - 4f + (4.2f + 2.6f * sin(turn / 2.7 + tall).toFloat()) * cos(turn).toFloat()
            }
            add(InkStroke.written(InkTool.PEN, argb, size, 0.05f, InkBatch(xs, ys, FloatArray(points) { it * 0.008f },
                FloatArray(points) { 0.82f + 0.08f * sin(it / 5f) }, tool = InkBatch.STYLUS)))
            at += points * 0.62f + 11
        }
    }

    fun line(tool: InkTool, argb: Long, size: Float, x: Float, y: Float, right: Float, shape: InkShape? = null): InkStroke {
        val n = 60
        return InkStroke.written(tool, argb.toInt(), size, 0.05f, InkBatch(FloatArray(n) { x + (right - x) * it / (n - 1) },
            FloatArray(n) { y + sin(it / 9f) }, FloatArray(n) { it * 0.01f }, FloatArray(n) { 0.84f }, tool = InkBatch.STYLUS), shape)
    }

    fun shape(shape: InkShape, argb: Long, from: Pair<Float, Float>, to: Pair<Float, Float>, sketchy: Boolean = true): InkStroke {
        val points = dragPoints(shape, androidx.compose.ui.geometry.Offset(from.first, from.second), androidx.compose.ui.geometry.Offset(to.first, to.second), sketchy)
        return InkStroke.written(InkTool.MARKER, argb.toInt(), 2.5f, 0.05f, InkBatch(FloatArray(points.size) { points[it].x },
            FloatArray(points.size) { points[it].y }, FloatArray(points.size) { it * 0.016f }), shape)
    }

    fun page(random: Random, top: Float, lines: Int = 22): List<InkStroke> = buildList {
        add(line(InkTool.HIGHLIGHTER, 0xFFFFDF43, 18f, 56f, top + 90, 300f))
        addAll(words(random, 56f, 330f, top + 96, inks[1], 3.4f))
        for (i in 1 until lines) addAll(words(random, 56f, 380f + random.nextInt(160), top + 96 + i * 30f, inks[if (i % 7 == 0) 2 else 0]))
    }

    fun notebook(pages: Int, lines: Int = 22, uid: String = "notebook", style: String = "LINED"): NoteDoc {
        val random = Random(5)
        val strokes = (0 until pages).flatMap { page(random, it * 842f, lines) }
        return NoteDoc(uid, "Notebook", "NOTEBOOK", drawingJson = DrawingText.Empty.with(strokes.map { it.text }), paperStyle = style,
            colorArgb = 0xFFF1F5FA.toInt(), lineColorArgb = 0xFFA9C8F0.toInt(), pageCount = pages, pagesExplicitlyCreated = true)
    }

    fun picture(width: Int = 900, height: Int = 600, seed: Int = 1): ByteArray = Surface.makeRasterN32Premul(width, height).use { surface ->
        val random = Random(seed)
        surface.canvas.clear(Color.makeRGB(150, 190, 215))
        Paint().use { paint ->
            paint.color = Color.makeRGB(248, 226, 150)
            surface.canvas.drawCircle(width * 0.74f, height * 0.3f, height * 0.12f, paint)
            for (layer in 0..3) {
                paint.color = Color.makeRGB(70 - layer * 14, 120 - layer * 20, 110 - layer * 18)
                for (i in 0..width step 6) {
                    val y = height * (0.5f + layer * 0.12f) + sin(i / (40f + 30 * layer) + seed) * height * 0.06f + random.nextInt(3)
                    surface.canvas.drawRect(org.jetbrains.skia.Rect.makeLTRB(i.toFloat(), y, i + 6f, height.toFloat()), paint)
                }
            }
        }
        surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.use { it.bytes }
    }
}
