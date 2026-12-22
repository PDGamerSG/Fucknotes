@file:OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)

package com.example.fucknotes.desktop.document

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.edit.DocPosition
import com.example.fucknotes.document.ui.DocumentPage
import com.example.fucknotes.document.ui.engine.DESK_TAG
import com.example.fucknotes.document.ui.engine.Editing
import com.example.fucknotes.document.ui.rememberDocumentController
import java.awt.Component
import java.awt.event.KeyEvent as AwtKeyEvent

/** An open document in a window that exists only in memory, with what a test does to it. */
internal class Desk(val ui: ComposeUiTest, val editing: Editing, val host: TestHost, val reported: List<RichDocument>) {
    val document get() = editing.document
    val texts get() = document.blocks.filterIsInstance<Paragraph>().map { it.text }
    val caret get() = editing.state.caret
    val page get() = ui.onNodeWithTag(DESK_TAG)

    /** Where a letter stands on the screen, in pixels. */
    fun at(block: String, offset: Int, dx: Float = 0f): Offset {
        val box = checkNotNull(editing.geometry!!.caret(DocPosition(block, offset), editing.marginPage)) { "$block is on no page" }
        return editing.view.toScreen(box.page, box.x, (box.top + box.bottom) / 2) + Offset(dx, 0f)
    }

    fun click(at: Offset, times: Int = 1) {
        page.performMouseInput { moveTo(at); repeat(times) { press(); advanceEventTime(20); release(); advanceEventTime(40) } }
        rest()
    }

    /** Long enough for the next click not to belong to the last one. */
    fun rest() { ui.waitForIdle(); ui.mainClock.advanceTimeBy(600); ui.waitForIdle() }

    /** Real letters through the real text field, as the system sends them. */
    fun type(text: String) {
        for (c in text) {
            if (c == '\n') press(Key.Enter) else page.performKeyPress(typed(c))
            ui.waitForIdle()
        }
    }

    fun press(key: Key, main: Boolean = false, shift: Boolean = false, alt: Boolean = false, control: Boolean = false) {
        val down = buildSet {
            if (main) add(if (host.isMac) Key.MetaLeft else Key.CtrlLeft)
            if (control) add(Key.CtrlLeft)
            if (shift) add(Key.ShiftLeft)
            if (alt) add(Key.AltLeft)
        }
        page.performKeyInput { down.forEach { keyDown(it) }; pressKey(key); down.forEach { keyUp(it) } }
        ui.waitForIdle()
    }

    private fun typed(c: Char) = KeyEvent(Key.Unknown, KeyEventType.Unknown, codePoint = c.code, nativeEvent = AwtKeyEvent(source, AwtKeyEvent.KEY_TYPED, System.currentTimeMillis(), 0, AwtKeyEvent.VK_UNDEFINED, c))

    private companion object { val source = object : Component() {} }
}

internal fun desk(document: RichDocument, width: Int = 1000, height: Int = 800, host: TestHost = TestHost(), readOnly: Boolean = false, night: Boolean = false, focus: Boolean = true, test: Desk.() -> Unit) =
    runDesktopComposeUiTest(width, height) {
        var editing: Editing? = null
        val reported = ArrayList<RichDocument>()
        setContent {
            MaterialTheme {
                val controller = rememberDocumentController(document, host, readOnly) { reported += it }
                editing = controller as Editing
                DocumentPage(controller, host, Modifier.fillMaxSize(), night)
            }
        }
        waitUntil("laid out", 60_000) { editing?.layout?.complete == true }
        if (focus) { runOnIdle { editing!!.focusPage() }; waitForIdle() }
        Desk(this, editing!!, host, reported).test()
    }

internal fun words(vararg texts: String) = RichDocument(blocks = texts.mapIndexed { i, text -> Paragraph("b$i", text) })
