package com.example.fucknotes.desktop.library

/** Arithmetic for the shelf's sparse positions, by the same rules as Android's. */
internal object NotePositions {
    /** Gap left between notes when they are renumbered; wide enough for many moves between them. */
    const val STEP: Long = 1L shl 20

    /** The place between two neighbours, or null when they are too close and need renumbering first. */
    fun between(before: Long?, after: Long?): Long? = when {
        before == null && after == null -> 0L
        before == null -> after!! - STEP
        after == null -> before + STEP
        after - before >= 2 -> before + (after - before) / 2
        else -> null
    }

    /**
     * New positions that make [positions] rise in the order given, for as few notes as possible: every
     * one that changes is a version to send to each device. The longest run that rises already stays.
     */
    fun inOrder(positions: List<Long>): Map<Int, Long> {
        val keep = longestRise(positions)
        val moved = LinkedHashMap<Int, Long>()
        var i = 0
        while (i < positions.size) {
            if (i in keep) { i++; continue }
            var end = i
            while (end < positions.size && end !in keep) end++
            val count = end - i
            val low = if (i == 0) null else positions[i - 1].let { moved[i - 1] ?: it }
            val high = positions.getOrNull(end)
            val start = low ?: ((high ?: 0L) - STEP * (count + 1))
            val step = if (high == null) STEP else (high - start) / (count + 1)
            if (step < 1) return positions.indices.associateWith { it * STEP }
            for (k in 0 until count) moved[i + k] = start + step * (k + 1)
            i = end
        }
        return moved
    }

    private fun longestRise(values: List<Long>): Set<Int> {
        val tails = ArrayList<Int>()
        val previous = IntArray(values.size) { -1 }
        for (i in values.indices) {
            var low = 0
            var high = tails.size
            while (low < high) { val mid = (low + high) / 2; if (values[tails[mid]] < values[i]) low = mid + 1 else high = mid }
            if (low > 0) previous[i] = tails[low - 1]
            if (low == tails.size) tails += i else tails[low] = i
        }
        val keep = HashSet<Int>()
        var at = tails.lastOrNull() ?: -1
        while (at >= 0) { keep += at; at = previous[at] }
        return keep
    }
}
