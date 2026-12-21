package com.example.fucknotes.desktop.ink

import com.example.fucknotes.desktop.CodedInk
import com.example.fucknotes.desktop.InkBatch
import com.example.fucknotes.desktop.inkColors
import com.example.fucknotes.desktop.nibOutline
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Path

/**
 * The stroke under the pen. It is modelled as it is written, by the same rules as a stored one, so
 * nothing moves when the pen lifts. All but the last stretch of it is finished and is not worked
 * out again, however long the stroke gets.
 */
internal class LiveStroke(val tool: InkTool, val colorArgb: Int, val size: Float, private val epsilon: Float, private val unitCm: Float) {
    private var x = FloatArray(256)
    private var y = FloatArray(256)
    private var seconds = FloatArray(256)
    private var pressure = FloatArray(256)
    var count = 0
        private set

    private val spring = if (tool == InkTool.PEN) SpringModel(epsilon) else null
    private val nib = PenNib(size, true, unitCm)
    private val done = ArrayList<Path>()
    private var frozen = 0
    private var tail: Path? = null

    /** Adds a place the pen was at. One in the same millisecond or the same spot as the last adds nothing. */
    fun add(px: Float, py: Float, atSeconds: Float, force: Float) {
        val gx = with(CodedInk) { px.onGrid() }
        val gy = with(CodedInk) { py.onGrid() }
        val time = Math.round(atSeconds * 1000) / 1000f
        if (count > 0 && (time <= seconds[count - 1] || gx == x[count - 1] && gy == y[count - 1])) return
        if (count == x.size) {
            x = x.copyOf(count * 2); y = y.copyOf(count * 2)
            seconds = seconds.copyOf(count * 2); pressure = pressure.copyOf(count * 2)
        }
        x[count] = gx; y[count] = gy; seconds[count] = time
        pressure[count] = with(CodedInk) { force.onGrid() }
        spring?.add(gx, gy, time, pressure[count])
        count++
        tail?.close()
        tail = null
    }

    val batch: InkBatch get() = InkBatch(x.copyOf(count), y.copyOf(count), seconds.copyOf(count), pressure.copyOf(count),
        tool = InkBatch.STYLUS, unitCm = unitCm)

    fun finish(): InkStroke = InkStroke.written(tool, colorArgb, size, epsilon, batch)

    fun draw(canvas: Canvas, dark: Boolean) {
        if (count == 0) return
        val end = tail ?: outline().also { tail = it }
        val (day, night) = inkColors(tool.name, InkStroke.stored(tool, colorArgb))
        Paint().use { paint ->
            paint.isAntiAlias = true
            paint.color = if (dark) night else day
            for (path in done) canvas.drawPath(path, paint)
            canvas.drawPath(end, paint)
        }
    }

    private fun outline(): Path {
        // The other brushes only average their inputs, which is quick however many there are.
        val spring = spring ?: return nibOutline(tool.name, size, epsilon, false, batch).toPath()
        val path = spring.path
        val before = path.size
        val end = spring.asFinished {
            nib.shape(path, spring.state, before)
            Contours().apply { roundSweep(path.simplified(frozen, path.size)) }.toPath()
        }
        val cut = minOf(nib.finished, before) - 1
        if (cut - frozen >= STRETCH) {
            done.add(Contours().apply { roundSweep(path.simplified(frozen, cut + 1)) }.toPath())
            frozen = cut
        }
        return end
    }

    fun close() {
        done.forEach(Path::close)
        tail?.close()
    }

    private companion object { const val STRETCH = 96 }
}
