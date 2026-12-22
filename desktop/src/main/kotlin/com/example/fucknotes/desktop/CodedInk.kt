package com.example.fucknotes.desktop

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal data class InkBatch(
    val x: FloatArray,
    val y: FloatArray,
    val seconds: FloatArray,
    val pressure: FloatArray? = null,
    val tilt: FloatArray? = null,
    val orientation: FloatArray? = null,
    val tool: Int = STYLUS,
    val unitCm: Float = 0f,
    val noiseSeed: Int = 0,
    val barrelTwist: FloatArray? = null,
) {
    companion object { const val STYLUS = 3 }
}

/** Reads and writes Ink's storage format on every desktop without the Ink native runtime. */
internal object CodedInk {
    private const val MAX_BYTES = 16 * 1024 * 1024
    private const val MAX_POINTS = 1_000_000
    private const val FINE_STEP = 1f / 1024

    fun decode(inputs: String): InkBatch = decodeProto(unpack(inputs))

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

    /** The batch in the form the Ink library stores it: a gzipped message, Base64 without line breaks. */
    fun encode(batch: InkBatch): String = pack(encodeProto(batch))

    fun encodeProto(batch: InkBatch): ByteArray = WireWriter().apply {
        val extent = maxOf(spread(batch.x), spread(batch.y))
        // A thousandth of a point is far below what a pen can place. The coarser step keeps the
        // running sum of a stroke across a very large canvas inside the format's 32-bit integers.
        val step = if (extent < 1_000_000f) FINE_STEP else 1f / 64
        run(1, batch.x, step, batch.x.firstOrNull()?.onGrid(step) ?: 0f)
        run(2, batch.y, step, batch.y.firstOrNull()?.onGrid(step) ?: 0f)
        run(3, batch.seconds, 0.001f)
        batch.pressure?.let { run(4, it, FINE_STEP) }
        batch.tilt?.let { run(5, it, FINE_STEP) }
        batch.orientation?.let { run(6, it, FINE_STEP) }
        tag(7, 0); varint(batch.tool.toLong())
        if (batch.unitCm > 0f) { tag(8, 5); fixed32(batch.unitCm.toRawBits()) }
        if (batch.noiseSeed != 0) { tag(9, 5); fixed32(batch.noiseSeed) }
        batch.barrelTwist?.let { run(11, it, FINE_STEP) }
    }.toByteArray()

    /**
     * The same stroke somewhere else. Each axis is stored as whole steps from an offset, so only
     * the two offsets are written anew: nothing is rounded a second time, however often a stroke
     * is moved, and fields this build does not know stay as they are.
     */
    fun translate(inputs: String, dx: Float, dy: Float): String {
        val bytes = unpack(inputs)
        val reader = Wire(bytes)
        val out = WireWriter()
        // Only the last offset of an axis counts, even if a writer split the axis over messages.
        val offsets = floatArrayOf(0f, 0f)
        var start = 0
        while (reader.hasNext) {
            val tag = reader.tag()
            if (tag != 10 && tag != 18) {
                reader.skip(tag)
                out.write(bytes, start, reader.position - start)
            } else {
                val axis = (tag ushr 3) - 1
                val run = reader.message()
                val kept = WireWriter()
                while (run.hasNext) {
                    val from = run.position
                    val inner = run.tag()
                    if (inner == 29) offsets[axis] = run.float() else {
                        run.skip(inner)
                        kept.write(bytes, from, run.position - from)
                    }
                }
                kept.varint(29)
                kept.fixed32((offsets[axis] + if (axis == 0) dx else dy).toRawBits())
                out.varint(tag.toLong())
                out.varint(kept.size().toLong())
                kept.writeTo(out)
            }
            start = reader.position
        }
        return pack(out.toByteArray())
    }

    /** Where the encoder will put a coordinate, so a new stroke looks the same before and after saving. */
    fun Float.onGrid(step: Float = FINE_STEP): Float = ((this / step).roundToLong() * step.toDouble()).toFloat()

    private fun unpack(inputs: String): ByteArray {
        require(inputs.length <= MAX_BYTES * 2)
        return GZIPInputStream(Base64.getDecoder().decode(inputs).inputStream()).use {
            it.readNBytes(MAX_BYTES + 1).also { bytes -> require(bytes.size <= MAX_BYTES) }
        }
    }

    private fun pack(message: ByteArray): String {
        val zipped = ByteArrayOutputStream(message.size / 2 + 32)
        GZIPOutputStream(zipped).use { it.write(message) }
        return Base64.getEncoder().encodeToString(zipped.toByteArray())
    }

    private fun spread(values: FloatArray) = if (values.isEmpty()) 0f else values.max() - values.min()

    private class WireWriter : ByteArrayOutputStream() {
        fun varint(value: Long) {
            var n = value
            while (n and 127.inv().toLong() != 0L) {
                write((n.toInt() and 127) or 128)
                n = n ushr 7
            }
            write(n.toInt())
        }

        fun tag(field: Int, type: Int) = varint(((field shl 3) or type).toLong())
        fun fixed32(bits: Int) { for (shift in 0..24 step 8) write(bits ushr shift and 255) }

        /** One axis: the change from point to point in whole [scale] steps, counted from [offset]. */
        fun run(field: Int, values: FloatArray, scale: Float, offset: Float = 0f) {
            val deltas = WireWriter()
            var last = 0
            for (value in values) {
                val step = ((value.toDouble() - offset) / scale).roundToInt()
                val delta = step - last
                deltas.varint(((delta shl 1) xor (delta shr 31)).toLong() and 0xffffffffL)
                last = step
            }
            val run = WireWriter()
            run.tag(1, 2)
            run.varint(deltas.size().toLong())
            deltas.writeTo(run)
            run.tag(2, 5)
            run.fixed32(scale.toRawBits())
            if (offset != 0f) { run.tag(3, 5); run.fixed32(offset.toRawBits()) }
            tag(field, 2)
            varint(run.size().toLong())
            run.writeTo(this)
        }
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
        val position: Int get() = pos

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
