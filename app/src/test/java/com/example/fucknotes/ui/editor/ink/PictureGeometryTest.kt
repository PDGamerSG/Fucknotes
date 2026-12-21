package com.example.fucknotes.ui.editor.ink

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.example.fucknotes.data.db.AttachmentEntity
import com.example.fucknotes.data.ink.PageSpec
import com.example.fucknotes.data.model.AttachmentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureGeometryTest {
    private val spec = PageSpec(customWidth = 600f, customHeight = 800f)
    private val sheet = Sheet(spec, notebook = true, pageCount = 2)
    private val canvas = Sheet(spec, notebook = false, pageCount = 1)
    private val page = Rect(0f, 0f, 600f, 800f)
    private val start = Rect(100f, 100f, 300f, 200f)

    private fun image(id: Long, x: Float, y: Float, w: Float, h: Float, page: Int = 0) = AttachmentEntity(
        id = id, noteId = 1, path = "p", type = AttachmentType.IMAGE, createdAt = id,
        pageIndex = page, pageX = x, pageY = y, pageWidth = w, pageHeight = h)

    private fun assertRect(expected: Rect, actual: Rect) {
        assertEquals(expected.left, actual.left, 0.01f); assertEquals(expected.top, actual.top, 0.01f)
        assertEquals(expected.right, actual.right, 0.01f); assertEquals(expected.bottom, actual.bottom, 0.01f)
    }

    @Test fun cornerKeepsTheShapeAndTheOppositeCorner() {
        assertRect(Rect(100f, 100f, 500f, 300f), PictureGeometry.resize(start, Grip.BOTTOM_RIGHT, 200f, 100f, page))
        val smaller = PictureGeometry.resize(start, Grip.TOP_LEFT, 100f, 50f, page)
        assertRect(Rect(200f, 150f, 300f, 200f), smaller)
    }

    @Test fun resizeStopsAtThePageEdgeAndAtTheSmallestSize() {
        val large = PictureGeometry.resize(start, Grip.BOTTOM_RIGHT, 5000f, 5000f, page)
        assertRect(Rect(100f, 100f, 600f, 350f), large)
        val small = PictureGeometry.resize(start, Grip.BOTTOM_RIGHT, -5000f, -5000f, page)
        assertEquals(PictureGeometry.MIN_SIDE, small.height, 0.01f)
        assertEquals(2f, small.width / small.height, 0.01f)
    }

    @Test fun sideStretchesOneWayOnly() {
        assertRect(Rect(100f, 100f, 350f, 200f), PictureGeometry.resize(start, Grip.RIGHT, 50f, 70f, page))
        assertRect(Rect(100f, 0f, 300f, 200f), PictureGeometry.resize(start, Grip.TOP, 0f, -900f, page))
        assertRect(Rect(284f, 100f, 300f, 200f), PictureGeometry.resize(start, Grip.LEFT, 900f, 0f, page))
    }

    @Test fun aPictureBelongsToThePageUnderItsMiddle() {
        val moved = PictureGeometry.laidOn(image(1, 100f, 100f, 200f, 100f), Rect(500f, 790f, 700f, 890f), sheet)
        assertEquals(1, moved.pageIndex)
        assertEquals(400f, moved.pageX, 0.01f)
        assertEquals(0f, moved.pageY, 0.01f)
        val past = PictureGeometry.laidOn(moved, Rect(0f, 5000f, 200f, 5100f), sheet)
        assertEquals(1, past.pageIndex)
        assertEquals(700f, past.pageY, 0.01f)
        val free = PictureGeometry.laidOn(image(1, 0f, 0f, 200f, 100f), Rect(-900f, 5000f, -700f, 5100f), canvas)
        assertEquals(0, free.pageIndex)
        assertEquals(-900f, free.pageX, 0.01f)
        assertEquals(5000f, free.pageY, 0.01f)
    }

    @Test fun fitTurnAndCrop() {
        assertRect(Rect(0f, 0f, 600f, 300f), PictureGeometry.fitted(start, sheet))
        assertRect(Rect(150f, 50f, 250f, 250f), PictureGeometry.turned(start, sheet))
        // Full width lying down is too tall for nothing here, but a tall one has to shrink to turn.
        val tall = PictureGeometry.turned(Rect(100f, 0f, 500f, 800f), sheet)
        assertEquals(600f, tall.width, 0.01f)
        assertEquals(300f, tall.height, 0.01f)
        assertRect(Rect(150f, 120f, 200f, 200f), PictureGeometry.cropped(start, Rect(0.25f, 0.2f, 0.5f, 1f)))
    }

    @Test fun landsWithRoomAroundItAndIsNeverEnlarged() {
        val photo = PictureGeometry.landing(4000, 3000, Offset(300f, 400f), page, sheet)
        assertEquals(360f, photo.width, 0.01f)
        assertEquals(270f, photo.height, 0.01f)
        assertEquals(Offset(300f, 400f), photo.center)
        val onAWideScreen = PictureGeometry.landing(3000, 4000, Offset(300f, 400f), page, sheet, Rect(0f, 250f, 600f, 550f))
        assertEquals(150f, onAWideScreen.height, 0.01f)
        val icon = PictureGeometry.landing(48, 48, Offset(300f, 2f), page, sheet)
        assertRect(Rect(276f, 0f, 324f, 48f), icon)
    }

    @Test fun picksTheTopPictureButNeverAPageBackground() {
        val pdf = image(1, 0f, 0f, 600f, 800f)
        val under = image(2, 100f, 100f, 200f, 200f)
        val over = image(3, 200f, 200f, 200f, 200f)
        val all = listOf(pdf, under, over)
        assertEquals(3L, PictureGeometry.pick(all, Offset(250f, 250f), sheet)?.id)
        assertEquals(2L, PictureGeometry.pick(all, Offset(120f, 120f), sheet)?.id)
        assertNull(PictureGeometry.pick(all, Offset(500f, 700f), sheet))
    }

    @Test fun handlesReachOutsideAndGiveWayInsideASmallPicture() {
        val large = Rect(100f, 100f, 500f, 400f)
        assertEquals(Grip.TOP_LEFT, PictureGeometry.gripAt(Offset(85f, 90f), large, 24f, 84f))
        assertEquals(Grip.RIGHT, PictureGeometry.gripAt(Offset(505f, 250f), large, 24f, 84f))
        assertEquals(Grip.MOVE, PictureGeometry.gripAt(Offset(300f, 250f), large, 24f, 84f))
        assertNull(PictureGeometry.gripAt(Offset(600f, 250f), large, 24f, 84f))
        val small = Rect(100f, 100f, 130f, 130f)
        assertEquals(Grip.MOVE, PictureGeometry.gripAt(small.center, small, 24f, 84f))
        assertTrue(PictureGeometry.grips(small, 84f).all { it.corner })
    }

    @Test fun pinchGrowsAboutTheFingersWithinThePage() {
        assertRect(Rect(0f, 50f, 400f, 250f), PictureGeometry.pinch(start, 2f, start.center, Offset.Zero, sheet))
        assertEquals(600f, PictureGeometry.pinch(start, 50f, start.center, Offset.Zero, sheet).width, 0.01f)
    }
}
