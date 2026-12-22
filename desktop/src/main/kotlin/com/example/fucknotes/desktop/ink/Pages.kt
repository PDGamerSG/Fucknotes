package com.example.fucknotes.desktop.ink

import kotlin.math.floor

/** A paper size in points, which is also the unit of ink, so a page keeps its size on every device. */
internal enum class PageFormat(val label: String, val shortSide: Float, val longSide: Float) {
    A4("A4", 595f, 842f),
    A5("A5", 420f, 595f),
    B5("B5", 499f, 709f),
    LETTER("Letter", 612f, 792f),
}

/** A notebook's sheet, as the one string the note stores for it. */
internal data class PageSpec(
    val format: PageFormat = PageFormat.A4,
    val landscape: Boolean = false,
    /** Set for the pages of an imported PDF, which have a size of their own. */
    val custom: Pair<Float, Float>? = null,
) {
    val width: Float get() = custom?.first ?: if (landscape) format.longSide else format.shortSide
    val height: Float get() = custom?.second ?: if (landscape) format.shortSide else format.longSide

    fun topOf(index: Int): Float = index * height
    fun indexAt(y: Float): Int = floor(y / height).toInt()

    fun encode(): String = when {
        custom != null -> "PDF_${custom.first}_${custom.second}"
        landscape -> "${format.name}_L"
        else -> format.name
    }

    companion object {
        fun decode(raw: String): PageSpec {
            if (raw.startsWith("PDF_")) {
                val parts = raw.split('_')
                val w = parts.getOrNull(1)?.toFloatOrNull()
                val h = parts.getOrNull(2)?.toFloatOrNull()
                if (w != null && h != null && w in 72f..2000f && h in 72f..2000f) return PageSpec(custom = w to h)
            }
            val name = raw.removeSuffix("_L")
            return PageSpec(PageFormat.entries.firstOrNull { it.name == name } ?: PageFormat.A4, raw.endsWith("_L"))
        }
    }
}

internal const val MAX_PAGES = 500

/** One mapping from old page numbers to new ones, shared by the ink and the pictures. As on the tablet. */
internal sealed interface PageEdit {
    /** Null means the page and what is on it go away. */
    fun destination(index: Int): Int?

    /** Null when a notebook of [count] pages cannot be changed this way. */
    fun newCount(count: Int): Int?

    data class Move(val from: Int, val to: Int) : PageEdit {
        override fun destination(index: Int): Int = when {
            index == from -> to
            index in (from + 1)..to -> index - 1
            index in to..<from -> index + 1
            else -> index
        }

        override fun newCount(count: Int) = count.takeIf { from in 0 until count && to in 0 until count && from != to }
    }

    data class Delete(val index: Int) : PageEdit {
        override fun destination(index: Int): Int? = when {
            index == this.index -> null
            index > this.index -> index - 1
            else -> index
        }

        override fun newCount(count: Int) = (count - 1).takeIf { count > 1 && index in 0 until count }
    }

    data class Insert(val index: Int) : PageEdit {
        override fun destination(index: Int): Int = if (index >= this.index) index + 1 else index
        override fun newCount(count: Int) = (count + 1).takeIf { count < MAX_PAGES && index in 0..count }
    }
}
