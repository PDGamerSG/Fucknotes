@file:OptIn(ExperimentalTestApi::class)

package com.example.fucknotes.desktop.document

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.example.fucknotes.desktop.DesktopTheme
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.edit.DocPosition
import com.example.fucknotes.document.edit.DocSelection
import com.example.fucknotes.document.edit.selectBlock
import com.example.fucknotes.document.ui.DocumentEditor
import com.example.fucknotes.document.ui.PageRequest
import com.example.fucknotes.document.ui.engine.Editing
import com.example.fucknotes.document.ui.rememberDocumentController
import java.io.File
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The toolbar and the page together, as the apps show them. With DOCUMENT_SCREENS=1 it leaves pictures in `desktop/build/document-editor`. */
class WholeEditorTest {
    private fun Desk.press(name: String) = ui.onAllNodes(hasContentDescription(name)).onFirst().performClick().also { rest() }
    /** The last of that name: a form lies over the toolbar, which has an Insert too. */
    private fun Desk.pressText(name: String) = ui.onAllNodes(hasText(name) and hasClickAction()).onLast().performClick().also { rest() }
    private fun Desk.field(name: String) = ui.onNode(hasContentDescription(name) and hasSetTextAction())
    private fun Desk.select(block: String, from: Int, to: Int) { ui.runOnIdle { editing.select(DocSelection(DocPosition(block, from), DocPosition(block, to))); editing.focusPage() }; rest() }

    private fun Desk.shot(name: String) {
        rest()
        if (System.getenv("DOCUMENT_SCREENS") == null) return
        val file = File("build/document-editor/$name.png").apply { parentFile.mkdirs() }
        Image.makeFromBitmap(ui.onAllNodes(isRoot()).onFirst().captureToImage().asSkiaBitmap()).use { file.writeBytes(checkNotNull(it.encodeToData(EncodedImageFormat.PNG)).bytes) }
    }

    private fun editor(document: RichDocument, width: Int = 1300, height: Int = 850, night: Boolean = false, test: Desk.() -> Unit) = runDesktopComposeUiTest(width, height) {
        var editing: Editing? = null
        val host = TestHost()
        val reported = ArrayList<RichDocument>()
        setContent {
            DesktopTheme(night) {
                val controller = rememberDocumentController(document, host) { reported += it }
                editing = controller as Editing
                DocumentEditor(controller, host, Modifier.fillMaxSize(), night)
            }
        }
        waitUntil("laid out", 60_000) { editing?.layout?.complete == true }
        runOnIdle { editing!!.focusPage() }
        Desk(this, editing!!, host, reported).apply { rest() }.test()
    }

    /** The point of a toolbar: press Bold in the middle of typing, and go on typing. */
    @Test fun aButtonKeepsTheSelectionAndTheKeyboard() = editor(words("some plain words")) {
        select("b0", 5, 10)
        press("Bold"); press("Italic")
        assertEquals("plain", editing.selection.text)
        val span = (document.blocks[0] as Paragraph).spans.single()
        assertEquals(listOf(5, 10, true, true), listOf(span.start, span.end, span.format.bold, span.format.italic))
        type("new")
        assertEquals(listOf("some new words"), texts)
        press("Undo"); press("Undo")
        type("!")
        assertTrue(texts.toString(), "!" in texts.single())
    }

    @Test fun findingAndReplacing() = editor(words("tide one", "tide two", "last tide")) {
        press(Key.H, control = true)
        ui.onNode(hasSetTextAction() and isFocused()).performTextInput("tide")
        rest()
        assertEquals(3, editing.find.matches)
        shot("find")
        field("Replace with").performTextInput("wave")
        pressText("All")
        assertEquals(listOf("wave one", "wave two", "last wave"), texts)
        press(Key.Escape)
    }

    @Test fun formsReachThePage() = editor(words("read the table")) {
        select("b0", 9, 14)
        press(Key.K, main = true)
        assertEquals("the form took the selection", "table", editing.selection.text)
        shot("link")
        field("Web address, e-mail or heading").performTextInput("example.com/tides")
        pressText("Add link")
        assertEquals(listOf("read the table"), texts)
        assertEquals("https://example.com/tides", (document.blocks[0] as Paragraph).spans.single().format.link)

        press(Key.MoveEnd)
        type(" ")
        ui.runOnIdle { editing.ask(PageRequest.Equation(null)) }
        rest()
        field("LaTeX source").performTextInput("\\sum_{i=1}^{n} \\frac{x_i}{\\sqrt{2}}")
        shot("equation")
        pressText("Insert")
        val equation = (document.blocks[0] as Paragraph).spans.single { it.format.equation != null }
        assertEquals("\\sum_{i=1}^{n} \\frac{x_i}{\\sqrt{2}}", equation.format.equation)

        click(at("b0", equation.start, dx = 12f), times = 2)
        field("LaTeX source").performTextReplacement("x^2")
        pressText("Change")
        assertEquals("x^2", (document.blocks[0] as Paragraph).spans.single { it.format.equation != null }.format.equation)
        type("z")
        assertTrue(texts.single(), texts.single().endsWith("z"))
    }

    @Test fun tablesAndPicturesBringTheirTools() = editor(richSample()) {
        val table = document.blocks.first { it is TableBlock } as TableBlock
        val rows = table.rows.size
        ui.runOnIdle { editing.select(DocSelection(DocPosition(table.rows[1].cells[0].blocks[0].id, 0))); editing.focusPage() }
        rest()
        pressText("Table"); press("Row below")
        assertEquals(rows + 1, (document.blocks.first { it.id == table.id } as TableBlock).rows.size)
        assertNotNull(editing.selection.table)
        shot("table")
        val picture = document.blocks.first { it is ImageBlock }
        ui.runOnIdle { editing.select(editing.state.selectBlock(picture)); editing.focusPage() }
        rest(); shot("picture")
        assertEquals(picture.id, editing.selection.image?.id)
        press("Zoom in"); assertTrue(editing.zoom > 1f)
        shot("zoomed")
    }

    @Test fun picturesOfEveryWidth() {
        if (System.getenv("DOCUMENT_SCREENS") == null) return
        for ((width, night) in listOf(1500 to false, 1300 to true, 800 to false, 412 to true)) editor(richSample(), width, night = night) { shot("open-$width") }
    }
}
