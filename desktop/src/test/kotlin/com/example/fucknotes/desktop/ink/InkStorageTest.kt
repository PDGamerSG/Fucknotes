package com.example.fucknotes.desktop.ink

import androidx.ink.brush.ExperimentalInkBarrelTwistApi
import androidx.ink.brush.InputToolType
import androidx.ink.storage.encode
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.StrokeInput
import com.example.fucknotes.desktop.CodedInk
import com.example.fucknotes.desktop.InkBatch
import com.example.fucknotes.desktop.StoredInk
import com.example.fucknotes.desktop.desktopJson
import com.example.fucknotes.desktop.nibOutline
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.Base64
import kotlin.random.Random

/** What the desktop writes is what the tablet reads, and what it does not touch stays as it was. */
class InkStorageTest {
    private val random = Random(41)

    private fun batch(points: Int, extras: Boolean, spread: Float = 700f, at: Float = 0f): InkBatch {
        var x = at + random.nextFloat() * 595
        var y = at + random.nextFloat() * 842
        var time = 0f
        val xs = FloatArray(points); val ys = FloatArray(points); val seconds = FloatArray(points)
        for (i in 0 until points) {
            xs[i] = x; ys[i] = y; seconds[i] = time
            x += (random.nextFloat() - 0.5f) * spread / 20
            y += (random.nextFloat() - 0.5f) * spread / 20
            time += (1 + random.nextInt(20)) / 1000f
        }
        fun run(scale: Float) = if (extras) FloatArray(points) { random.nextFloat() * scale } else null
        return InkBatch(xs, ys, seconds, FloatArray(points) { random.nextFloat() }, run(1.5f), run(6f),
            if (extras) 3 else 1 + random.nextInt(3), if (extras) 0.026f else 0f, if (extras) random.nextInt() else 0, null)
    }

    @Test
    fun theTabletsLibraryReadsWhatTheDesktopWrites() {
        assumeTrue(TabletInk.available)
        repeat(200) { round ->
            val batch = batch(1 + random.nextInt(400), round % 2 == 0, at = if (round % 5 == 0) 200_000f else 0f)
            val read = TabletInk.decode(CodedInk.encode(batch))
            assertEquals(batch.x.size, read.size)
            assertEquals(batch.unitCm, read.getStrokeUnitLengthCm(), 0f)
            assertEquals(batch.noiseSeed, read.getNoiseSeed())
            val point = StrokeInput()
            for (i in batch.x.indices) {
                read.populate(i, point)
                val close = if (round % 5 == 0) 0.02f else 0.001f
                assertEquals(batch.x[i], point.x, close)
                assertEquals(batch.y[i], point.y, close)
                assertEquals(batch.seconds[i] * 1000, point.elapsedTimeMillis.toFloat(), 0.6f)
                assertEquals(batch.pressure!![i], point.pressure, 0.001f)
                batch.tilt?.let { assertEquals(it[i], point.tiltRadians, 0.001f) }
                batch.orientation?.let { assertEquals(it[i], point.orientationRadians, 0.001f) }
                assertEquals(when (batch.tool) { 1 -> InputToolType.MOUSE; 2 -> InputToolType.TOUCH; else -> InputToolType.STYLUS }, point.toolType)
            }
        }
    }

    @OptIn(ExperimentalInkBarrelTwistApi::class)
    @Test
    fun aMovedStrokeKeepsEverythingButItsPlace() {
        assumeTrue(TabletInk.available)
        val written = MutableStrokeInputBatch().apply {
            for (i in 0 until 300) add(InputToolType.STYLUS, 40 + i * 0.77f, 90 + (i % 17) * 1.3f, i * 5L,
                strokeUnitLengthCm = 0.03f, pressure = (i % 9) / 9f, tiltRadians = 0.4f, orientationRadians = 1f, barrelTwistRadians = i / 99f)
        }.encode()
        val inputs = Base64.getEncoder().encodeToString(written)
        var moved = inputs
        repeat(40) { moved = CodedInk.translate(moved, 12.5f, -842f) }
        val before = CodedInk.decode(inputs)
        val after = CodedInk.decode(moved)
        for (i in before.x.indices) {
            assertEquals(before.x[i] + 500f, after.x[i], 0.001f)
            assertEquals(before.y[i] - 33680f, after.y[i], 0.01f)
        }
        assertArrayEquals(before.pressure, after.pressure, 0f)
        assertArrayEquals(before.barrelTwist, after.barrelTwist, 0f)
        assertArrayEquals(before.seconds, after.seconds, 0f)
        assertEquals(300, TabletInk.decode(moved).size)
    }

    private fun strokeText(tool: String = "PEN", extra: String = "") =
        """{"inputs":"${CodedInk.encode(batch(20, true))}","tool":"$tool","colorArgb":-15262941,"size":2.5,"epsilon":0.05$extra}"""

