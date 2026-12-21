package com.example.fucknotes

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.Base64
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fucknotes.data.db.AppDatabase
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.DocumentCodec
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.Span
import com.example.fucknotes.document.pictures
import com.example.fucknotes.document.plainText
import com.example.fucknotes.document.ui.ClipboardContent
import com.example.fucknotes.sync.Base
import com.example.fucknotes.sync.Kind
import com.example.fucknotes.sync.NoteDoc
import com.example.fucknotes.ui.document.AndroidDocumentHost
import com.example.fucknotes.ui.document.DocumentScreen
import com.example.fucknotes.ui.document.DocumentViewModel
import com.example.fucknotes.ui.editor.NotePane
import com.example.fucknotes.ui.editor.NoteScreen
import com.example.fucknotes.ui.theme.FucknotesTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

/** The document screen with the shared editor in it, typed into through the system's own keyboard path. */
@RunWith(AndroidJUnit4::class)
class DocumentScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as Application
    private val repo = ServiceLocator.notes(app)
    private val documents = ServiceLocator.documents(app)
    private val screens = ViewModelStore()
    private val notes = ArrayList<Long>()

    @After fun clean() {
        compose.runOnUiThread { screens.clear() }
        runBlocking { repo.deleteForever(notes) }
    }

    @Test fun aBlankDocumentIsReadyToTypeInAndIsSavedAsTyped() {
        val editor = show(create(RichDocument()))
        instrumentation.sendStringSync("hello from the keys")
        shows(editor, "hello from the keys")
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER)
        instrumentation.sendStringSync("second")
        shows(editor, "hello from the keys\nsecond")
        until { !ServiceLocator.openNotes.isBusy(editor.noteId) }
        compose.onNodeWithContentDescription("Title").performTextReplacement("Named")
        until { note(editor.noteId).title == "Named" }
    }

    @Test fun aSyncShowsUpInTheOpenEditorAndTypingGoesOn() = runBlocking {
        val editor = show(create(words("old")))
        val store = ServiceLocator.localStore(app)
        store.items()
        val uid = AppDatabase.get(app).syncDao().item(Kind.NOTE.key, editor.noteId)!!.uid
        val held = store.load(Kind.NOTE, uid)!!
        val theirs = (held.doc as NoteDoc).copy(body = "", documentJson = DocumentCodec.encode(RichDocument()))
        assertTrue(store.apply(theirs, Base("test", emptyList(), theirs.hash()), held.stamp))
        settle { (editor.current.blocks.single() as Paragraph).text.isEmpty() }
        // The replaced document is blank, so the page takes the keyboard itself.
        instrumentation.sendStringSync("new")
        shows(editor, "new")
    }

    @Test fun aNewerDocumentSaysWhyItCannotBeEdited() {
        val id = create(words("x"))
        val json = """{"version":99}"""
        runBlocking { AppDatabase.get(app).noteDao().update(repo.getNote(id)!!.copy(documentJson = json, body = "Its words")) }
        show(id)
        compose.onNodeWithText("newer version", substring = true).assertExists()
        instrumentation.sendStringSync("abc")
        Thread.sleep(1_200)
        assertEquals(json, note(id).documentJson)
    }

    @Test fun theMenuOffersWhatEveryNoteHas() {
        show(create(words("x")))
        compose.onNodeWithContentDescription("More").performClick()
        repeat(30) { compose.mainClock.advanceTimeByFrame() }
        for (item in listOf("Split screen", "Dark mode", "Print", "Tags", "Move to notebook", "Duplicate")) {
            compose.onNodeWithText(item, substring = true, ignoreCase = true).assertExists(item)
        }
    }

    @Test fun twoDocumentsStandSideBySide() {
        val left = model(create(words("left one")))
        val right = model(create(words("right one")))
        compose.mainClock.autoAdvance = false
        compose.setContent { FucknotesTheme { NoteScreen(NotePane.Document(left), {}, {}, NotePane.Document(right)) } }
        settle { left.state.value.loaded && right.state.value.loaded }
        assertEquals("left one", body(left.noteId))
        assertEquals("right one", body(right.noteId))
    }

    @Test fun aCopyPastesWholeHereAndAsAWebPageElsewhere() = runBlocking {
        val editor = show(create(words("x")))
        val host = compose.runOnUiThread<AndroidDocumentHost> { AndroidDocumentHost(compose.activity, editor, {}, {}) }
        val bold = RichDocument(blocks = listOf(Paragraph(text = "very bold", spans = listOf(Span(5, 9, CharFormat(bold = true))))))
        host.writeClipboard(ClipboardContent("very bold", null, DocumentCodec.encode(bold)))
        val clip = app.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0)
        assertEquals("very bold", clip.text.toString())
        assertTrue(clip.htmlText, "bold" in clip.htmlText && "font-weight" in clip.htmlText || "<b" in clip.htmlText || "<strong" in clip.htmlText)
        assertEquals(bold, DocumentCodec.decode(host.readClipboard()!!.document!!))

        // Too much for the system's one parcel: it still pastes whole inside the app.
        val book = RichDocument(blocks = List(8_000) { Paragraph(text = "line $it of a very long text that goes on") })
        host.writeClipboard(ClipboardContent(book.plainText(), null, DocumentCodec.encode(book)))
        assertEquals(book, DocumentCodec.decode(host.readClipboard()!!.document!!))
    }

    @Test fun aWebPageFromAnotherAppComesInWithItsPicture() = runBlocking {
        val editor = show(create(words("x")))
        val host = compose.runOnUiThread<AndroidDocumentHost> { AndroidDocumentHost(compose.activity, editor, {}, {}) }
        val png = ByteArrayOutputStream().also {
            Bitmap.createBitmap(30, 20, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }.compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val html = "<h1>From the web</h1><p>text</p><img src=\"data:image/png;base64,${Base64.encodeToString(png, Base64.NO_WRAP)}\">"
        app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newHtmlText("page", "From the web\ntext", html))
        val pasted = DocumentCodec.decode(host.readClipboard()!!.document!!)
        assertEquals("Heading 1", (pasted.blocks.first() as Paragraph).format.style)
        val sha = pasted.pictures().single().sha256
        assertEquals(Color.GREEN, BitmapFactory.decodeFile(documents.pictureFile(sha)!!.path).getPixel(3, 3))
        assertEquals(1, repo.attachmentsForNote(editor.noteId).size)
    }

    private fun words(text: String) = RichDocument(blocks = listOf(Paragraph(text = text)))
    private fun create(document: RichDocument) = runBlocking { documents.create(null, "", document).also(notes::add) }
    private fun note(id: Long) = runBlocking { repo.getNote(id)!! }
    private fun body(id: Long) = note(id).body
    private fun model(id: Long) = compose.runOnUiThread<DocumentViewModel> { DocumentViewModel(app, id).also { screens.put("$id", it) } }

    private fun show(id: Long): DocumentViewModel {
        val editor = model(id)
        compose.mainClock.autoAdvance = false
        compose.setContent { FucknotesTheme { DocumentScreen(editor, {}, {}, {}) } }
        settle { editor.state.value.loaded }
        return editor
    }

    private fun shows(editor: DocumentViewModel, words: String) =
        until({ "Saved: ${body(editor.noteId)}, open: ${editor.current.blocks}" }) { body(editor.noteId) == words }

    /**
     * The caret blinks for half a minute, and Compose would play all of it before it calls the
     * screen idle. So the clock moves only here, a frame at a time.
     */
    private fun until(otherwise: () -> String = { "Timed out" }, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 30_000
        while (!done()) {
            check(System.currentTimeMillis() < end, otherwise)
            compose.mainClock.advanceTimeByFrame()
            Thread.sleep(10)
        }
    }

    /** Waits for [ready] on the main thread, then for the screen to show it and take the focus. */
    private fun settle(ready: () -> Boolean) {
        until { compose.runOnUiThread<Boolean> { ready() } }
        repeat(30) { compose.mainClock.advanceTimeByFrame(); Thread.sleep(10) }
    }
}
