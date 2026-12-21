package com.example.fucknotes

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fucknotes.data.db.AppDatabase
import com.example.fucknotes.document.DocumentCodec
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.templates.DocumentTemplates
import com.example.fucknotes.sync.Base
import com.example.fucknotes.sync.Kind
import com.example.fucknotes.sync.NoteDoc
import com.example.fucknotes.ui.document.DocumentViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Saving a document and keeping out of sync's way, against the app's own database. */
@RunWith(AndroidJUnit4::class)
class DocumentViewModelTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as Application
    private val repo = ServiceLocator.notes(app)
    private val documents = ServiceLocator.documents(app)
    private val store = ServiceLocator.localStore(app)
    private val screens = ViewModelStore()
    private val notes = ArrayList<Long>()

    @After fun clean() {
        main { screens.clear() }
        runBlocking { repo.deleteForever(notes) }
    }

    @Test fun anEditIsSavedShortlyAfterAndSurvivesReopening() {
        val editor = open(create("Essay", RichDocument()))
        edit(editor, "Typed")
        assertTrue(busy(editor.noteId))
        val began = System.currentTimeMillis()
        until { runBlocking { repo.getNote(editor.noteId)!!.body == "Typed" } }
        assertTrue("Saved half a second after the last change, not at once", System.currentTimeMillis() - began >= 350)
        until { !busy(editor.noteId) }
        main { screens.clear() }
        val again = open(editor.noteId)
        assertEquals("Typed", again.words())
        assertEquals("Essay", again.state.value.title)
    }

    @Test fun someoneWhoNeverPausesIsStillSaved() {
        val editor = open(create("", RichDocument()))
        val began = System.currentTimeMillis()
        var last = began
        var longestPause = 0L
        var count = 0
        until(9_000) {
            edit(editor, "word ".repeat(++count))
            val now = System.currentTimeMillis()
            longestPause = maxOf(longestPause, now - last)
            last = now
            Thread.sleep(80)
            runBlocking { repo.getNote(editor.noteId)!!.body.isNotEmpty() }
        }
        val took = System.currentTimeMillis() - began
        // A busy device can put a real pause between two edits, and then saving early is right.
        assertTrue("Saved after $took ms, longest pause $longestPause ms", took >= 4_000 || longestPause >= 400)
    }

    @Test fun anUndoneEditDoesNotTouchTheNote() {
        val editor = open(create("", words("same")))
        val before = runBlocking { repo.getNote(editor.noteId)!!.updatedAt }
        val original = editor.current
        edit(editor, "changed")
        main { editor.change(editor.opened!!.version, original.copy()) }
        runBlocking { editor.saveNow() }
        assertFalse(busy(editor.noteId))
        assertEquals(before, runBlocking { repo.getNote(editor.noteId)!!.updatedAt })
    }

    @Test fun syncWaitsForUnsavedWorkThenReplacesTheDocumentInPlace() = runBlocking {
        val editor = open(create("Shared", words("first")))
        val uid = uid(editor.noteId)
        val opened = editor.opened!!
        edit(editor, "mine")
        val item = store.items().single { it.uid == uid }
        val held = store.load(Kind.NOTE, uid)!!
        val theirs = (held.doc as NoteDoc).copy(body = "theirs", documentJson = DocumentCodec.encode(words("theirs")))
        assertTrue(item.busy)
        assertFalse(store.apply(theirs, base(theirs), held.stamp))
        editor.saveNow()

        val clean = store.load(Kind.NOTE, uid)!!
        assertEquals("mine", (clean.doc as NoteDoc).body)
        assertTrue(store.apply(theirs, base(theirs), clean.stamp))
        until { editor.words() == "theirs" }
        assertNotEquals(opened.version, editor.opened!!.version)
        // The editor that was on screen before may still have a last word in flight. It must not land.
        main { editor.change(opened.version, words("late")) }
        editor.saveNow()
        assertEquals("theirs", repo.getNote(editor.noteId)!!.body)

        // A new name alone does not cost the reader the caret and the undo steps.
        val version = editor.opened!!.version
        val named = store.load(Kind.NOTE, uid)!!.let { it to (it.doc as NoteDoc).copy(title = "Renamed there") }
        assertTrue(store.apply(named.second, base(named.second), named.first.stamp))
        until { editor.state.value.title == "Renamed there" }
        assertEquals(version, editor.opened!!.version)

        assertTrue(store.applyRemoval(Kind.NOTE, uid, store.load(Kind.NOTE, uid)!!.stamp))
        until { editor.state.value.removed }
    }

    @Test fun onlyADocumentNobodyWroteInIsDiscarded() = runBlocking {
        val blank = open(create("", RichDocument()))
        assertTrue(blank.discardIfEmpty())
        assertNull(repo.getNote(blank.noteId))
        val named = open(create("Title only", RichDocument()))
        assertFalse(named.discardIfEmpty())
        val template = open(create("", DocumentTemplates.byId("letter").create()))
        assertFalse(template.discardIfEmpty())
        val typed = open(create("", RichDocument()))
        edit(typed, "a")
        assertFalse(typed.discardIfEmpty())
        val newer = open(create("", RichDocument()) { it.copy(documentJson = """{"version":99}""") })
        assertNotNull(newer.state.value.problem)
        assertFalse(newer.discardIfEmpty())
        // Left before it was even read, nobody knows yet whether it is empty.
        val unread = create("", words("there"))
        val quick = main { DocumentViewModel(app, unread).also { screens.put("$unread", it) } }
        assertFalse(quick.discardIfEmpty())
        assertNotNull(repo.getNote(unread))
    }

    @Test fun aNewerDocumentIsReadOnlyButCanBeRenamed() = runBlocking {
        val json = """{"version":99,"blocks":[{"t":"hologram"}]}"""
        val editor = open(create("", RichDocument()) { it.copy(documentJson = json, body = "Its words") })
        assertTrue(editor.state.value.problem!!.contains("newer version"))
        assertEquals("Its words", editor.words())
        edit(editor, "overwritten")
        main { editor.setTitle("Named") }
        editor.saveNow()
        val note = repo.getNote(editor.noteId)!!
        assertEquals(json, note.documentJson)
        assertEquals("Its words", note.body)
        assertEquals("Named", note.title)
    }

    @Test fun anImportedPictureIsHeldUntilItIsInTheTextAndDroppedAfterClosing() {
        val editor = open(create("", words("text")))
        val source = File(app.cacheDir, "source.png").apply {
            outputStream().use { Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF336699.toInt()) }.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        var sha = ""
        main {
            editor.addPictures(listOf(Uri.fromFile(source))) { picture ->
                sha = picture.sha256
                assertEquals(300, picture.pixelWidth)
                val image = ImageBlock(sha256 = sha, extension = picture.extension, width = 150f, height = 100f)
                editor.change(editor.opened!!.version, editor.current.copy(blocks = editor.current.blocks + image))
            }
            assertTrue(ServiceLocator.openNotes.isBusy(editor.noteId))
        }
        until { sha.isNotEmpty() && !busy(editor.noteId) }
        assertEquals(1, runBlocking { repo.attachmentsForNote(editor.noteId) }.size)
        edit(editor, "without it")
        runBlocking { editor.saveNow() }
        assertEquals(1, runBlocking { repo.attachmentsForNote(editor.noteId) }.size)
        main { screens.clear() }
        until { runBlocking { repo.attachmentsForNote(editor.noteId).isEmpty() } }
        source.delete()
    }

    private fun words(text: String) = RichDocument(blocks = listOf(Paragraph(text = text)))
    private fun DocumentViewModel.words() = main { current.blocks.filterIsInstance<Paragraph>().joinToString("\n") { it.text } }
    private fun base(doc: NoteDoc) = Base("test", emptyList(), doc.hash())
    private fun busy(id: Long) = ServiceLocator.openNotes.isBusy(id)

    private fun create(title: String, document: RichDocument, change: ((com.example.fucknotes.data.db.NoteEntity) -> com.example.fucknotes.data.db.NoteEntity)? = null): Long = runBlocking {
        val id = documents.create(null, title, document).also(notes::add)
        change?.let { AppDatabase.get(app).noteDao().update(it(repo.getNote(id)!!)) }
        id
    }

    private fun open(id: Long): DocumentViewModel {
        val editor = main { DocumentViewModel(app, id).also { screens.put("$id", it) } }
        until { editor.state.value.loaded }
        return editor
    }

    private fun edit(editor: DocumentViewModel, text: String) = main { editor.change(editor.opened!!.version, words(text)) }

    private suspend fun uid(id: Long): String {
        store.items()
        return AppDatabase.get(app).syncDao().item(Kind.NOTE.key, id)!!.uid
    }

    private fun <T> main(action: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(action) }
        return result!!.getOrThrow()
    }

    private fun until(timeout: Long = 15_000, done: () -> Boolean) {
        val end = System.currentTimeMillis() + timeout
        while (!done()) {
            assertTrue("Timed out", System.currentTimeMillis() < end)
            Thread.sleep(25)
        }
    }
}
