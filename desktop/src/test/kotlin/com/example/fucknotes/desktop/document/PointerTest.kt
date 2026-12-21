package com.example.fucknotes.desktop.document

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.rightClick
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.ListItem
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.Span
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.TableCell
import com.example.fucknotes.document.TableRow
import com.example.fucknotes.document.edit.DocPosition
import com.example.fucknotes.document.edit.length
import com.example.fucknotes.document.ui.SelectionInfo
import com.example.fucknotes.document.ui.engine.Grip
import com.example.fucknotes.document.ui.engine.box
import com.example.fucknotes.document.ui.engine.pictureFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mouse and finger on the page. */
class PointerTest {
    private val picture = ImageBlock("img", "coast", "png", 200f, 130f)

    @Test fun clickDoubleClickTripleClickAndDrag() = desk(words("one two three", "four five")) {
        click(at("b0", 5)); assertEquals(DocPosition("b0", 5), caret)
        click(at("b0", 5), 2); assertEquals("two", editing.selection.text)
        click(at("b0", 5), 3); assertEquals("one two three", editing.selection.text)
        val from = at("b0", 4); val to = at("b1", 4)
        page.performMouseInput { moveTo(from); press(); moveTo(to); release() }
        rest()
        assertEquals("two three\nfour", editing.selection.text)
        val shifted = at("b0", 7)
        page.performMouseInput { moveTo(shifted) }
        page.performKeyInput { keyDown(Key.ShiftLeft) }
        click(shifted)
        page.performKeyInput { keyUp(Key.ShiftLeft) }
        assertEquals("two", editing.selection.text)
    }

    @Test fun checkboxesAndLinks() = desk(RichDocument(blocks = listOf(Paragraph("c", "task", format = ParagraphFormat(list = ListItem(ListKind.CHECK, listId = "l"))),
        Paragraph("l", "open me", listOf(Span(0, 7, CharFormat(link = "https://example.com"))))))) {
        click(at("c", 0, dx = -14f * editing.view.scale))
        assertTrue((document.blocks[0] as Paragraph).format.list!!.checked)
        page.performKeyInput { keyDown(Key.MetaLeft) }
        click(at("l", 3))
        page.performKeyInput { keyUp(Key.MetaLeft) }
        assertEquals(listOf("https://example.com"), host.opened)
    }

    @Test fun aPictureIsPulledTurnedMovedAndDeleted() = desk(RichDocument(blocks = listOf(Paragraph("a", "above"), picture, Paragraph("z", "below")))) {
        val (page, placed) = editing.geometry!!.placedObject("img")!!
        val box = editing.geometry!!.box(placed)
        click(editing.view.toScreen(page, box.center.x, box.center.y))
        assertEquals("img", editing.selection.image?.id)
        fun pull(grip: Grip, by: Offset) {
            val from = editing.pictureFrame()!!.place(grip)
            this.page.performMouseInput { moveTo(from); press(); moveTo(from + by / 2f); moveTo(from + by); release() }
            rest()
        }
        val scale = editing.view.scale
        pull(Grip.BOTTOM_RIGHT, Offset(100f * scale, 65f * scale))
        val larger = document.blocks[1] as ImageBlock
        assertEquals(1.5f, larger.width / 200f, 0.02f)
        assertEquals(200f / 130f, larger.width / larger.height, 0.01f)
        pull(Grip.RIGHT, Offset(-50f * scale, 0f))
        assertEquals(250f, (document.blocks[1] as ImageBlock).width, 3f)
        val frame = editing.pictureFrame()!!
        val turn = frame.place(Grip.ROTATE)
        this.page.performMouseInput { moveTo(turn); press(); moveTo(frame.center + Offset(300f, 0f)); release() }
        rest()
        assertEquals(90f, (document.blocks[1] as ImageBlock).rotation, 0.5f)
        val middle = editing.pictureFrame()!!.center
        val below = at("z", 2) + Offset(0f, 6f)
        this.page.performMouseInput { moveTo(middle); press(); moveTo(middle + Offset(0f, 40f)); moveTo(below); release() }
        rest()
        assertEquals(listOf("a", "z", "img"), document.blocks.take(3).map { it.id })
        press(Key.Backspace)
        assertTrue(document.blocks.none { it is ImageBlock })
    }

