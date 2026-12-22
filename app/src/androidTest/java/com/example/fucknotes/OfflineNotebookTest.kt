package com.example.fucknotes

import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fucknotes.data.db.AppDatabase
import com.example.fucknotes.data.repo.NotesRepository
import com.example.fucknotes.export.ExportFormat
import com.example.fucknotes.export.NoteExporter
import com.example.fucknotes.document.DocumentCodec
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.plainText
import com.example.fucknotes.sync.DeviceInfo
import com.example.fucknotes.sync.Kind
import com.example.fucknotes.sync.MediaRef
import com.example.fucknotes.sync.NoteDoc
import com.example.fucknotes.sync.OpenNotes
import com.example.fucknotes.sync.RemoteStore
import com.example.fucknotes.sync.Revision
import com.example.fucknotes.sync.RoomLocalStore
import com.example.fucknotes.sync.SyncEngine
import com.example.fucknotes.sync.SyncStatus
import com.example.fucknotes.sync.sha256
import com.example.fucknotes.ui.editor.ink.loadPageImage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.SocketException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** A PDF notebook from the account, on a tablet that loses its network and is started again. */
@RunWith(AndroidJUnit4::class)
class OfflineNotebookTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "offline-test.db"
    private val drive = MemoryDrive()
    private var db = open()

    private fun open(): AppDatabase = AppDatabase.builder(context, name).build()

    @After fun clear() {
        db.close()
        context.deleteDatabase(name)
    }

    private fun engine(store: RoomLocalStore = RoomLocalStore(context, db, OpenNotes())) =
        SyncEngine(store, drive, DeviceInfo("tablet", "Tablet", "android"))

    private fun page(number: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(120, 170, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(number * 9, 200 - number * 7, 90)) }
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    @Test fun aPdfNotebookOpensIsWrittenOnAndExportsWithNoNetwork() = runBlocking {
        val pages = List(PAGES) { page(it) }
        val media = pages.mapIndexed { i, bytes -> MediaRef(sha256(bytes), "png", "IMAGE", pageIndex = i, width = 595f, height = 842f, createdAt = i + 1L) }
        val doc = NoteDoc("pdf", "Reader", "NOTEBOOK", pageCount = PAGES, media = media, createdAt = 1, updatedAt = 1)
        pages.forEach { drive.create("blob.${sha256(it)}", it) }
        drive.create("note.pdf.r1", Revision(rev = "r1", hash = doc.hash(), note = doc).encode())

        // The network goes after nine pages, and the app is closed.
        drive.downloadsLeft = 9
        assertThrows(SocketException::class.java) { runBlocking { engine().syncOnce() } }
        restart()
        var repo = NotesRepository(db)
        val id = db.syncDao().itemByUid(Kind.NOTE.key, "pdf")!!.localId
        assertEquals(PAGES, repo.attachmentsForNote(id).size)
        // Four come at a time, so up to three were cut off beside the one that failed.
        val left = repo.awaitedPictures(id)
        assertTrue("$left", left in PAGES - 9..PAGES - 6)
        val refusal = assertThrows(IOException::class.java) {
            runBlocking { NoteExporter(context, repo).export(repo.getNote(id)!!, ExportFormat.PDF) }
        }
        assertTrue(refusal.message!!, refusal.message!!.contains("$left pages"))

        // Started again without a network, written on, then online for a moment.
        val offline = engine()
        assertThrows(SocketException::class.java) { runBlocking { offline.syncOnce() } }
        assertEquals(SyncStatus.Phase.OFFLINE, offline.status.value.phase)
        repo.rename(id, "Written on offline")
        drive.reachable = true
        drive.downloadsLeft = Int.MAX_VALUE
        drive.downloads.set(0)
        engine().syncOnce()
        assertEquals("only the missing ones", left, drive.downloads.get())
        assertEquals("no page was taken away", media, drive.note("pdf").media)
        assertEquals("Written on offline", drive.note("pdf").title)

        // From here on there is no network, and nothing of the note may need it.
        drive.reachable = false
        restart()
        repo = NotesRepository(db)
        assertEquals(0, repo.awaitedPictures(id))
        val attachments = repo.attachmentsForNote(id)
        assertEquals(pages.map { it.size.toLong() }, attachments.map { File(it.path).length() })
        assertTrue("kept where the system never clears", attachments.all { it.path.startsWith(context.filesDir.path) })
        attachments.forEach { assertNotNull(loadPageImage(it.path)) }
        repo.rename(id, "Second title")
        val file = NoteExporter(context, repo).export(repo.getNote(id)!!, ExportFormat.PDF, editable = true)
        try {
            PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
                assertEquals(PAGES, pdf.pageCount)
                for (i in listOf(0, PAGES - 1)) pdf.openPage(i).use { sheet ->
                    val bitmap = Bitmap.createBitmap(sheet.width, sheet.height, Bitmap.Config.ARGB_8888)
                    sheet.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val colour = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
                    assertTrue("page $i", kotlin.math.abs(Color.red(colour) - i * 9) < 12 && kotlin.math.abs(Color.green(colour) - (200 - i * 7)) < 12)
                }
            }
        } finally { file.parentFile?.deleteRecursively() }

        drive.signedOut = true
        val expired = engine()
        assertThrows(RemoteStore.SignInRequired::class.java) { runBlocking { expired.syncOnce() } }
        assertEquals("Second title", repo.getNote(id)!!.title)
        assertEquals(0, repo.awaitedPictures(id))
        repo.deleteForever(listOf(id))
    }

    @Test fun whatAnEarlierVersionLeftOutComesBackAndNoEditTakesItFromTheAccount() = runBlocking {
        val pages = List(3) { page(it) }
        val media = pages.mapIndexed { i, bytes -> MediaRef(sha256(bytes), "png", "IMAGE", pageIndex = i, width = 595f, height = 842f, createdAt = i + 1L) }
        val pdf = NoteDoc("pdf", "Reader", "NOTEBOOK", pageCount = 3, media = media, createdAt = 1, updatedAt = 1)
        // A document finds its picture by the hash; the attachment has no page.
        val figure = page(9)
        val text = RichDocument(blocks = listOf(Paragraph("p", "Before"), ImageBlock("i", sha256(figure), "png", 120f, 170f)))
        val report = NoteDoc("report", "Report", "DOCUMENT", body = text.plainText(), documentJson = DocumentCodec.encode(text),
            media = listOf(MediaRef(sha256(figure), "png", "IMAGE", createdAt = 1)), createdAt = 1, updatedAt = 1)
        (pages + figure).forEach { drive.create("blob.${sha256(it)}", it) }
        for (doc in listOf(pdf, report)) drive.create("note.${doc.uid}.r1", Revision(rev = "r1", hash = doc.hash(), note = doc).encode())
        engine().syncOnce()
        // What 1.3.0 had: level with versions of which it could not store all, and never checked. It
        // did not know documents either, and kept them as text.
        val ids = listOf(pdf, report).map { db.syncDao().itemByUid(Kind.NOTE.key, it.uid)!!.localId }
        db.close()
        SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use {
            assertEquals(1, it.delete("attachments", "noteId = ${ids[0]} AND pageIndex = 1", null))
            assertEquals(1, it.delete("attachments", "noteId = ${ids[1]}", null))
            it.execSQL("UPDATE notes SET type = 'TEXT', documentJson = '' WHERE id = ${ids[1]}")
            assertEquals(1, it.delete("sync_items", "kind NOT IN ('note', 'folder')", null))
        }
        db = open()

        engine().syncOnce()
        val repo = NotesRepository(db)
        ids.forEach { repo.rename(it, "Written on") }
        engine().syncOnce()
        for (doc in listOf(pdf, report)) {
            val now = drive.note(doc.uid)
            assertEquals("Written on", now.title)
            assertEquals(doc.media, now.media)
            assertEquals(doc.type to doc.documentJson, now.type to now.documentJson)
        }
        repo.deleteForever(ids)
    }

    /** The picture of a document has no page, and a saved PDF must not leave it out silently either. */
    @Test fun aDocumentWaitsForItsPictureBeforeItIsSaved() = runBlocking {
        val figure = page(9)
        val text = RichDocument(blocks = listOf(Paragraph("p", "Before"), ImageBlock("i", sha256(figure), "png", 120f, 170f)))
        val report = NoteDoc("report", "Report", "DOCUMENT", body = text.plainText(), documentJson = DocumentCodec.encode(text),
            media = listOf(MediaRef(sha256(figure), "png", "IMAGE", createdAt = 1)), createdAt = 1, updatedAt = 1)
        drive.create("note.report.r1", Revision(rev = "r1", hash = report.hash(), note = report).encode())
        engine().syncOnce()
        val repo = NotesRepository(db)
        val id = db.syncDao().itemByUid(Kind.NOTE.key, "report")!!.localId
        val refusal = assertThrows(IOException::class.java) { runBlocking { NoteExporter(context, repo).export(repo.getNote(id)!!, ExportFormat.PDF) } }
        assertTrue(refusal.message!!, "still downloading" in refusal.message!!)
        drive.create("blob.${sha256(figure)}", figure)
        engine().syncOnce()
        val file = NoteExporter(context, repo).export(repo.getNote(id)!!, ExportFormat.PDF)
        assertTrue(file.length() > 0)
        file.parentFile?.deleteRecursively()
        repo.deleteForever(listOf(id))
    }

    private fun restart() {
        db.close()
        db = open()
    }

    /** An account in memory, whose network can go. */
    private class MemoryDrive : RemoteStore {
        private class Stored(val file: RemoteStore.RemoteFile, val bytes: ByteArray)
        private val files = ConcurrentHashMap<String, Stored>()
        private val ids = AtomicInteger()
        val downloads = AtomicInteger()
        @Volatile var reachable = true
        @Volatile var signedOut = false
        @Volatile var downloadsLeft = Int.MAX_VALUE

        private fun reach() {
            if (signedOut) throw RemoteStore.SignInRequired("Sign in again")
            if (!reachable) throw SocketException("No network")
        }

        fun note(uid: String) = Revision.decode(files.values.single { it.file.name.startsWith("note.$uid.") }.bytes).note!!

        override suspend fun account() = RemoteStore.Account("me@example.test", "Me")
        override suspend fun list(): RemoteStore.Listing { reach(); return RemoteStore.Listing(files.values.map { it.file }, "0") }
        override suspend fun changesSince(cursor: String): RemoteStore.Delta { reach(); return RemoteStore.Delta(emptyList(), emptyList(), cursor) }
        override suspend fun create(name: String, content: ByteArray, description: String): RemoteStore.RemoteFile {
            reach()
            return RemoteStore.RemoteFile("f${ids.incrementAndGet()}", name, description).also { files[it.id] = Stored(it, content) }
        }
        override suspend fun create(name: String, content: File) = create(name, content.readBytes())
        override suspend fun describe(id: String, description: String) = reach()
        override suspend fun read(id: String): ByteArray { reach(); return files.getValue(id).bytes }
        override suspend fun read(id: String, to: File) {
            synchronized(this) { if (downloadsLeft-- <= 0) reachable = false }
            reach()
            downloads.incrementAndGet()
            to.writeBytes(files.getValue(id).bytes)
        }
        override suspend fun delete(id: String) { reach(); files.remove(id) }
        override fun serverNow() = System.currentTimeMillis()
    }

    private companion object { const val PAGES = 24 }
}
