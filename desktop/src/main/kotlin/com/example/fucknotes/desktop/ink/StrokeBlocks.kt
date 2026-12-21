package com.example.fucknotes.desktop.ink

import androidx.compose.ui.geometry.Rect

/**
 * Finds the strokes in an area. Strokes written one after another lie close together, so a box
 * around every [SIZE] of them rules out nearly all of a notebook at once, and a new stroke costs
 * only the last box.
 */
internal class StrokeBlocks private constructor(val strokes: List<InkStroke>, private val boxes: FloatArray) {
    /** The same index over [next]; what the two lists share at the start is not looked at again. */
    fun with(next: List<InkStroke>): StrokeBlocks {
        if (next === strokes) return this
        val shared = commonStart(strokes, next)
        val from = shared / SIZE
        val out = boxes.copyOf((next.size + SIZE - 1) / SIZE * 4)
        for (block in from until out.size / 4) {
            var left = Float.POSITIVE_INFINITY
            var top = Float.POSITIVE_INFINITY
            var right = Float.NEGATIVE_INFINITY
            var bottom = Float.NEGATIVE_INFINITY
            for (i in block * SIZE until minOf(next.size, (block + 1) * SIZE)) {
                val box = next[i].bounds ?: continue
                left = minOf(left, box.left); top = minOf(top, box.top)
                right = maxOf(right, box.right); bottom = maxOf(bottom, box.bottom)
            }
            out[block * 4] = left; out[block * 4 + 1] = top; out[block * 4 + 2] = right; out[block * 4 + 3] = bottom
        }
        return StrokeBlocks(next, out)
    }

    /** Calls [action] for the strokes in [area], in the order they were written, until it returns false. */
    inline fun each(area: Rect, from: Int = 0, action: (InkStroke) -> Boolean) {
        for (block in from / SIZE until blockCount) {
            if (!meets(block, area)) continue
            for (i in maxOf(from, block * SIZE) until minOf(strokes.size, (block + 1) * SIZE)) {
                val stroke = strokes[i]
                if (stroke.bounds?.overlaps(area) == true && !action(stroke)) return
            }
        }
    }

    fun inside(area: Rect, from: Int = 0): List<InkStroke> = buildList { each(area, from) { add(it); true } }

    /** How many strokes are in [area], counting no further than [limit]. */
    fun count(area: Rect, limit: Int, from: Int = 0): Int {
        var n = 0
        each(area, from) { ++n < limit }
        return n
    }

    @PublishedApi internal val blockCount: Int get() = boxes.size / 4
    @PublishedApi internal fun meets(block: Int, area: Rect): Boolean = boxes[block * 4] < area.right &&
        boxes[block * 4 + 2] > area.left && boxes[block * 4 + 1] < area.bottom && boxes[block * 4 + 3] > area.top

    companion object {
        const val SIZE = 32
        val Empty = StrokeBlocks(emptyList(), FloatArray(0))
    }
}

internal fun commonStart(a: List<InkStroke>, b: List<InkStroke>): Int {
    val most = minOf(a.size, b.size)
    var i = 0
    while (i < most && a[i] === b[i]) i++
    return i
}
