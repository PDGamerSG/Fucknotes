package com.example.fucknotes.data.ink

import androidx.ink.geometry.Box
import androidx.ink.geometry.ImmutableBox
import androidx.ink.strokes.ImmutableStrokeInputBatch
import androidx.ink.strokes.StrokeInput
import androidx.ink.strokes.StrokeInputBatch
import java.util.zip.CRC32
import java.util.zip.Inflater

/** The path of one stored stroke, and the box its points lie in; null for a path without points. */
internal class StoredInputs(val batch: ImmutableStrokeInputBatch, val box: Box?)

/**
 * Opens stored paths: Base64 around gzip around the library's own message. A long notebook has
 * tens of thousands, so one reader keeps its buffers and its unzipper for all of them, and takes
 * the extent of the path from the message on the way. One per thread.
 *
 * Everything it does not recognise gives null, which sends the caller to the library's decoder.
 */
internal class StoredInputsReader {
    private var packed = ByteArray(1024)
    private var plain = ByteArray(4096)
    private val unzip = Inflater(true)
    private val crc = CRC32()

    fun read(stored: String): StoredInputs? {
        val packedSize = unwrap(stored)
        if (packedSize < 0) return null
        val size = inflate(packedSize)
        if (size < 0) return null
        val batch = InkRuntime.inputs(plain, size)
        if (batch.size == 0) return StoredInputs(batch, null)
        return StoredInputs(batch, extent(size, batch.size) ?: extentOf(batch))
    }

    private fun unwrap(text: String): Int {
        val length = text.length
        if (length == 0 || length % 4 != 0) return -1
        if (packed.size < length / 4 * 3) packed = ByteArray(length)
        var out = 0
        var i = 0
        while (i < length) {
            var word = 0
            var pad = 0
            for (k in 0 until 4) {
                val c = text[i + k].code
                val value = when {
                    c == '='.code && i + 4 == length && k >= 2 -> { pad++; 0 }
                    pad > 0 || c >= 128 -> return -1
                    else -> SIXTY_FOUR[c]
                }
                if (value < 0) return -1
                word = word shl 6 or value
            }
            packed[out++] = (word shr 16).toByte()
            if (pad < 2) packed[out++] = (word shr 8).toByte()
            if (pad < 1) packed[out++] = word.toByte()
            i += 4
        }
        return out
    }

    private fun inflate(size: Int): Int {
        // Only the plain ten-byte header Java writes, and the checksum and length after the data.
        if (size < 18 || packed[0] != 0x1f.toByte() || packed[1] != 0x8b.toByte() || packed[2] != 8.toByte() || packed[3] != 0.toByte()) return -1
        unzip.reset()
        unzip.setInput(packed, 10, size - 18)
        var out = 0
        while (!unzip.finished()) {
            if (out == plain.size) plain = plain.copyOf(plain.size * 2)
            val got = unzip.inflate(plain, out, plain.size - out)
            if (got == 0 && !unzip.finished() && (unzip.needsInput() || unzip.needsDictionary())) return -1
            out += got
        }
        crc.reset()
        crc.update(plain, 0, out)
        return if (crc.value.toInt() == little(packed, size - 8) && out == little(packed, size - 4)) out else -1
    }

    private fun little(bytes: ByteArray, at: Int): Int = (bytes[at].toInt() and 255) or
        (bytes[at + 1].toInt() and 255 shl 8) or (bytes[at + 2].toInt() and 255 shl 16) or (bytes[at + 3].toInt() shl 24)

    // ---- extent ----------------------------------------------------------------

    private var at = 0

    private fun varint(end: Int): Long {
        var value = 0L
        var shift = 0
        while (at < end && shift < 64) {
            val b = plain[at++].toInt()
            value = value or ((b and 127).toLong() shl shift)
            if (b >= 0) return value
            shift += 7
        }
        throw IndexOutOfBoundsException()
    }

    /** The message starts with the x and the y of every point, each as steps from the last one. */
    private fun extent(size: Int, count: Int): Box? = runCatching {
        at = 0
        val x = run(1, size, count) ?: return null
        val y = run(2, size, count) ?: return null
        ImmutableBox.fromTwoPoints(x.first, y.first, x.second, y.second)
    }.getOrNull()

    private fun run(field: Int, size: Int, count: Int): Pair<Float, Float>? {
        if (varint(size) != (field shl 3 or 2).toLong()) return null
        val end = at + varint(size).toInt()
        if (end !in at..size || varint(end) != 10L) return null
        val stepsEnd = at + varint(end).toInt()
        if (stepsEnd !in at..end) return null
        var place = 0L
        var low = Long.MAX_VALUE
        var high = Long.MIN_VALUE
        var points = 0
        while (at < stepsEnd) {
            val step = varint(stepsEnd)
            place += (step ushr 1) xor -(step and 1)
            if (place < low) low = place
            if (place > high) high = place
            points++
        }
        var scale = 1f
        var offset = 0f
        while (at < end) when (varint(end)) {
            21L -> { scale = Float.fromBits(little(plain, at)); at += 4 }
            29L -> { offset = Float.fromBits(little(plain, at)); at += 4 }
            else -> return null
        }
        if (points != count || at != end || !(scale > 0f)) return null
        return low * scale + offset to high * scale + offset
    }

    companion object {
        private val readers = ThreadLocal.withInitial { StoredInputsReader() }

        fun read(stored: String): StoredInputs? = readers.get()!!.read(stored)

        fun extentOf(batch: StrokeInputBatch): Box? {
            if (batch.size == 0) return null
            val point = StrokeInput()
            var left = Float.MAX_VALUE; var top = Float.MAX_VALUE
            var right = -Float.MAX_VALUE; var bottom = -Float.MAX_VALUE
            for (i in 0 until batch.size) {
                batch.populate(i, point)
                left = minOf(left, point.x); right = maxOf(right, point.x)
                top = minOf(top, point.y); bottom = maxOf(bottom, point.y)
            }
            return ImmutableBox.fromTwoPoints(left, top, right, bottom)
        }

        private val SIXTY_FOUR = IntArray(128) { -1 }.also { table ->
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".forEachIndexed { i, c -> table[c.code] = i }
        }
    }
}