    @Test fun columnBordersMove() = desk(RichDocument(blocks = listOf(TableBlock("t", listOf(150f, 150f), List(2) { r -> TableRow(List(2) { TableCell(blocks = listOf(Paragraph("c$r$it", "x"))) }) }), Paragraph("z")))) {
        val y = at("c00", 0).y
        val left = editing.geometry!!.placedObject("t")?.let { editing.geometry!!.box(it.second).left } ?: document.setup.marginLeft
        val x = editing.view.toScreen(0, left + 150f, 0f).x
        page.performMouseInput { moveTo(Offset(x, y)); press(); moveTo(Offset(x + 20f, y)); moveTo(Offset(x + 40f * editing.view.scale, y)); release() }
        ui.waitForIdle()
        assertEquals(190f, (document.blocks[0] as TableBlock).columns[0], 2f)
    }

    @Test fun theHeaderOpensWithADoubleClickAndEscapeLeaves() = desk(words("body")) {
        click(editing.view.toScreen(0, 200f, 40f), 2)
        assertEquals(SelectionInfo.Area.HEADER, editing.selection.area)
        type("On top")
        assertEquals("On top", document.header.single().text)
        press(Key.Escape)
        assertEquals(SelectionInfo.Area.BODY, editing.selection.area)
        type("x")
        assertEquals("xbody", texts.single())
    }

    /** Pages larger and smaller than the window, scrolled and zoomed: what is drawn is where the mouse looks for it. */
    @Test fun wordsAreDrawnWhereTheyAreFound() {
        val red = 0xFFFF0000.toInt()
        for (width in listOf(420, 1100)) desk(RichDocument(blocks = List(60) { Paragraph("b$it", "mmmmmmmmmm", listOf(Span(4, 6, CharFormat(highlight = red)))) }), width = width) {
            fun look(row: String) {
                val at = at(row, 5)
                val pixels = page.captureToImage().toPixelMap()
                assertEquals("$row at $at", Color.Red, pixels[at.x.toInt() - 1, (at.y - 5f * editing.view.scale).toInt()])
            }
            look("b2")
            editing.goTo("b50"); rest(); look("b51")
            editing.setZoom(editing.zoom * 1.7f); editing.goTo("b51"); rest(); look("b51")
        }
    }

    @Test fun rightButtonOpensTheMenu() = desk(words("one two")) {
        val at = at("b0", 5)
        click(at, 2)
        page.performMouseInput { rightClick(at) }
        ui.onNodeWithText("Cut").performClick()
        ui.waitForIdle()
        assertEquals("one ", texts.single())
        assertEquals("two", host.clipboard?.text)
    }

    @Test fun fingers() = desk(longDocument(4000), width = 420, height = 800) {
        val first = document.blocks[1].id
        val word = at(first, 8)
        page.performTouchInput { down(word); advanceEventTime(700); move(); up() }
        ui.waitForIdle()
        assertFalse(editing.selection.collapsed)
        ui.onNodeWithText("Copy").assertExists()
        val text = editing.selection.text
        // The end handle takes the selection further by itself.
        val handle = editing.view.toScreen(0, 0f, 0f).let { editing.geometry!!.caret(caret, 0)!!.let { c -> editing.view.toScreen(c.page, c.x, c.bottom) } } + Offset(0f, 10f)
        page.performTouchInput { down(handle); moveTo(handle + Offset(0f, 30f)); moveTo(handle + Offset(0f, 60f)); up() }
        ui.waitForIdle()
        assertTrue(editing.selection.text.length > text.length && editing.selection.text.startsWith(text))
        val before = editing.view.scrollY
        page.performTouchInput { down(Offset(200f, 700f)); for (i in 1..10) { advanceEventTime(16); moveTo(Offset(200f, 700f - i * 40f)) }; up() }
        ui.waitForIdle()
        assertTrue("flings on after the finger is up", editing.view.scrollY - before > 420f)
        val zoom = editing.zoom
        page.performTouchInput {
            down(1, Offset(150f, 400f)); down(2, Offset(250f, 400f))
            for (i in 1..10) { updatePointerTo(1, Offset(150f - i * 5f, 400f)); updatePointerTo(2, Offset(250f + i * 5f, 400f)); move() }
            up(1); up(2)
        }
        ui.waitForIdle()
        assertEquals(zoom * 2f, editing.zoom, zoom * 0.1f)
    }
}
