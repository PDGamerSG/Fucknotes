package com.example.fucknotes.data.ink

import com.example.fucknotes.data.db.AttachmentEntity
import com.example.fucknotes.data.model.MAX_NOTEBOOK_PAGES

/** One zero-based mapping shared by the page images, the ink column and the viewport. */
sealed class NotebookPageEdit {
    /** Null means this page and its contents are being removed. */
    abstract fun destination(index: Int): Int?

    fun newCount(count: Int): Int {
        require(count in 1..MAX_NOTEBOOK_PAGES)
        return when (this) {
            is Delete -> {
                require(count > 1 && index in 0 until count)
                count - 1
            }
            is Move -> {
                require(from in 0 until count && to in 0 until count && from != to)
                count
            }
            is Insert -> {
                require(count < MAX_NOTEBOOK_PAGES && index in 0..count)
                count + 1
            }
        }
    }

    data class Move(val from: Int, val to: Int) : NotebookPageEdit() {
        override fun destination(index: Int): Int = when {
            index == from -> to
            index > from && index <= to -> index - 1
            index < from && index >= to -> index + 1
            else -> index
        }
    }

    data class Delete(val index: Int) : NotebookPageEdit() {
        override fun destination(index: Int): Int? = when {
            index == this.index -> null
            index > this.index -> index - 1
            else -> index
        }
    }

    data class Insert(val index: Int) : NotebookPageEdit() {
        override fun destination(index: Int): Int = if (index >= this.index) index + 1 else index
    }

    fun remap(image: AttachmentEntity): AttachmentEntity? {
        val old = image.pageIndex ?: return image
        val next = destination(old) ?: return null
        return if (old == next) image else image.copy(pageIndex = next)
    }
}