    @Test
    fun untouchedInkGoesBackByteForByte() {
        val odd = """ { "version" : 2,"paper":{"a":[1,{"b":"]}\"\\"}]}, "strokes" : [ ${strokeText()} , ${strokeText(extra = ",\"later\":{\"x\":[1,2]}")} ], "tail":null } """
        val parsed = checkNotNull(DrawingText.parse(odd))
        assertEquals(2, parsed.strokes.size)
        val added = strokeText("MARKER")
        val out = parsed.with(parsed.strokes + added)
        assertTrue(out.startsWith(""" { "version" : 2,"paper":{"a":[1,{"b":"]}\"\\"}]}, "strokes" : ["""))
        assertTrue(out.endsWith(""", "tail":null } """))
        for (stroke in parsed.strokes) assertTrue(stroke in out)
        val again = checkNotNull(DrawingText.parse(out))
        assertEquals(parsed.strokes + added, again.strokes)

        val plain = """{"strokes":[${strokeText()},${strokeText()}]}"""
        assertEquals(plain, DrawingText.parse(plain)!!.let { it.with(it.strokes) })
        assertEquals("", DrawingText.parse("")!!.with(emptyList()))
        assertEquals("""{"strokes":[$added]}""", DrawingText.parse("")!!.with(listOf(added)))
        assertEquals("""{"version":3,"strokes":[$added]}""", DrawingText.parse("""{"version":3}""")!!.with(listOf(added)))
        assertEquals("""{"strokes":[$added]}""", DrawingText.parse("{}")!!.with(listOf(added)))
        for (bad in listOf("{", "[]", "nonsense", """{"strokes":[}""", """{"strokes":[1]}""", """{"strokes":[]} x""", """{"strokes":"x"}"""))
            assertNull(bad, DrawingText.parse(bad))
    }

    @Test
    fun aChangedStrokeKeepsFieldsThisBuildDoesNotKnow() {
        val text = strokeText(extra = ""","shape":"ARROW","later":{"x":[1,2]}""")
        val stroke = InkStroke.stored(text)
        assertSame(text, stroke.text)
        val changed = stroke.moved(10f, 20f).recolored(0xFF2386DC.toInt())
        val old = StrokeText.parse(text)
        val new = StrokeText.parse(changed.text)
        assertEquals(0xFF2386DC.toInt(), new.int("colorArgb"))
        assertTrue(changed.text.endsWith(""""shape":"ARROW","later":{"x":[1,2]}}"""))
        val a = CodedInk.decode(old.string("inputs")!!)
        val b = CodedInk.decode(new.string("inputs")!!)
        for (i in a.x.indices) { assertEquals(a.x[i] + 10, b.x[i], 0.001f); assertEquals(a.y[i] + 20, b.y[i], 0.001f) }
        // There and back again is the stroke as it was stored.
        assertSame(text, stroke.moved(10f, 20f).moved(-10f, -20f).text)
        // One that cannot be read is carried along unseen.
        val broken = InkStroke.stored("""{"inputs":"??","tool":"PEN"}""")
        assertNull(broken.bounds)
        assertEquals("""{"inputs":"??","tool":"PEN"}""", broken.moved(4f, 4f).text)
    }

    /** The tablet's InkCodec is kotlinx.serialization on this class, without defaults. */
    @Test
    fun aNewStrokeIsWrittenInTheTabletsWords() {
        val argb = 0xFFFFDF43.toInt()
        val stroke = InkStroke.written(InkTool.HIGHLIGHTER, argb, 18f, 0.05f, batch(30, false))
        val shape = InkStroke.written(InkTool.MARKER, argb, 3f, 0.05f, batch(5, false), InkShape.CIRCLE)
        val drawing = DrawingText.Empty.with(listOf(stroke.text, shape.text))
        val read = desktopJson.decodeFromString<StoredInk>(drawing)
        assertEquals(drawing, kotlinx.serialization.json.Json.encodeToString(StoredInk.serializer(), read))
        assertEquals(0x40FFDF43, read.strokes[0].colorArgb)
        assertNull(read.strokes[0].shape)
        assertEquals("CIRCLE", read.strokes[1].shape)
        assertEquals("MARKER", read.strokes[1].tool)
    }

    /** Hit testing and the page index rely on it: nothing is ever drawn outside a stroke's box. */
    @Test
    fun aStrokesBoxHoldsItsOutline() {
        for (tool in listOf("PEN", "MARKER", "HIGHLIGHTER", "DASHED")) repeat(60) {
            val batch = batch(2 + random.nextInt(80), true, spread = 100f + random.nextInt(900))
            val size = 1f + random.nextFloat() * 20
            val box = InkGeometry(batch, tool, size, 0.05f, false).bounds.inflate(0.01f)
            val drawn = nibOutline(tool, size, 0.05f, false, batch).bounds
            assertTrue("$tool $size: $drawn in $box", drawn.left >= box.left && drawn.top >= box.top &&
                drawn.right <= box.right && drawn.bottom <= box.bottom)
        }
    }
}
