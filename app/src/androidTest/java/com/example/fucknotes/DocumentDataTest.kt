package com.example.fucknotes

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fucknotes.data.backup.BackupManager
import com.example.fucknotes.data.db.AppDatabase
import com.example.fucknotes.data.document.DocumentRepository
import com.example.fucknotes.data.ink.NotebookPageEdit
import com.example.fucknotes.data.ink.PageSpec
import com.example.fucknotes.data.model.AttachmentType
import com.example.fucknotes.data.model.NoteType
import com.example.fucknotes.data.model.PageAppearance
import com.example.fucknotes.data.model.SortOrder
import com.example.fucknotes.data.repo.NotesRepository
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.DocumentCodec
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.Span
import com.example.fucknotes.document.pictures
import com.example.fucknotes.media.MediaStore
import com.example.fucknotes.sync.Base
import com.example.fucknotes.sync.Kind
import com.example.fucknotes.sync.NoteDoc
import com.example.fucknotes.sync.OpenNotes
import com.example.fucknotes.sync.RoomLocalStore
import com.example.fucknotes.sync.sha256
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Documents in the database: their pictures, sync, backup, and everything that copies or lists a note. */
@RunWith(AndroidJUnit4::class)
class DocumentDataTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = database()
    private val repo = NotesRepository(db)
    private val documents = DocumentRepository(db)
    private val store = RoomLocalStore(context, db, OpenNotes())
    private val files = ArrayList<File>()

    private fun database() = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).setDriver(BundledSQLiteDriver()).build()

    @After fun close() {
        db.close()
        files.forEach { it.delete() }
    }

    @Test fun aDocumentGoesToSyncAndComesBackWithItsPictures() = runBlocking {
        val id = documents.create(null, "Report", RichDocument())
        val sha = documents.addPicture(id, picture(Color.RED), "png")
        val document = words("First words").with(sha)
        documents.save(id, "Report", PageAppearance.LIGHT, documents.encode(document), document.pictures())
        val item = store.items().single()
        val doc = store.load(Kind.NOTE, item.uid)!!.doc as NoteDoc
        assertEquals("DOCUMENT", doc.type)
        assertEquals("First words", doc.body)
        assertEquals(document, DocumentCodec.decode(doc.documentJson))
        assertEquals(listOf(sha), doc.media.map { it.sha256 })

        val next = words("From the desktop").with(sha)
        val remote = doc.copy(body = "From the desktop", documentJson = DocumentCodec.encode(next))
        assertTrue(store.apply(remote, base(remote), item.stamp))
        assertEquals(next, documents.read(repo.getNote(id)!!).document)
        // The clock of the other device may not have moved, so the stamp may not either; the content still has.
        assertEquals(remote.documentJson, (store.load(Kind.NOTE, item.uid)!!.doc as NoteDoc).documentJson)

        documents.save(id, "Report", PageAppearance.LIGHT, documents.encode(document), document.pictures())
        assertFalse(store.items().single().stamp == item.stamp)
    }

    @Test fun picturesStayForUndoAndGoWhenTheEditorCloses() = runBlocking {
        val id = documents.create(null, "", RichDocument())
        val kept = documents.addPicture(id, picture(Color.RED), "png")
        val removed = documents.addPicture(id, picture(Color.BLUE), "png")
        // The same picture again is the same row and the same file.
        val again = picture(Color.RED)
        assertEquals(kept, documents.addPicture(id, again, "png"))
        assertFalse(again.exists())
        assertEquals(2, repo.attachmentsForNote(id).size)

        val document = words("text").with(kept)
        documents.save(id, "", PageAppearance.LIGHT, documents.encode(document), document.pictures())
        assertEquals("The removed picture waits for undo", 2, repo.attachmentsForNote(id).size)
        val lost = documents.pictureFile(removed)!!
        val before = repo.getNote(id)!!.updatedAt
        documents.prunePictures(id)
        assertEquals(kept, sha256(File(repo.attachmentsForNote(id).single().path).readBytes()))
        assertFalse(lost.exists())
        assertTrue(repo.getNote(id)!!.updatedAt > before)
        // Closing again has nothing to do, and so is no edit for sync to carry.
        val after = repo.getNote(id)!!.updatedAt
        documents.prunePictures(id)
        assertEquals(after, repo.getNote(id)!!.updatedAt)
    }

    @Test fun aPicturePastedFromAnotherNoteGetsARowOfItsOwn() = runBlocking {
        val first = documents.create(null, "A", RichDocument())
        val sha = documents.addPicture(first, picture(Color.GREEN), "png")
        val document = words("pasted").with(sha)
        val second = documents.create(null, "B", document)
        assertEquals(1, repo.attachmentsForNote(second).size)
        repo.deleteForever(listOf(first))
        assertNotNull("The file is still the second note's", documents.pictureFile(sha))
    }

    @Test fun whatThisBuildCannotReadIsShownAndNeverTouched() = runBlocking {
        val id = documents.create(null, "New", words("old"))
        val sha = documents.addPicture(id, picture(Color.RED), "png")
        for (json in listOf("""{"version":999,"blocks":[]}""", "{ broken")) {
            db.noteDao().update(repo.getNote(id)!!.copy(documentJson = json, body = "The words"))
            val read = documents.read(repo.getNote(id)!!)
            assertNotNull(read.problem)
            assertEquals("The words", (read.document.blocks.single() as Paragraph).text)
            documents.save(id, "Renamed", PageAppearance.DARK, stored = null)
            documents.prunePictures(id)
            repo.setColor(listOf(id), Color.YELLOW)
            val note = repo.getNote(id)!!
            assertEquals(json, note.documentJson)
            assertEquals("The words", note.body)
            assertEquals("Renamed", note.title)
            assertNotNull(documents.pictureFile(sha))
        }
    }

    @Test fun aVeryLongDocumentIsStoredListedAndFound() = runBlocking {
        val line = "Entropy never decreases in a closed system. ".repeat(12)
        val document = RichDocument(blocks = List(9_000) { Paragraph(text = "$it $line") } + Paragraph(text = "needle at the end"))
        val id = documents.create(null, "Book", document)
        val row = repo.getNote(id)!!
        assertTrue("${row.documentJson.length}", row.documentJson.length > 4_000_000)
        assertEquals(document, documents.read(row).document)
        val shelf = repo.observeShelf(null, inFolderView = false, archived = false, sort = SortOrder.UPDATED_DESC).first().single()
        assertEquals(400, shelf.body.length)
        val found = repo.search("needle at the end").first().single()
        assertEquals(id, found.id)
        assertTrue(found.body.length <= 400)
        repo.trash(listOf(id))
        assertEquals(id, repo.observeTrash().first().single().id)
    }

    /** Lists and the note editor read a row without these two, so nothing they store may touch them. */
    @Test fun whatIsReadWithoutItsInkAndDocumentIsNeverStoredWithoutThem() = runBlocking {
        val id = documents.create(null, "Kept", words("The words"))
        val json = repo.getNote(id)!!.documentJson
        db.noteDao().update(repo.getNote(id)!!.copy(drawingJson = "ink"))
        assertTrue(repo.saveContent(id, ink = null) { it.copy(title = "Renamed", body = "Edited", pageCount = 2) })
        repo.rename(id, "Again")
        repo.setPinned(listOf(id), true)
        repo.setLocked(listOf(id), true)
        repo.setReminder(id, 1L)
        repo.setArchived(listOf(id), true)
        repo.trash(listOf(id))
        repo.restore(listOf(id))
        var note = repo.getNote(id)!!
        assertEquals("ink", note.drawingJson)
        assertEquals(json, note.documentJson)
        assertEquals("Edited", note.body)

        repo.editNotebookPages(id, 2, PageSpec.Default, NotebookPageEdit.Delete(1), "new ink", insertedImage = null)
        note = repo.getNote(id)!!
        assertEquals("new ink", note.drawingJson)
        assertEquals("Turning pages is no reason to lose a document", json, note.documentJson)
    }

    @Test fun duplicateMergeAndColourKeepFormattingAndPictures() = runBlocking {
        val id = documents.create(null, "One", RichDocument())
        val sha = documents.addPicture(id, picture(Color.RED), "png")
        val bold = RichDocument(blocks = listOf(Paragraph(text = "bold", spans = listOf(Span(0, 4, CharFormat(bold = true)))))).with(sha)
        documents.save(id, "One", PageAppearance.LIGHT, documents.encode(bold), bold.pictures())

        val copy = repo.duplicate(id)!!
        assertEquals(repo.getNote(id)!!.documentJson, repo.getNote(copy)!!.documentJson)
        assertEquals(1, repo.attachmentsForNote(copy).size)

        val typed = repo.createNote(NoteType.TEXT, null, "Typed")
        db.noteDao().update(repo.getNote(typed)!!.copy(body = "line one\nline two"))
        val merged = repo.merge(listOf(id, copy, typed))!!
        val note = repo.getNote(merged)!!
        assertEquals(NoteType.DOCUMENT, note.type)
        val document = documents.read(note).document
        val texts = document.blocks.filterIsInstance<Paragraph>()
        assertEquals(listOf("One", "bold", "One (copy)", "bold", "Typed", "line one", "line two"), texts.map { it.text })
        assertTrue(texts[1].spans.single().format.bold == true)
        assertEquals("Heading 1", texts[0].format.style)
        assertEquals(document.blocks.size, document.blocks.map { it.id }.toSet().size)
        assertEquals(1, repo.attachmentsForNote(merged).size)

        repo.setColor(listOf(merged), Color.CYAN)
        assertEquals(Color.CYAN, documents.read(repo.getNote(merged)!!).document.setup.pageColor)
    }

    @Test fun aBackupBringsTheDocumentAndItsPicturesBack() = runBlocking {
        val id = documents.create(null, "Kept", RichDocument())
        val sha = documents.addPicture(id, picture(Color.MAGENTA), "png")
        val document = words("in the backup").with(sha)
        documents.save(id, "Kept", PageAppearance.LIGHT, documents.encode(document), document.pictures())
        val file = File(context.cacheDir, "documents.zip").also(files::add)
        BackupManager(context, db).exportTo(Uri.fromFile(file))
        val other = database()
        try {
            BackupManager(context, other).importFrom(Uri.fromFile(file))
            val restored = DocumentRepository(other)
            val note = NotesRepository(other).search("in the backup").first().single()
            assertEquals(document, restored.read(other.noteDao().getNote(note.id)!!).document)
            assertEquals(sha, sha256(restored.pictureFile(sha)!!.also(files::add).readBytes()))
        } finally { other.close() }
    }

    private fun words(text: String) = RichDocument(blocks = listOf(Paragraph(text = text)))
    private fun RichDocument.with(sha: String) = copy(blocks = blocks + ImageBlock(sha256 = sha, extension = "png", width = 100f, height = 60f))
    private fun base(doc: NoteDoc) = Base("test-revision", emptyList(), doc.hash())

    private fun picture(color: Int): File {
        val bitmap = Bitmap.createBitmap(40, 24, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        return MediaStore.newFile(context, "png").also { file ->
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            files += file
        }
    }
}
