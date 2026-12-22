package com.example.fucknotes.desktop.ink

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.example.fucknotes.desktop.ReaderZoom
import com.example.fucknotes.sync.NoteDoc
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import kotlin.math.sin

/**
 * A page written with every tool of the desktop, for the Android test `DesktopInkTest` to open: that
 * one runs the ink library the tablet ships. Run with `FUCKNOTES_WRITE_FIXTURE=1` after a change to
 * what the desktop stores.
 */
class TabletFixtureTest {
    private val folder = File("../app/src/androidTest/assets")

    @Test
    fun theFixtureIsWhatTheDesktopStoresToday() {
        val drawing = written()
        val strokes = DrawingText.parse(drawing)!!.strokes.map(InkStroke::stored)
        val looks = buildJsonArray {
            for (stroke in strokes) addJsonObject {
                val text = StrokeText.parse(stroke.text)
                val batch = stroke.geometry!!.batch
                put("points", batch.x.size)
                put("tool", stroke.tool)
                put("shape", text.string("shape"))
                put("color", stroke.colorArgb)
                put("size", stroke.geometry.size)
                putJsonArray("path") { for (i in batch.x.indices) { add(batch.x[i]); add(batch.y[i]) } }
                putJsonArray("outline") { stroke.geometry.path.bounds.let { add(it.left); add(it.top); add(it.right); add(it.bottom) } }
            }
        }.let { Json { prettyPrint = false }.encodeToString(it) }
        if (System.getenv("FUCKNOTES_WRITE_FIXTURE") == "1") {
            folder.mkdirs()
            folder.resolve("desktop-ink.json").writeText(drawing)
            folder.resolve("desktop-ink-looks.json").writeText(looks)
        }
        // Compressed bytes may differ between Java versions; what they hold may not.
        assertEquals(looks, folder.resolve("desktop-ink-looks.json").readText())
        assertEquals(strokes.size, DrawingText.parse(folder.resolve("desktop-ink.json").readText())!!.strokes.size)
    }

    private fun written(): String {
        val session = MemorySession(NoteDoc("a", type = "NOTEBOOK", pageCount = 3))
        val ink = InkController(session, session.note.value, DrawingText.parse("")!!, ToolSettings(null), ReaderZoom(), { 5_000L })
            .apply { camera.resize(IntSize(1200, 900), 1f) }
        var millis = 0L
        fun drag(stops: List<Offset>) {
            fun pointer(at: Offset) = InkPointer(ink.camera.toScreen(at), millis.also { millis += 7 })
            ink.press(pointer(stops.first()), pan = false)
            for ((a, b) in stops.zipWithNext()) for (i in 1..3) ink.move(pointer(a + (b - a) * (i / 3f)))
            ink.release(pointer(stops.last()))
        }
        fun wave(y: Float) = List(40) { Offset(80f + it * 9f, y + 14f * sin(it / 2.5f)) }

        InkTool.entries.filter { it.isBrush }.forEachIndexed { i, tool ->
            ink.choose { it.withKind(tool) }
            drag(wave(90f + i * 70f))
        }
        InkShape.entries.forEachIndexed { i, shape ->
            for (clean in listOf(true, false)) {
                ink.choose { it.copy(tool = InkTool.SHAPE, shape = shape, cleanShapes = clean) }
                val x = if (clean) 80f else 320f
                drag(listOf(Offset(x, 400f + i * 100f), Offset(x + 170f, 460f + i * 100f)))
            }
        }
        // Moved ink is stored differently from ink just written, and lies further down the notebook.
        ink.choose { it.withKind(InkTool.PEN) }
        drag(wave(60f))
        val count = ink.state.strokes.size
        ink.use(InkTool.LASSO)
        drag(listOf(Offset(60f, 40f), Offset(560f, 40f), Offset(560f, 80f), Offset(60f, 80f), Offset(60f, 40f)))
        ink.nudge(Offset(20f, 1_700f))
        ink.duplicate()
        check(ink.state.strokes.size > count)
        ink.keeper.commit(ink.keeper.prepare(ink.state))
        return session.note.value.drawingJson
    }
}
