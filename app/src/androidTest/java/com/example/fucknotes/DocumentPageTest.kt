package com.example.fucknotes

import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.font.FontFamily
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fucknotes.document.Align
import com.example.fucknotes.document.Block
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.ImageWrap
import com.example.fucknotes.document.ListItem
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.Script
import com.example.fucknotes.document.Span
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.TableCell
import com.example.fucknotes.document.TableRow
import com.example.fucknotes.document.edit.DocPosition
import com.example.fucknotes.document.edit.DocSelection
import com.example.fucknotes.document.ui.ClipboardContent
import com.example.fucknotes.document.ui.DocumentCommand
import com.example.fucknotes.document.ui.DocumentFonts
import com.example.fucknotes.document.ui.DocumentHost
import com.example.fucknotes.document.ui.DocumentPage
import com.example.fucknotes.document.ui.engine.DESK_TAG
import com.example.fucknotes.document.ui.engine.Editing
import com.example.fucknotes.document.ui.rememberDocumentController
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The document page as Android draws it and as a touch keyboard writes on it. */
class DocumentPageTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var editing: Editing
    private val page get() = rule.onNodeWithTag(DESK_TAG)

    private object Host : DocumentHost {
        override suspend fun loadImage(sha256: String, extension: String, maxPixels: Int): ImageBitmap =
            Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF5E7F9B.toInt()) }.asImageBitmap()
        override fun pickImages(onPicked: (DocumentCommand.InsertImage) -> Unit) = Unit
        override val takePhoto: ((onTaken: (DocumentCommand.InsertImage) -> Unit) -> Unit)? = null
        override fun openLink(address: String) = Unit
        override suspend fun readClipboard(): ClipboardContent? = null
        override suspend fun writeClipboard(content: ClipboardContent) = Unit
        override val fonts = object : DocumentFonts {
            override val families = listOf("Arimo", "Tinos")
            override fun family(name: String): FontFamily = if (name == "Tinos") FontFamily.Serif else FontFamily.SansSerif
        }
        override val isMac = false
        override val title = "Sample"
        override val author = "Test"
    }

    private fun open(document: RichDocument) {
        rule.setContent { MaterialTheme { DocumentPage(rememberDocumentController(document, Host).also { editing = it as Editing }, Host, Modifier.fillMaxSize()) } }
        rule.waitUntil(120_000) { editing.layout?.complete == true }
        rule.waitForIdle()
    }

    private fun shot(name: String) {
        val folder = InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null)
        File(folder, "$name.png").outputStream().use { page.captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun at(block: String, offset: Int): Offset = editing.geometry!!.caret(DocPosition(block, offset), 0)!!.let { editing.view.toScreen(it.page, it.x, (it.top + it.bottom) / 2) }

    /** What a keyboard gets from the app: a connection to the field that has the focus. It is there a moment after the focus is. */
    private fun keyboard(use: InputConnection.() -> Unit) {
        fun focused(view: View): View? = if (view.isFocused) view else (view as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { focused(g.getChildAt(it)) } }
        var connection: InputConnection? = null
        rule.waitUntil(20_000) {
            rule.runOnUiThread<Boolean> {
                connection = focused(rule.activity.window.decorView)?.onCreateInputConnection(EditorInfo())
                connection != null
            }
        }
        rule.runOnUiThread { connection!!.use() }
        rule.waitForIdle()
    }

    private val prose = "The harbour gate opens at half past six, before the morning tide has turned. Start at the painted gauge and record the water level, then photograph the same reach from both banks and keep the tide line in the frame. "

    @Test fun itLooksLikeTheSamePage() {
        val formula = "\uFFFC"
        open(RichDocument(blocks = listOf(
            Paragraph("t", "Tide study", format = ParagraphFormat("Title")), Paragraph(text = "Readings", format = ParagraphFormat("Heading 1")),
            Paragraph("p", prose + prose, listOf(Span(4, 16, CharFormat(bold = true)), Span(20, 40, CharFormat(highlight = 0xFFFFF200.toInt())), Span(77, 90, CharFormat(size = 20f, color = 0xFFC0392B.toInt()))), ParagraphFormat(align = Align.JUSTIFY)),
            Paragraph(text = "one", format = ParagraphFormat(list = ListItem(ListKind.NUMBER, listId = "n"))), Paragraph(text = "two", format = ParagraphFormat(list = ListItem(ListKind.NUMBER, listId = "n"))),
            Paragraph(text = "done", format = ParagraphFormat(list = ListItem(ListKind.CHECK, listId = "c", checked = true))),
            Paragraph(text = "The mean is $formula and H2O", spans = listOf(Span(12, 13, CharFormat(equation = "\\sqrt{\\frac{1}{n}\\sum_{k=1}^n x_k^2}")), Span(19, 20, CharFormat(script = Script.SUB)))),
            TableBlock("tb", listOf(150f, 150f, 151f), List(3) { r -> TableRow(List(3) { TableCell(blocks = listOf(Paragraph(text = "cell $r $it"))) }) }),
            ImageBlock("i", "a", "png", 150f, 100f, wrap = ImageWrap.SQUARE_START, caption = "A picture"), Paragraph(text = prose + prose), Paragraph(text = prose))))
        shot("page")
        page.performTouchInput { val word = at("p", 8); down(word); advanceEventTime(800); move(); up() }
        rule.waitForIdle()
        assertEquals("harbour", editing.selection.text)
        rule.onNodeWithText("Copy").assertExists()
        shot("selection")
    }

    @Test fun aTouchKeyboardWrites() {
        open(RichDocument(blocks = listOf(Paragraph("a", "one"), Paragraph("b", "two"))))
        page.performTouchInput { click(at("b", 0)) }
        rule.waitForIdle()
        keyboard { setComposingText("ne", 1); setComposingText("new", 1); finishComposingText(); commitText(" ", 1) }
        assertEquals("new two", (editing.document.blocks[1] as Paragraph).text)
        keyboard { deleteSurroundingText(4, 0) }
        assertEquals("two", (editing.document.blocks[1] as Paragraph).text)
        keyboard { deleteSurroundingText(1, 0) }
        assertEquals(listOf("onetwo"), editing.document.blocks.map { (it as Paragraph).text })
        assertEquals(3, editing.state.caret.offset)
        keyboard { commitText("\n", 1); commitText("x", 1) }
        assertEquals(listOf("one", "xtwo"), editing.document.blocks.map { (it as Paragraph).text })
        InstrumentationRegistry.getInstrumentation().sendStringSync("yz")
        rule.waitForIdle()
        assertEquals("xyztwo", (editing.document.blocks[1] as Paragraph).text)
    }

    @Test fun aTapOnTheLineUnderTheCaretGoesThere() {
        open(RichDocument(blocks = listOf(Paragraph("a", "one"), Paragraph("b", "two"))))
        // The caret's handle hangs over the start of the next line, which must still take a tap.
        for (block in listOf("a", "b")) {
            page.performTouchInput { advanceEventTime(1_000); click(at(block, 0)) }
            rule.waitForIdle()
            assertEquals(DocPosition(block, 0), editing.state.caret)
        }
    }

    @Test fun scrollingByFingerBringsUpNoKeyboard() {
        open(book(3_000))
        page.performTouchInput { down(Offset(300f, 900f)); for (i in 1..10) { advanceEventTime(16); moveTo(Offset(300f, 900f - i * 60f)) }; up() }
        rule.waitForIdle()
        assertTrue(editing.view.scrollY > 500f)
        assertEquals(0, editing.focusWanted)
        assertTrue(editing.selection.collapsed)
    }

    @Test fun keysAreFastInABook() {
        val start = System.nanoTime()
        open(book(100_000))
        println("DocumentPage first layout ${editing.layout!!.pages.size} pages ${(System.nanoTime() - start) / 1_000_000} ms")
        rule.runOnUiThread { editing.select(DocSelection(DocPosition("p500", 20))) }
        val times = LongArray(200) { rule.runOnUiThread<Long> { val t = System.nanoTime(); editing.type(if (it % 6 == 5) " " else "e"); System.nanoTime() - t } }.drop(50).sorted()
        val text = "DocumentPage key median ${times[times.size / 2] / 1000} us, 95 % ${times[times.size * 95 / 100] / 1000} us"
        android.util.Log.i("DocumentPageTest", text)
        assertFalse(text, times[times.size / 2] > 100_000_000)
    }

    private fun book(words: Int): RichDocument {
        val blocks = ArrayList<Block>()
        while (blocks.size * 78 < words) blocks += Paragraph("p${blocks.size}", prose + prose.take(blocks.size % 200))
        return RichDocument(blocks = blocks)
    }
}
