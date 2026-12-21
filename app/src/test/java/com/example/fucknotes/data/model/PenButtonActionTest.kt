package com.example.fucknotes.data.model

import org.junit.Assert.assertEquals
import org.junit.Test

class PenButtonActionTest {
    @Test fun cyclesOnlyWithinTheActiveBrushFamily() {
        val pens = listOf(
            PenPreset(InkTool.PEN, 1, 2f),
            PenPreset(InkTool.PEN, 2, 2f),
            PenPreset(InkTool.HIGHLIGHTER, 3, 18f),
            PenPreset(InkTool.PEN, 4, 2f),
        )

        assertEquals(1, nextPenColorIndex(pens, 0))
        assertEquals(0, nextPenColorIndex(pens, 3))
        assertEquals(2, nextPenColorIndex(pens, 2))
    }

    @Test fun skipsPensPutAway() {
        val pens = List(3) { PenPreset(InkTool.PEN, it, 2f) }
        assertEquals(2, nextPenColorIndex(pens, 0) { it != 1 })
        assertEquals(0, nextPenColorIndex(pens, 0) { false })
    }
}
