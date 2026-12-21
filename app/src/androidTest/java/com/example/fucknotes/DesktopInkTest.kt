package com.example.fucknotes

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fucknotes.data.ink.InkCodec
import com.example.fucknotes.data.ink.InkStroke
import com.example.fucknotes.data.model.InkTool
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Ink written on the desktop, opened with the ink library this app ships. The files come from the
 * desktop's `TabletFixtureTest`, which writes with every tool and notes how each stroke looks there.
 */
@RunWith(AndroidJUnit4::class)
class DesktopInkTest {
    private val assets = InstrumentationRegistry.getInstrumentation().context.assets
    private val drawing = read("desktop-ink.json")
    private val looks = Json.parseToJsonElement(read("desktop-ink-looks.json")).jsonArray.map { it.jsonObject }

    @Test fun everyStrokeOpensAsItWasWritten() {
        val strokes = InkCodec.decode(drawing)
        assertEquals(looks.size, strokes.size)
        assertEquals(InkTool.entries.filter { it.isBrush }.toSet(), strokes.map { it.tool }.toSet())
        compare(strokes)
    }

    @Test fun savingItAgainChangesNothing() {
        val strokes = InkCodec.decode(drawing)
        // As an autosave does, with the bytes it was read from still at hand.
        compare(InkCodec.decode(InkCodec.encode(strokes)))
        // And with every stroke written out by this device's own library. It keeps a coarser grid
        // than the desktop, so points move a little the first time, and must not creep after that.
        fun rewritten(from: List<InkStroke>) = InkCodec.decode(InkCodec.encode(from.map { InkCodec.recolor(it, it.stroke.brush.colorIntArgb) }))
        val once = rewritten(strokes)
        compare(once, rounding = 0.1f)
        compare(rewritten(rewritten(rewritten(once))), rounding = 0.1f)
        assertEquals(strokes.size + 1, InkCodec.decode(InkCodec.append(drawing, strokes.take(1))).size)
    }

    @Test fun everyStrokeCanBeDrawn() {
        val renderer = CanvasStrokeRenderer.create()
        InkCodec.decode(drawing).forEachIndexed { i, ink ->
            val box = checkNotNull(ink.bounds)
            val bitmap = Bitmap.createBitmap(box.width.toInt() + 4, box.height.toInt() + 4, Bitmap.Config.ARGB_8888)
            val place = Matrix().apply { setTranslate(2 - box.xMin, 2 - box.yMin) }
            renderer.draw(Canvas(bitmap).apply { concat(place) }, ink.stroke, place)
            val pixels = IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) }
            assertTrue("$i ${ink.tool}", pixels.count { it ushr 24 > 30 } > 100)
        }
    }

    private fun compare(strokes: List<InkStroke>, rounding: Float = 0.001f) = strokes.zip(looks).forEachIndexed { i, (ink, look) ->
        val name = "$i ${ink.tool} ${ink.shape}"
        val brush = ink.stroke.brush
        assertEquals(name, look.text("tool"), ink.tool.name)
        assertEquals(name, look.text("shape"), ink.shape?.name)
        assertEquals(name, look.getValue("color").jsonPrimitive.int, brush.colorIntArgb)
        assertEquals(name, look.getValue("size").jsonPrimitive.float, brush.size, 0f)
        assertEquals(name, look.getValue("points").jsonPrimitive.int, ink.stroke.inputs.size)
        val path = look.numbers("path")
        for (p in 0 until ink.stroke.inputs.size) {
            val input = ink.stroke.inputs.get(p)
            assertEquals("$name point $p", path[2 * p], input.x, rounding)
            assertEquals("$name point $p", path[2 * p + 1], input.y, rounding)
        }
        // The two apps work the outline out on their own; a reader should not see a difference.
        val box = checkNotNull(ink.bounds) { name }
        val (left, top, right, bottom) = look.numbers("outline")
        assertEquals("$name left", left, box.xMin, 1f)
        assertEquals("$name top", top, box.yMin, 1f)
        assertEquals("$name right", right, box.xMax, 1f)
        assertEquals("$name bottom", bottom, box.yMax, 1f)
    }

    private fun JsonObject.text(name: String) = get(name)?.jsonPrimitive?.contentOrNull
    private fun JsonObject.numbers(name: String) = getValue(name).jsonArray.map { it.jsonPrimitive.float }
    private fun read(name: String) = assets.open(name).use { it.readBytes().decodeToString() }
}
