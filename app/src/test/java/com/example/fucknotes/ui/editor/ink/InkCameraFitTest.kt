package com.example.fucknotes.ui.editor.ink

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Test

class InkCameraFitTest {
    private fun InkCamera.window(width: Float, height: Float) = configure(500f, width, height, columnHeightDp = 7000f)

    @Test fun aPageThatFilledItsWindowFillsTheSplitPane() {
        val camera = InkCamera(1f)
        camera.window(1000f, 1500f)
        assertEquals(2f, camera.zoom, 0f)
        camera.panBy(Offset(0f, -4000f))
        val centre = camera.position()!!.centreY
        camera.window(500f, 1500f)
        assertEquals(1f, camera.zoom, 0f)
        assertEquals(centre, camera.position()!!.centreY, 0.1f)
        camera.window(1000f, 1500f)
        assertEquals(2f, camera.zoom, 0f)
    }

    @Test fun aZoomTheReaderChoseIsKept() {
        val camera = InkCamera(1f)
        camera.window(1000f, 1500f)
        camera.transformBy(1.5f, Offset(500f, 750f), Offset.Zero)
        camera.window(500f, 1500f)
        assertEquals(3f, camera.zoom, 0f)
    }

    @Test fun theFirstPageGivesUnderAPullAndComesStraightBack() {
        val camera = InkCamera(1f)
        camera.window(1000f, 1500f)
        camera.dragBy(Offset(0f, 200f))
        val pulled = camera.panY
        org.junit.Assert.assertTrue("gives, but less than the finger moved: $pulled", pulled > 10f && pulled < 150f)
        camera.dragBy(Offset(0f, -200f))
        assertEquals(0f, camera.panY, 0.01f)
        camera.dragBy(Offset(0f, -300f))
        assertEquals("and then scrolls as usual", -300f, camera.panY, 0.01f)
        assertEquals(false, camera.pulled)
    }

    @Test fun aNoteReopensWithThePageTopBelowTheBars() {
        fun reopen(panY: Float): InkCamera {
            val left = InkCamera(1f)
            left.configure(500f, 1000f, 1500f, columnHeightDp = 7000f, topInsetPx = 80f, pageStrideDp = 700f)
            left.panBy(Offset(0f, panY - left.panY))
            return InkCamera(1f).apply {
                restore(left.position()!!)
                configure(500f, 1000f, 1500f, columnHeightDp = 7000f, topInsetPx = 80f, pageStrideDp = 700f)
            }
        }
        assertEquals("first lines hidden behind the bars", 80f, reopen(10f).panY, 0.1f)
        assertEquals("the same on the third page", 80f - 2 * 1400f, reopen(-2 * 1400f - 30f).panY, 0.1f)
        assertEquals("left in the middle of a page, it comes back there", -900f, reopen(-900f).panY, 0.1f)
        val open = reopen(10f)
        open.dragBy(Offset(0f, -120f))
        assertEquals("and scrolling still goes under the bars", -40f, open.panY, 0.1f)
    }
}
