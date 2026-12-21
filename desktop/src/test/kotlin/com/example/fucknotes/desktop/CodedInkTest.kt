package com.example.fucknotes.desktop

import androidx.ink.storage.decode
import androidx.ink.storage.encode
import androidx.ink.brush.ExperimentalInkBarrelTwistApi
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.StrokeInput
import androidx.ink.strokes.StrokeInputBatch
import androidx.ink.brush.InputToolType
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPOutputStream
import kotlin.math.cos
import kotlin.math.sin

class CodedInkTest {
    @Test
    fun decodesPackedAndUnpackedDeltasAndSkipsFutureFields() {
        val message = proto {
            bytes(1, proto {
                sint(1, -3)
                bytes(1, proto { zigzag(10); zigzag(-2) })
                float(2, 0.5f)
                float(3, 4f)
                scalar(13, 123)
            })
            bytes(2, numeric(5, 7, -2))
            bytes(3, numeric(0, 1, 1))
            scalar(7, 3)
            float(8, 0.02f)
            fixed(9, 0x9a95b27f.toInt())
            scalar(20, 91)
            bytes(21, byteArrayOf(1, 2, 3))
            raw((22 shl 3) or 3)
            fixed(1, 123)
            raw((22 shl 3) or 4)
            bytes(11, numeric(2, -1, 3))
        }
        val batch = CodedInk.decodeProto(message)
        assertArrayEquals(floatArrayOf(2.5f, 7.5f, 6.5f), batch.x, 0f)
        assertArrayEquals(floatArrayOf(5f, 12f, 10f), batch.y, 0f)
        assertArrayEquals(floatArrayOf(0f, 1f, 2f), batch.seconds, 0f)
        assertArrayEquals(floatArrayOf(2f, 1f, 4f), batch.barrelTwist, 0f)
        assertNull(batch.pressure)
        assertEquals(3, batch.tool)
        assertEquals(0.02f, batch.unitCm, 0f)
        assertEquals(0x9a95b27f.toInt(), batch.noiseSeed)
        assertTrue(runCatching { CodedInk.decodeProto(message.copyOf(message.size - 1)) }.isFailure)
    }

    @OptIn(ExperimentalInkBarrelTwistApi::class)
    @Test
    fun readsRealInkEncodingPointForPoint() {
        val os = when (platform) { "macos" -> "macos"; "linux" -> "linux"; else -> "windows" }
        val arch = when (System.getProperty("os.arch")) { "aarch64", "arm64" -> if (os == "macos") "arm64" else "aarch64"; else -> "x86_64" }
        assumeTrue("The Ink JVM artifact has no native library for $os-$arch",
            javaClass.getResource("/$os-$arch/libink.so") != null)
        val original = MutableStrokeInputBatch()
        original.setNoiseSeed(0x9a95b27f.toInt())
        for (i in 0 until 257) {
            original.add(InputToolType.STYLUS, sin(i * 0.15f) * 144 - 97, cos(i * 0.09f) * 56 + 31,
                i * 12L, strokeUnitLengthCm = 0.04f, pressure = (i % 20) / 20f,
                tiltRadians = i / 257f, orientationRadians = i / 55f, barrelTwistRadians = i / 71f)
        }
        val encoded = original.encode()
        val expected = StrokeInputBatch.decode(encoded)
        val batch = CodedInk.decode(Base64.getEncoder().encodeToString(encoded))
        assertEquals(expected.size, batch.x.size)
        assertEquals(expected.getNoiseSeed(), batch.noiseSeed)
        assertEquals(expected.getStrokeUnitLengthCm(), batch.unitCm, 0f)
        assertEquals(3, batch.tool)
        val point = StrokeInput()
        for (i in 0 until expected.size) {
            expected.populate(i, point)
            assertEquals(point.x, batch.x[i], 0.001f)
            assertEquals(point.y, batch.y[i], 0.001f)
            assertEquals(point.elapsedTimeMillis / 1000f, batch.seconds[i], 0.001f)
            assertEquals(point.pressure, batch.pressure!![i], 0.00001f)
            assertEquals(point.tiltRadians, batch.tilt!![i], 0.00001f)
            assertEquals(point.orientationRadians, batch.orientation!![i], 0.00001f)
            assertEquals(point.getBarrelTwistRadians(), batch.barrelTwist!![i], 0.00001f)
        }

        val mouse = MutableStrokeInputBatch().add(InputToolType.MOUSE, -3f, 5f, 0).encode()
        val mouseBatch = CodedInk.decode(Base64.getEncoder().encodeToString(mouse))
        assertArrayEquals(floatArrayOf(-3f), mouseBatch.x, 0f)
        assertArrayEquals(floatArrayOf(5f), mouseBatch.y, 0f)
        assertEquals(1, mouseBatch.tool)
        assertNull(mouseBatch.pressure)
        assertNull(mouseBatch.barrelTwist)
    }
}

internal fun proto(content: FixtureWire.() -> Unit): ByteArray = FixtureWire().apply(content).toByteArray()
internal fun numeric(vararg deltas: Int): ByteArray = proto { bytes(1, proto { deltas.forEach(::zigzag) }) }
internal fun codedFixture(x: IntArray, y: IntArray, pressure: IntArray): String {
    fun deltas(values: IntArray) = IntArray(values.size) { i -> values[i] - values.getOrElse(i - 1) { 0 } }
    val wire = proto {
        bytes(1, numeric(*deltas(x)))
        bytes(2, numeric(*deltas(y)))
        bytes(3, proto { bytes(1, proto { repeat(x.size) { zigzag(if (it == 0) 0 else 1) } }); float(2, 0.016f) })
        bytes(4, proto { bytes(1, proto { deltas(pressure).forEach(::zigzag) }); float(2, 0.01f) })
        scalar(7, 3)
    }
    val zipped = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(wire) } }
    return Base64.getEncoder().encodeToString(zipped.toByteArray())
}

internal class FixtureWire : ByteArrayOutputStream() {
    fun raw(value: Int) {
        var n = value
        while (n and 127 != n) {
            write((n and 127) or 128)
            n = n ushr 7
        }
        write(n)
    }
    fun zigzag(value: Int) = raw((value shl 1) xor (value shr 31))
    fun sint(field: Int, value: Int) { raw(field shl 3); zigzag(value) }
    fun scalar(field: Int, value: Int) { raw(field shl 3); raw(value) }
    fun bytes(field: Int, bytes: ByteArray) { raw((field shl 3) or 2); raw(bytes.size); write(bytes) }
    fun fixed(field: Int, bits: Int) {
        raw((field shl 3) or 5)
        for (i in 0..24 step 8) write(bits ushr i and 255)
    }
    fun float(field: Int, value: Float) = fixed(field, value.toRawBits())
}
