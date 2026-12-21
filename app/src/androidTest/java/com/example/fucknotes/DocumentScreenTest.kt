package com.example.fucknotes

import android.app.Application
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
import com.example.fucknotes.document.DocumentCodec
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.sync.Base
import com.example.fucknotes.sync.Kind
import com.example.fucknotes.sync.NoteDoc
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
        until { body(editor.noteId) == "hello from the keys" }
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER)
        instrumentation.sendStringSync("second")
        until { body(editor.noteId) == "hello from the keys\nsecond" }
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
        until { compose.runOnUiThread<Boolean> { (editor.current.blocks.single() as Paragraph).text.isEmpty() } }
        compose.waitForIdle()
        // The replaced document is blank, so the page takes the keyboard itself.
        instrumentation.sendStringSync("new")
        until { body(editor.noteId) == "new" }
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
        for (item in listOf("Split screen", "Dark mode", "Print", "Tags", "Move to notebook", "Duplicate")) {
            compose.onNodeWithText(item, substring = true, ignoreCase = true).assertExists(item)
        }
    }

    @Test fun twoDocumentsStandSideBySide() {
        val left = model(create(words("left one")))
        val right = model(create(words("right one")))
        compose.setContent { FucknotesTheme { NoteScreen(NotePane.Document(left), {}, {}, NotePane.Document(right)) } }
        until { compose.runOnUiThread<Boolean> { left.state.value.loaded && right.state.value.loaded } }
        compose.waitForIdle()
        assertEquals("left one", body(left.noteId))
        assertEquals("right one", body(right.noteId))
    }

    private fun words(text: String) = RichDocument(blocks = listOf(Paragraph(text = text)))
    private fun create(document: RichDocument) = runBlocking { documents.create(null, "", document).also(notes::add) }
    private fun note(id: Long) = runBlocking { repo.getNote(id)!! }
    private fun body(id: Long) = note(id).body
    private fun model(id: Long) = compose.runOnUiThread<DocumentViewModel> { DocumentViewModel(app, id).also { screens.put("$id", it) } }

    private fun show(id: Long): DocumentViewModel {
        val editor = model(id)
        compose.setContent { FucknotesTheme { DocumentScreen(editor, {}, {}, {}) } }
        until { compose.runOnUiThread<Boolean> { editor.state.value.loaded } }
        compose.waitForIdle()
        return editor
    }

    private fun until(done: () -> Boolean) = compose.waitUntil(20_000, done)
}
