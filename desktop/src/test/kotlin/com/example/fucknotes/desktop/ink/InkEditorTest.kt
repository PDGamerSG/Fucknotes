package com.example.fucknotes.desktop.ink

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.IntSize
import com.example.fucknotes.sync.NoteDoc
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image
import org.junit.Assert.*
import org.junit.Test
import java.awt.datatransfer.Clipboard

/** The whole editor, worked with the mouse and the keys. Places on the bar are those of a window 1100 wide. */
class InkEditorTest {
    private fun empty(uid: String = "a", pages: Int = 1) = MemorySession(NoteDoc(uid, type = "NOTEBOOK", pageCount = pages))
    private fun InkStage.stroke(vararg places: Pair<Float, Float>, shift: Boolean = false) = drag(places.map { at(it.first, it.second) }, shift)

    @Test
    fun keysAndButtonsTakeTools() = InkStage(empty()).use { stage ->
        with(stage) {
            for ((key, tool) in listOf(Key.H to InkTool.HIGHLIGHTER, Key.M to InkTool.MARKER, Key.D to InkTool.DASHED, Key.E to InkTool.ERASER,
                Key.L to InkTool.LASSO, Key.S to InkTool.SHAPE, Key.R to InkTool.LASER, Key.G to InkTool.PAN, Key.V to InkTool.LASSO, Key.P to InkTool.PEN)) {
                key(key); assertEquals(tool, ink.choice.tool)
            }
            key(Key.Three); assertEquals(2, ink.choice.pen)
            val width = ink.choice.preset.widthDp
            key(Key.RightBracket); assertEquals(width + 0.5f, ink.choice.preset.widthDp, 0f)
            click(214f, 34f); assertEquals(InkTool.LASSO, ink.choice.tool)
            click(290f, 34f); assertEquals(InkTool.ERASER, ink.choice.tool)
            click(290f, 34f); assertEquals(InkPanel.ERASER, desk.panel)
            click(526f, 34f); assertEquals(3, ink.choice.pen); assertNull(desk.panel)
            click(526f, 34f); assertEquals(InkPanel.PEN, desk.panel)
            settle(6)
            // A press on the page only puts the panel away and begins to write.
            stroke(100f to 500f, 200f to 500f)
            assertNull(desk.panel)
            assertEquals(1, ink.state.strokes.size)
            assertEquals(DefaultPenTray[3].colorArgb, ink.state.strokes[0].colorArgb)
        }
    }

    @Test
    fun writingIsSavedUndoneAndDoneAgain() {
        val session = empty()
        InkStage(session).use { stage ->
            with(stage) {
                stroke(100f to 200f, 200f to 220f, 300f to 200f)
                waitFor { session.note.value.drawingJson.isNotEmpty() }
                key(Key.Z, command = true)
                assertTrue(ink.state.strokes.isEmpty())
                waitFor { session.note.value.drawingJson.isEmpty() }
                key(Key.Z, command = true, shift = true)
                click(688f, 34f)
                assertTrue(ink.state.strokes.isEmpty())
                click(726f, 34f)
                assertEquals(1, ink.state.strokes.size)
                stroke(100f to 300f, 200f to 320f)
            }
        }
        assertEquals("Closing the note saves what was not saved yet", 2, DrawingText.parse(session.note.value.drawingJson)!!.strokes.size)
    }

    @Test
    fun theHandSpaceTheMiddleButtonAndTheWheelMoveThePage() = InkStage(empty(pages = 4)).use { stage ->
        with(stage) {
            val far = listOf(Offset(500f, 600f), Offset(500f, 500f), Offset(500f, 400f))
            val start = ink.camera.origin.y
            val step = 200 / ink.camera.scale
            key(Key.Spacebar, release = false)
            drag(far)
            keyUp(Key.Spacebar)
            assertEquals(start + step, ink.camera.origin.y, 2f)
            drag(far, middle = true)
            assertEquals(start + 2 * step, ink.camera.origin.y, 2f)
            key(Key.G); drag(far); key(Key.P)
            assertEquals(start + 3 * step, ink.camera.origin.y, 2f)
            mouse(PointerEventType.Scroll, 500f, 400f, wheel = Offset(0f, 2f)); frame()
            assertTrue(ink.camera.origin.y > start + 3 * step + 10)
            assertTrue("None of this wrote anything", ink.state.strokes.isEmpty())
            fun zoomIn(notches: Int) = repeat(notches) { mouse(PointerEventType.Scroll, 400f, 300f, wheel = Offset(0f, -1f), command = true) }
            zoomIn(6)
            assertTrue(zoom.value > 2f)
            // From here on the page is wider than the window, so nothing keeps it in the middle.
            val under = ink.camera.toPage(Offset(400f, 300f))
            zoomIn(3)
            assertTrue("The page stays put under the mouse", (ink.camera.toPage(Offset(400f, 300f)) - under).getDistance() < 1f)
            zoom.reset(); frame()
            key(Key.MoveEnd); assertEquals(3, ink.camera.page)
            key(Key.PageUp); assertEquals(2, ink.camera.page)
            key(Key.MoveHome); assertEquals(0, ink.camera.page)
        }
    }

