package com.example.fucknotes.ui.editor

import com.example.fucknotes.ui.editor.tabs.OpenTabs
import org.junit.Assert.assertEquals
import org.junit.Test

class SplitScreenTest {
    @Test
    fun choicesExcludeCurrentAndKeepOpenTabsBeforeShelfNotes() {
        val choices = splitNoteChoices(
            currentNoteId = 2,
            openTabs = listOf(
                OpenTabs.Tab(2, "Current"),
                OpenTabs.Tab(4, "Open reference"),
            ),
            shelfNotes = listOf(
                SplitNoteChoice(4, "Open reference"),
                SplitNoteChoice(5, "Shelf note"),
            ),
        )

        assertEquals(
            listOf(
                SplitNoteChoice(4, "Open reference", isOpen = true),
                SplitNoteChoice(5, "Shelf note", isOpen = false),
            ),
            choices,
        )
    }

    @Test
    fun layoutStacksBelowWideScreenBreakpoint() {
        assertEquals(SplitOrientation.SIDE_BY_SIDE, splitOrientation(720f))
        assertEquals(SplitOrientation.STACKED, splitOrientation(719.9f))
        assertEquals(SplitOrientation.STACKED, splitOrientation(900f, 1250f))
        assertEquals(SplitOrientation.SIDE_BY_SIDE, splitOrientation(1250f, 900f))
    }
}
