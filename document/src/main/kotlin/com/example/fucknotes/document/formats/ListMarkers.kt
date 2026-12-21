package com.example.fucknotes.document.formats

import com.example.fucknotes.document.ListItem
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.Paragraph

/** What each list level shows when the document does not say: Word's own order. */
internal fun defaultMarker(kind: ListKind, level: Int): String = when (kind) {
    ListKind.BULLET -> arrayOf("disc", "circle", "square")[Math.floorMod(level, 3)]
    ListKind.NUMBER -> arrayOf("1.", "a.", "i.")[Math.floorMod(level, 3)]
    ListKind.CHECK -> ""
}

internal val ListItem.shownMarker: String get() = marker ?: defaultMarker(kind, level)

/** Counts list items down a document, the way the page does. */
internal class ListCounter {
    private val counts = HashMap<String, IntArray>()

    /** The number of this item; the numbers of the levels above it stay in place for "1.1.". */
    fun next(item: ListItem): IntArray {
        val levels = counts.getOrPut(item.listId) { IntArray(LEVELS) }
        val level = item.level.coerceIn(0, LEVELS - 1)
        levels[level] = item.startAt ?: (levels[level] + 1)
        for (deeper in level + 1 until LEVELS) levels[deeper] = 0
        return levels
    }

    fun nextOf(paragraph: Paragraph): Int? =
        paragraph.format.list?.takeIf { it.kind == ListKind.NUMBER }?.let { next(it)[it.level.coerceIn(0, LEVELS - 1)] }

    companion object {
        const val LEVELS = 9
    }
}
