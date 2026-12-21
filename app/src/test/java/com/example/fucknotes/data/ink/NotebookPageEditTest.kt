package com.example.fucknotes.data.ink

import com.example.fucknotes.data.db.AttachmentEntity
import com.example.fucknotes.data.model.AttachmentType
import com.example.fucknotes.data.model.MAX_NOTEBOOK_PAGES
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class NotebookPageEditTest {
    @Test fun moveUsesTheFinalPositionInEitherDirection() {
        for (count in 2..12) for (from in 0 until count) for (to in 0 until count) {
            if (from == to) continue
            val edit = NotebookPageEdit.Move(from, to)
            val expected = (0 until count).toMutableList()
            expected.add(to, expected.removeAt(from))
            assertEquals(count, edit.newCount(count))
            assertEquals(expected, (0 until count).sortedBy(edit::destination))
        }
    }

    @Test fun deleteRemovesEveryLayerOfOnePageAndKeepsUnplacedMedia() {
        val edit = NotebookPageEdit.Delete(1)
        val layers = listOf(0, 1, 1, 2, null).mapIndexed { i, page ->
            AttachmentEntity(i + 1L, 7, "/$i", AttachmentType.IMAGE, pageIndex = page, pageX = 15f)
        }
        val kept = layers.mapNotNull(edit::remap)
        assertEquals(2, edit.newCount(3))
        assertSame(layers.first(), kept.first())
        assertEquals(layers[3].copy(pageIndex = 1), kept[1])
        assertSame(layers.last(), kept.last())
        assertEquals(3, kept.size)
    }

    @Test fun rejectStaleIndicesAndKeepTheNotebookWithinItsLimits() {
        assertThrows(IllegalArgumentException::class.java) { NotebookPageEdit.Delete(0).newCount(1) }
        assertThrows(IllegalArgumentException::class.java) { NotebookPageEdit.Delete(3).newCount(3) }
        assertThrows(IllegalArgumentException::class.java) { NotebookPageEdit.Move(-1, 0).newCount(2) }
        assertThrows(IllegalArgumentException::class.java) { NotebookPageEdit.Move(0, 2).newCount(2) }
        assertThrows(IllegalArgumentException::class.java) { NotebookPageEdit.Insert(0).newCount(MAX_NOTEBOOK_PAGES) }
    }
}
