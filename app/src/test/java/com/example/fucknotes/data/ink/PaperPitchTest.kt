package com.example.fucknotes.data.ink

import com.example.fucknotes.data.model.PaperStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PaperPitchTest {
    @Test fun dotsStandFourteenAcrossAnA4SheetWithEqualMargins() {
        val pitch = paperPitch(PaperStyle.DOTTED, DEFAULT_RULE_SPACING_DP, 595f)
        assertEquals(14f, 595f / pitch, 0.001f)
        val start = paperStart(PaperStyle.DOTTED, pitch)
        assertEquals("the last dot is as far from its edge as the first", start, 595f - (start + 13 * pitch), 0.01f)
    }

    @Test fun everyPageSizeGetsAboutTheSameDots() {
        for (width in listOf(420f, 550f, 595f, 612f, 842f, 960f)) {
            assertEquals(42.5f, paperPitch(PaperStyle.DOTTED, DEFAULT_RULE_SPACING_DP, width), 2.5f)
        }
    }

    @Test fun rulesKeepTheSpacingTheyWereGiven() {
        assertEquals(24f, paperPitch(PaperStyle.LINED, 24f, 595f), 0f)
        assertEquals(24f, paperStart(PaperStyle.GRID, 24f), 0f)
    }

    @Test fun zoomingOutThinsTheDotsInsteadOfCrowdingThem() {
        for (px in listOf(1f, 5f, 9f, 17f, 40f)) assertTrue(dotStride(PaperStyle.DOTTED, px) >= 18f)
        assertEquals(40f, dotStride(PaperStyle.DOTTED, 40f), 0f)
    }
}