    @Test
    fun escapeAndDelete() = InkStage(empty()).use { stage ->
        with(stage) {
            drag(listOf(at(100f, 200f), at(200f, 200f)), release = false)
            key(Key.Escape)
            mouse(PointerEventType.Release, 400f, 400f)
            assertTrue(ink.state.strokes.isEmpty())
            stroke(100f to 200f, 200f to 200f)
            key(Key.A, command = true)
            assertEquals(1, ink.selection!!.strokes.size)
            key(Key.DirectionDown, shift = true)
            assertEquals(10f, ink.state.strokes[0].dy, 0f)
            key(Key.Escape); assertNull(ink.selection)
            key(Key.Delete); assertEquals(1, ink.state.strokes.size)
            key(Key.A, command = true); key(Key.D, command = true); assertEquals(2, ink.state.strokes.size)
            key(Key.Delete); assertEquals(1, ink.state.strokes.size)
        }
    }

    @Test
    fun strokesAndPicturesAreCopiedToAnotherNote() {
        val board = Clipboard("shared")
        val picture = runBlocking { empty().addPicture(Samples.picture(), "png") }
        val from = MemorySession(Samples.notebook(1, 2).copy(media = listOf(picture.copy(pageIndex = 0, x = 60f, y = 300f, width = 150f, height = 100f))))
        InkStage(from, clipboard = board).use { with(it) { key(Key.A, command = true); key(Key.C, command = true) } }
        val to = empty("b")
        InkStage(to, clipboard = board).use {
            with(it) {
                key(Key.V, command = true)
                waitFor { ink.state.strokes.isNotEmpty() }
                assertEquals(DrawingText.parse(from.note.value.drawingJson)!!.strokes.size, ink.state.strokes.size)
                assertEquals(picture.sha256, ink.state.pictures.single().sha256)
                assertEquals(150f, ink.state.pictures.single().width, 0.01f)
            }
        }
    }

    @Test
    fun aPictureIsAddedTurnedAndCropped() {
        val session = empty()
        InkStage(session, scale = 1.5f).use {
            with(it) {
                desk.insertDropped(listOf(Samples.picture(900, 600)), Offset(300f, 400f))
                waitFor { ink.state.pictures.size == 1 }
                val first = ink.state.pictures.single()
                assertEquals(1.5f, first.width / first.height, 0.01f)
                assertEquals(300f, first.x + first.width / 2, 1f)
                assertEquals(400f, first.y + first.height / 2, 1f)
                desk.turnPicture()
                waitFor { ink.state.pictures.single().sha256 != first.sha256 }
                val turned = ink.state.pictures.single()
                assertEquals(first.width, turned.height, 1f)
                assertEquals(IntSize(600, 900), Image.makeFromEncoded(session.pictures.getValue(turned.sha256)).let { image -> IntSize(image.width, image.height) })
                ink.startCrop()
                val corner = at(turned.x, turned.y)
                val middle = at(turned.x + turned.width / 2, turned.y + turned.height / 2)
                drag(listOf(corner, (corner + middle) / 2f, middle))
                assertEquals(0.5f, ink.crop!!.left, 0.02f)
                key(Key.Enter)
                waitFor { ink.state.pictures.single().sha256 != turned.sha256 }
                val cropped = ink.state.pictures.single()
                assertEquals(turned.x + turned.width / 2, cropped.x, 3f)
                assertEquals(turned.height / 2, cropped.height, 3f)
                assertEquals(300f, Image.makeFromEncoded(session.pictures.getValue(cropped.sha256)).width.toFloat(), 8f)
                repeat(3) { key(Key.Z, command = true) }
                assertTrue(ink.state.pictures.isEmpty())
            }
        }
    }

    @Test
    fun pagesAreAddedMovedAndGoneTo() = InkStage(MemorySession(Samples.notebook(6, 4))).use { stage ->
        with(stage) {
            fun colours() = ink.state.strokes.groupBy { ink.state.sheet.pageAt(it.bounds!!.center.y) }.mapValues { it.value.size }
            click(886f, 34f)
            assertEquals(7, ink.state.pageCount)
            assertEquals("The new page follows the one in sight", 1, ink.camera.page)
            assertNull(colours()[1])
            key(Key.Z, command = true)
            val before = colours()
            click(848f, 34f)
            assertEquals(InkPanel.PAGES, desk.panel)
            settle(12)
            // The first page is let go behind the third.
            drag(listOf(Offset(100f, 180f), Offset(140f, 185f), Offset(400f, 200f), Offset(530f, 200f)))
            val after = colours()
            assertEquals(before[0], after[2]); assertEquals(before[1], after[0]); assertEquals(before[2], after[1]); assertEquals(before[3], after[3])
            key(Key.Escape); assertNull(desk.panel)
            settle(8)
            click(550f, 771f)
            assertEquals(InkPanel.GO_TO, desk.panel)
            settle(4)
            key(Key.P)
            assertEquals("Typing a page number takes no tools", InkPanel.GO_TO, desk.panel)
            key(Key.Escape); assertNull(desk.panel)
        }
    }

    @Test
    fun inkOfALaterVersionIsLeftAlone() {
        val session = MemorySession(NoteDoc("a", type = "NOTEBOOK", drawingJson = "{\"strokes\":7}"))
        InkStage(session, opens = false).use { stage ->
            stage.settle(30)
            assertFalse(stage.ready())
            stage.drag(listOf(Offset(300f, 300f), Offset(500f, 300f)))
        }
        assertEquals(0, session.edits)
    }
}
