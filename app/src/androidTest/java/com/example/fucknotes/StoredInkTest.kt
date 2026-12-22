package com.example.fucknotes

import android.graphics.Bitmap
import android.util.Base64
import androidx.ink.brush.InputToolType
import androidx.ink.geometry.Box
import androidx.ink.storage.decode
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import androidx.ink.strokes.StrokeInputBatch
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.fucknotes.data.ink.InkCodec
import com.example.fucknotes.data.ink.InkShape
import com.example.fucknotes.data.ink.InkStroke
import com.example.fucknotes.data.ink.StoredInputsReader
import com.example.fucknotes.data.model.InkTool
import com.example.fucknotes.data.ink.PageSpec
import com.example.fucknotes.ui.editor.ink.rasterisePage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.abs
import kotlin.random.Random

/** Ink opened without its outlines is the ink that was stored: same path, same picture, same text. */
@RunWith(AndroidJUnit4::class)
class StoredInkTest {
    private val brushes = InkTool.entries.filter { it.isBrush }

    /** Writing with everything a pen can do: pressure, tilt, sharp turns, dots and fast strokes. */
    private fun ink(count: Int, random: Random = Random(7)) = List(count) { n ->
        val tool = brushes[n % brushes.size]
        val shape = if (tool == InkTool.MARKER && n % 3 == 0) InkShape.LINE else null
        val size = listOf(0.5f, 2f, 6f, 24f)[n / brushes.size % 4]
        val brush = if (shape != null) InkCodec.brushForShape(0xFF1B1B1F.toInt(), size, 2f)
            else InkCodec.brushFor(tool, 0xFF2F6FED.toInt(), size, 2f)
        var x = random.nextFloat() * 700f
        var y = random.nextFloat() * 1000f
        val reach = if (n % 5 == 0) 80f else 9f
        val batch = MutableStrokeInputBatch()
        val input = StrokeInput()
        repeat(if (n % 11 == 0) 1 else 3 + n % 60) { i ->
            input.update(
                x, y, i * 7L, InputToolType.STYLUS, pressure = random.nextFloat(),
                tiltRadians = random.nextFloat() * 1.5f, orientationRadians = random.nextFloat() * 6f,
            )
            batch.add(input)
            x += (random.nextFloat() - 0.45f) * reach
            y += (random.nextFloat() - 0.5f) * reach
        }
        InkStroke(Stroke(brush, batch), tool, shape)
    }

    private fun assertClose(message: String, expected: Box, actual: Box) {
        for ((a, b) in listOf(expected.xMin to actual.xMin, expected.yMin to actual.yMin, expected.xMax to actual.xMax, expected.yMax to actual.yMax)) {
            assertTrue("$message: $expected and $actual", abs(a - b) <= 0.001f)
        }
    }

    @Test fun readsThePathsTheLibraryReads() {
        val ink = ink(400)
        InkCodec.parse(InkCodec.encode(ink)).forEachIndexed { i, dto ->
            val library = ByteArrayInputStream(Base64.decode(dto.inputs, Base64.NO_WRAP)).use { StrokeInputBatch.decode(it) }
            val read = checkNotNull(StoredInputsReader.read(dto.inputs)) { "stroke $i went to the slow reader" }
            assertEquals(library.size, read.batch.size)
            val a = StrokeInput()
            val b = StrokeInput()
            for (k in 0 until library.size) {
                library.populate(k, a)
                read.batch.populate(k, b)
                assertEquals("stroke $i point $k", a, b)
            }
            assertClose("extent of stroke $i", checkNotNull(StoredInputsReader.extentOf(library)), checkNotNull(read.box))
        }
    }

    @Test fun theBoxOfAnUnbuiltStrokeHoldsAllOfItsInk() {
        val opened = InkCodec.parse(InkCodec.encode(ink(1_200))).mapNotNull(InkCodec::open)
        assertEquals(1_200, opened.size)
        opened.forEachIndexed { i, ink ->
            assertFalse(ink.built)
            val box = checkNotNull(ink.bounds)
            val exact = checkNotNull(ink.stroke.shape.computeBoundingBox())
            assertTrue(ink.built)
            assertTrue(
                "stroke $i, ${ink.tool} ${ink.brush.size}: $exact outside $box",
                box.xMin <= exact.xMin && box.yMin <= exact.yMin && box.xMax >= exact.xMax && box.yMax >= exact.yMax,
            )
            assertEquals("bounds never change under the caches", box, ink.bounds)
        }
    }

    @Test fun opensToTheSameTextAndTheSamePicture() {
        val ink = ink(300)
        val json = InkCodec.encode(ink)
        val opened = InkCodec.parse(json).mapNotNull(InkCodec::open)
        assertEquals(json, InkCodec.encode(opened))
        assertTrue("saving builds no outline", opened.none { it.built })
        for (dark in listOf(false, true)) {
            val expected = picture(InkCodec.decode(json), dark)
            assertTrue(expected.sameAs(picture(InkCodec.parse(json).mapNotNull(InkCodec::open), dark)))
        }
        picture(opened, dark = false)
        assertTrue("a picture of a far page keeps no outline", opened.none { it.built })
    }

    private fun picture(ink: List<InkStroke>, dark: Boolean): Bitmap =
        checkNotNull(rasterisePage(ink, 0, PageSpec.Default, 1f, dark) { true })

    @Test fun anotherPackingOrADamagedPathIsLeftToTheLibrary() {
        val dto = InkCodec.parse(InkCodec.encode(ink(1))).single()
        val packed = Base64.decode(dto.inputs, Base64.NO_WRAP)
        // The same message in a gzip file that carries a name.
        val plain = GZIPInputStream(ByteArrayInputStream(packed)).readBytes()
        val body = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(plain) } }.toByteArray()
        val named = body.copyOf(10).also { it[3] = 8 } + "ink".toByteArray() + 0 + body.copyOfRange(10, body.size)
        val other = dto.copy(inputs = Base64.encodeToString(named, Base64.NO_WRAP))
        assertNull(StoredInputsReader.read(other.inputs))
        assertNotNull(InkCodec.open(other))
        val damaged = packed.copyOf().also { it[it.size - 6] = (it[it.size - 6] + 1).toByte() }
        assertNull(StoredInputsReader.read(Base64.encodeToString(damaged, Base64.NO_WRAP)))
        assertNull(StoredInputsReader.read("not ink!"))
        assertNull(StoredInputsReader.read(""))
    }
}
