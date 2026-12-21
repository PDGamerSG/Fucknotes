package com.example.fucknotes.desktop

import java.util.Base64
import java.util.zip.GZIPInputStream

internal data class InkBatch(
    val x: FloatArray,
    val y: FloatArray,
    val seconds: FloatArray,
    val pressure: FloatArray?,
    val tilt: FloatArray?,
    val orientation: FloatArray?,
    val tool: Int,
    val unitCm: Float,
    val noiseSeed: Int,
    val barrelTwist: FloatArray?,
)

/** Reads Ink's storage format on every desktop without depending on the Ink native runtime. */
internal object CodedInk {
    private const val MAX_BYTES = 16 * 1024 * 1024
    private const val MAX_POINTS = 1_000_000

    fun decode(inputs: String): InkBatch {
        require(inputs.length <= MAX_BYTES * 2)
        return GZIPInputStream(Base64.getDecoder().decode(inputs).inputStream()).use {
            val bytes = it.readNBytes(MAX_BYTES + 1)
            require(bytes.size <= MAX_BYTES)
            decodeProto(bytes)
        }
    }

    fun decodeProto(bytes: ByteArray): InkBatch {
        val reader = Wire(bytes)
        val runs = arrayOfNulls<NumericRun>(12)
        var tool = 0
        var unitCm = 0f
        var noiseSeed = 0
        while (reader.hasNext) {
            val tag = reader.tag()
            val field = tag ushr 3
            when {
                field in 1..6 && tag and 7 == 2 || tag == 90 -> {
                    val run = runs[field] ?: NumericRun().also { runs[field] = it }
                    run.read(reader.message())
                }
                tag == 56 -> tool = reader.varint().toInt()
                tag == 69 -> unitCm = reader.float()
                tag == 77 -> noiseSeed = reader.fixed32()
                else -> reader.skip(tag)
            }
        }
        val x = runs[1]?.values() ?: FloatArray(0)
        fun run(field: Int): FloatArray? = runs[field]?.values()?.also { require(it.size == x.size) }
        val y = run(2) ?: FloatArray(0)
        val time = run(3) ?: FloatArray(0)
        require(y.size == x.size && time.size == x.size)
        return InkBatch(x, y, time, run(4), run(5), run(6), tool, unitCm, noiseSeed, run(11))
    }

    private class NumericRun {
        private var deltas = IntArray(16)
        private var size = 0
        private var scale = 1f
        private var offset = 0f

        fun read(reader: Wire) {
            while (reader.hasNext) {
                when (val tag = reader.tag()) {
                    8 -> append(reader.sint())
                    10 -> {
                        val packed = reader.message()
                        while (packed.hasNext) append(packed.sint())
                    }
                    21 -> scale = reader.float()
                    29 -> offset = reader.float()
                    else -> reader.skip(tag)
                }
            }
        }

        private fun append(delta: Int) {
            require(size < MAX_POINTS)
            if (deltas.size == size) deltas = deltas.copyOf(deltas.size * 2)
            deltas[size++] = delta
        }

        fun values(): FloatArray {
            require(scale.isFinite() && offset.isFinite())
            // Accumulate quantized integers first, so long strokes don't accumulate rounding error.
            var sum = 0L
            return FloatArray(size) {
                sum += deltas[it]
                (offset + scale.toDouble() * sum).toFloat().also { value -> require(value.isFinite()) }
            }
        }
    }

    private class Wire(private val bytes: ByteArray, private var pos: Int = 0, private val end: Int = bytes.size) {
        val hasNext: Boolean get() = pos < end

        private fun byte(): Int {
            require(pos < end) { "Truncated Ink message" }
            return bytes[pos++].toInt() and 255
        }

        fun varint(): Long {
            var value = 0L
            for (shift in 0..63 step 7) {
                val part = byte()
                require(shift != 63 || part <= 1)
                value = value or ((part and 127).toLong() shl shift)
                if (part < 128) return value
            }
            error("Invalid Ink varint")
        }

        fun tag(): Int = varint().also { require(it in 8..0xffffffffL) }.toInt()
        fun sint(): Int {
            val value = varint().also { require(it in 0..0xffffffffL) }.toInt()
            return (value ushr 1) xor -(value and 1)
        }
        fun fixed32(): Int = byte() or (byte() shl 8) or (byte() shl 16) or (byte() shl 24)
        fun float(): Float = Float.fromBits(fixed32())
        fun message(): Wire {
            val length = varint().also { require(it in 0..(end - pos).toLong()) }.toInt()
            val start = pos
            advance(length)
            return Wire(bytes, start, pos)
        }

        private fun advance(count: Int) {
            require(count <= end - pos)
            pos += count
        }

        fun skip(tag: Int, depth: Int = 0) {
            when (tag and 7) {
                0 -> varint()
                1 -> advance(8)
                2 -> message()
                3 -> {
                    require(depth < 32)
                    val close = (tag and -8) or 4
                    var next = tag()
                    while (next != close) {
                        skip(next, depth + 1)
                        next = tag()
                    }
                }
                5 -> advance(4)
                else -> error("Invalid Ink wire type")
            }
        }
    }
}
