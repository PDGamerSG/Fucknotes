package com.example.fucknotes.ui.editor.ink

import androidx.compose.ui.geometry.Offset
import com.example.fucknotes.data.ink.InkStroke

/**
 * Immutable stroke lists share their prefix after a pen lift. Index that prefix once, then
 * only extend it. Small consecutive blocks preserve draw order across page boundaries and
 * keep storage bounded even for a single stroke spanning the entire notebook.
 */
internal class StrokeIndex {
    private var snapshot: List<InkStroke> = emptyList()
    private val blocks = ArrayList<WorldRect>()

    private fun update(strokes: List<InkStroke>) {
        if (strokes === snapshot) return
        var common = 0
        val limit = minOf(strokes.size, snapshot.size)
        while (common < limit && strokes[common] === snapshot[common]) common++
        val keep = common / BLOCK
        blocks.subList(keep, blocks.size).clear()
        for (start in keep * BLOCK until strokes.size step BLOCK) {
            var left = Float.POSITIVE_INFINITY
            var top = Float.POSITIVE_INFINITY
            var right = Float.NEGATIVE_INFINITY
            var bottom = Float.NEGATIVE_INFINITY
            for (i in start until minOf(start + BLOCK, strokes.size)) {
                val box = strokes[i].bounds
                left = minOf(left, box?.xMin ?: Float.NEGATIVE_INFINITY)
                top = minOf(top, box?.yMin ?: Float.NEGATIVE_INFINITY)
                right = maxOf(right, box?.xMax ?: Float.POSITIVE_INFINITY)
                bottom = maxOf(bottom, box?.yMax ?: Float.POSITIVE_INFINITY)
            }
            blocks.add(WorldRect(left, top, right, bottom))
        }
        snapshot = strokes
    }

    fun forEachVisible(
        strokes: List<InkStroke>, area: WorldRect,
        selected: Set<Int> = emptySet(), drag: Offset = Offset.Zero,
        visit: (InkStroke, Boolean, Int) -> Unit,
    ) {
        update(strokes)
        val moving = drag != Offset.Zero && selected.isNotEmpty()
        for (b in blocks.indices) {
            val block = blocks[b]
            if (!moving && !area.overlaps(block.left, block.top, block.right, block.bottom)) continue
            val start = b * BLOCK
            for (i in start until minOf(start + BLOCK, strokes.size)) {
                val ink = strokes[i]
                val box = ink.bounds
                val moved = moving && i in selected
                if (moved || box == null || area.overlaps(box.xMin, box.yMin, box.xMax, box.yMax)) {
                    visit(ink, moved, i)
                }
            }
        }
    }

    private companion object { const val BLOCK = 32 }
}
