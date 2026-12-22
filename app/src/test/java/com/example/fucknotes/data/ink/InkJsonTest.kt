package com.example.fucknotes.data.ink

import com.example.fucknotes.data.model.InkTool
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

/** The hand-written encoder must give what the serializer gave, so notes and sync see no change. */
class InkJsonTest {
    private val json = Json { encodeDefaults = false }

    @Test
    fun aStrokeIsWrittenExactlyAsTheSerializerWritesIt() {
        val sizes = listOf(0.5f, 1f, 2.5f, 18f, 0.036363635f, 1.0E-4f, 12345678f, 1f / 3f)
        for (tool in InkTool.entries) for (shape in InkShape.entries + null) for (size in sizes) {
            for (color in listOf(0, -1, 0xFF171B23.toInt(), 1090510659)) {
                val dto = InkCodec.StrokeDto("aGVsbG8+/w==", tool.name, color, size, size / 7, shape)
                val written = StringBuilder().also {
                    InkCodec.appendStroke(it, dto.inputs, tool, color, dto.size, dto.epsilon, shape)
                }.toString()
                assertEquals(json.encodeToString(dto), written)
            }
        }
    }

    private fun page(strokes: List<InkCodec.StrokeDto>) = "{\"strokes\":${json.encodeToString(strokes)}}"

    private fun strokes(count: Int): List<InkCodec.StrokeDto> {
        val random = Random(11)
        return List(count) {
            InkCodec.StrokeDto(
                inputs = String(CharArray(random.nextInt(0, 90)) { "ABCxyz019+/=".random(random) }),
                tool = InkTool.entries.random(random).name, colorArgb = random.nextInt(),
                size = random.nextFloat() * 30, epsilon = random.nextFloat() / 1000,
                shape = InkShape.entries.random(random).takeIf { random.nextInt(3) == 0 },
            )
        }
    }

    @Test
    fun aPageIsReadBackExactlyAsTheSerializerReadsIt() {
        for (count in listOf(1, 2, 3, 500)) {
            val strokes = strokes(count)
            assertEquals(strokes, InkCodec.parseOwn(page(strokes)))
            assertEquals(strokes, InkCodec.parse(page(strokes)).mapIndexed { i, it -> it.copy(colorArgb = strokes[i].colorArgb) })
        }
    }

    @Test
    fun anythingLaidOutDifferentlyIsLeftToTheSerializer() {
        val strokes = strokes(3).map { it.copy(colorArgb = 0xFF2386DC.toInt()) }
        val own = page(strokes)
        val spaced = own.replace(",\"tool\"", ", \"tool\"")
        val versioned = own.replaceFirst("{", "{\"version\":1,")
        val more = own.replaceFirst("\"tool\":", "\"later\":7,\"tool\":")
        for (raw in listOf(spaced, versioned, more, own.replace("/", "\\/"))) {
            if (raw != own) assertNull(InkCodec.parseOwn(raw))
            assertEquals(strokes, InkCodec.parse(raw))
        }
    }

    @Test
    fun aDamagedPageIsNeverHalfRead() {
        val own = page(strokes(4))
        assertNull(InkCodec.parseOwn("{\"strokes\":[]}"))
        for (cut in 1 until own.length) {
            assertNull(InkCodec.parseOwn(own.dropLast(cut)))
            assertNull(InkCodec.parseOwn(own.removeRange(own.length - cut, own.length - cut + 1))
                ?.takeIf { runCatching { json.decodeFromString<List<InkCodec.StrokeDto>>(
                    own.removeRange(own.length - cut, own.length - cut + 1).removePrefix("{\"strokes\":").dropLast(1)) }.isFailure })
        }
    }

    @Test
    fun addingToAPageEqualsWritingItWhole() {
        val strokes = strokes(9)
        // Without a device there is no ink to encode, so the added part is itself a stored page.
        assertEquals(page(strokes), InkCodec.join(page(strokes.take(5)), page(strokes.drop(5))))
        assertEquals(strokes, InkCodec.parseOwn(InkCodec.join(page(strokes.take(8)), page(strokes.drop(8)))!!))
        assertNull(InkCodec.join("{\"version\":1,\"strokes\":[]}", page(strokes)))
        assertNull(InkCodec.join("{\"strokes\":[]}", page(strokes)))
    }
}
