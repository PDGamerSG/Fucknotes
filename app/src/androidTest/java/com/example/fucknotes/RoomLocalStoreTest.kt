package com.example.fucknotes

import android.net.Uri
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fucknotes.data.backup.BackupManager
import com.example.fucknotes.data.db.AppDatabase
import com.example.fucknotes.data.db.AttachmentEntity
import com.example.fucknotes.data.model.AttachmentType
import com.example.fucknotes.data.model.NoteType
import com.example.fucknotes.data.repo.NotesRepository
import com.example.fucknotes.sync.Arrival
import com.example.fucknotes.sync.Base
import com.example.fucknotes.sync.Doc
import com.example.fucknotes.sync.FolderDoc
import com.example.fucknotes.sync.Kind
import com.example.fucknotes.sync.MediaRef
import com.example.fucknotes.sync.NoteDoc
import com.example.fucknotes.sync.OpenNotes
import com.example.fucknotes.sync.RoomLocalStore
import com.example.fucknotes.sync.WrongBytes
import com.example.fucknotes.sync.mediaFile
import com.example.fucknotes.sync.sha256
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class RoomLocalStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
        .setDriver(BundledSQLiteDriver()).build()
    private val repo = NotesRepository(db)
    private val store = RoomLocalStore(context, db, OpenNotes())

    @After fun close() = db.close()

    @Test fun missingRowsAreFetchedAndOnlyUserDeletesBecomeTombstones() = runBlocking {
        val missing = repo.createNote(NoteType.TEXT, null, "Missing")
        val removed = repo.createNote(NoteType.TEXT, null, "Removed")
        val unsynced = repo.createNote(NoteType.TEXT, null, "Unsynced")
        store.items()
        val missingUid = uid(Kind.NOTE, missing)
        val removedUid = uid(Kind.NOTE, removed)
        val doc = store.load(Kind.NOTE, missingUid)!!.doc
        listOf(missingUid, removedUid).forEach { uid ->
            val local = store.load(Kind.NOTE, uid)!!
            store.markSynced(Kind.NOTE, uid, local.stamp, base(local.doc))
        }
        db.noteDao().deleteForever(listOf(missing))
        db.noteDao().moveToTrash(listOf(removed, unsynced), 1L)
        repo.purgeOldTrash()
        val found = store.items().associateBy { it.uid }
        assertNull(found.getValue(missingUid).stamp)
        assertFalse(found.getValue(missingUid).removedByUser)
        assertTrue(found.getValue(removedUid).removedByUser)
        assertNull(db.syncDao().item(Kind.NOTE.key, unsynced))
        assertTrue(store.apply(doc, base(doc), expectedStamp = null))
        assertNotEquals(missing, db.syncDao().itemByUid(Kind.NOTE.key, missingUid)!!.localId)
    }

    @Test fun syncKeepsNoteIdsReplacesLinksAndOnlyUnlinksUnusedMedia() = runBlocking {
        val folder = repo.createFolder("Parent", null)
        val note = repo.createNote(NoteType.TEXT, folder, "Before")
        val file = File.createTempFile("sync-test", ".png", context.cacheDir).apply { writeText("test media bytes") }
        try {
            repo.addAttachment(AttachmentEntity(noteId = note, path = file.path, type = AttachmentType.IMAGE))
            repo.addTagToNote(note, "Old")
            val duplicate = repo.duplicate(note)!!
            store.items()
            val uid = uid(Kind.NOTE, note)
            val before = store.load(Kind.NOTE, uid)!!
            val local = before.doc as NoteDoc
            assertEquals(uid(Kind.FOLDER, folder), local.folderUid)
            assertEquals(listOf("Old"), local.tags)
            assertEquals(sha256(file.readBytes()), local.media.single().sha256)
            val next = local.copy(title = "Remote", tags = listOf("Remote"), media = emptyList(), updatedAt = 123L)
            repo.rename(note, "Local edit")
            assertFalse(store.apply(next, base(next), before.stamp))
            val newer = store.load(Kind.NOTE, uid)!!
            assertTrue(store.apply(next, base(next), newer.stamp))
            assertEquals("Remote", repo.getNote(note)?.title)
            assertEquals(123L, repo.getNote(note)?.updatedAt)
            assertEquals(listOf("Remote"), db.tagDao().namesForNote(note))
            assertTrue(repo.attachmentsForNote(note).isEmpty())
            assertTrue(file.isFile)
            val restored = next.copy(media = local.media.map { it.copy(extension = "jpg") })
            assertTrue(store.apply(restored, base(restored), store.load(Kind.NOTE, uid)!!.stamp))
            assertEquals(file.path, repo.attachmentsForNote(note).single().path)
            assertEquals("jpg", (store.load(Kind.NOTE, uid)!!.doc as NoteDoc).media.single().extension)
            repo.deleteForever(listOf(duplicate))
            assertTrue(file.isFile)
            assertTrue(store.applyRemoval(Kind.NOTE, uid, store.load(Kind.NOTE, uid)!!.stamp))
            assertFalse(file.exists())
            assertNull(repo.getNote(note))
        } finally {
            file.delete()
        }
    }

    @Test fun deletingAFolderRemotelyDetachesBothNotesAndChildFolders() = runBlocking {
        val parent = repo.createFolder("Parent", null)
        val child = repo.createFolder("Child", parent)
        val note = repo.createNote(NoteType.TEXT, parent, "Note")
        store.items()
        val uid = uid(Kind.FOLDER, parent)
        val before = store.load(Kind.FOLDER, uid)!!
        repo.renameFolder(db.folderDao().getFolder(parent)!!, "Renamed")
        assertFalse(store.applyRemoval(Kind.FOLDER, uid, before.stamp))
        val after = store.load(Kind.FOLDER, uid)!!
        assertTrue(after.doc.updatedAt > before.doc.updatedAt)
        assertTrue(store.applyRemoval(Kind.FOLDER, uid, after.stamp))
        assertNull(repo.getNote(note)?.folderId)
        assertNull(db.folderDao().getFolder(child)?.parentId)
        assertNotNull(db.folderDao().getFolder(child))
        assertNull(db.folderDao().getFolder(parent))
    }

    @Test fun restoringBackupMarksAnEditAndDoesNotReuseAnotherNotesUid() = runBlocking {
        val id = repo.createNote(NoteType.TEXT, null, "Original")
        store.items()
        val uid = uid(Kind.NOTE, id)
        val original = store.load(Kind.NOTE, uid)!!
        store.markSynced(Kind.NOTE, uid, original.stamp, base(original.doc))
        val originalRow = repo.getNote(id)!!
        val dto = BackupManager.NoteDto(
            id, "From backup", "", "TEXT", "", "", null, 0, "PLAIN",
            false, false, false, null, null, originalRow.createdAt, originalRow.updatedAt,
            position = originalRow.position,
        )
        import(dto)
        val edited = store.items().single()
        assertEquals(uid, edited.uid)
        assertNotEquals(original.stamp, edited.stamp)
        assertNull(edited.syncedStamp)
        assertEquals("From backup", repo.getNote(id)?.title)
        assertFalse(store.apply(original.doc, base(original.doc), original.stamp))

        import(dto.copy(createdAt = dto.createdAt + 1, title = "Different note"))
        val other = store.items().single()
        assertNotEquals(uid, other.uid)
        assertNull(other.base)
        assertEquals("Different note", repo.getNote(id)?.title)
    }

    @Test fun accountChangesClearBasesWithoutChangingIds() = runBlocking {
        val folder = FolderDoc("folder-uid", "Synced")
        assertTrue(store.apply(folder, base(folder), expectedStamp = null))
        store.resetBases()
        val local = store.items().single()
        assertEquals(folder.uid, local.uid)
        assertNull(local.base)
        assertNull(local.syncedStamp)
    }

    @Test fun aNoteKeepsNamingPagesThatHaveYetToCome() = runBlocking {
        val bytes = List(3) { "page $it of the pdf".toByteArray() }
        val media = bytes.mapIndexed { page, it -> MediaRef(sha256(it), "png", "IMAGE", pageIndex = page, width = 595f, height = 842f) }
        val doc = NoteDoc("pdf", "Reader", "NOTEBOOK", pageCount = 3, media = media, createdAt = 1, updatedAt = 2)
        assertTrue(store.apply(doc, base(doc), expectedStamp = null))
        assertEquals(media.map { it.sha256 }, store.missingBlobs())
        assertEquals(doc.hash(), store.load(Kind.NOTE, "pdf")!!.doc.hash())
        val id = db.syncDao().itemByUid(Kind.NOTE.key, "pdf")!!.localId
        assertEquals(mapOf(id to Arrival(3, 3)), store.waiting.first())

        // Only one page comes before the user writes, sorts pages and makes a copy.
        arrive(bytes[1])
        assertEquals(mapOf(id to Arrival(2, 3)), store.waiting.first())
        repo.rename(id, "Written on")
        val copy = checkNotNull(repo.duplicate(id))
        assertEquals(media, (store.load(Kind.NOTE, "pdf")!!.doc as NoteDoc).media)
        assertEquals(2, repo.awaitedPictures(copy))

        // A newer version from another device drops the first page: that one is not wanted here any more.
        repo.deleteForever(listOf(copy))
        val shorter = doc.copy(media = media.drop(1), updatedAt = 9)
        assertTrue(store.apply(shorter, base(shorter), store.load(Kind.NOTE, "pdf")!!.stamp))
        assertEquals(listOf(media[2].sha256), store.missingBlobs())
        arrive(bytes[0])
        assertNull(db.mediaFile(media[0].sha256))
        try { store.addBlob(media[2].sha256, download("cut off".toByteArray())); fail("Wrong bytes were taken") } catch (_: WrongBytes) { }
        arrive(bytes[2])
        assertEquals(emptyList<String>(), store.missingBlobs())
        assertEquals(emptyMap<Long, Arrival>(), store.waiting.first())
        assertEquals(listOf("page 1 of the pdf", "page 2 of the pdf"), repo.attachmentsForNote(id).map { File(it.path).readText() })
        repo.deleteForever(listOf(id))
    }

    @Test fun aLostFileIsAskedForAgainAndOneThatIsHereAnywayIsUsed() = runBlocking {
        val bytes = "a drawing".toByteArray()
        val doc = NoteDoc("n", "N", media = listOf(MediaRef(sha256(bytes), "png", "IMAGE")), createdAt = 1, updatedAt = 1)
        store.apply(doc, base(doc), null)
        arrive(bytes)
        assertEquals(setOf(sha256(bytes)), store.syncedBlobs())
        val id = db.syncDao().itemByUid(Kind.NOTE.key, "n")!!.localId
        assertTrue(File(repo.attachmentsForNote(id).single().path).delete())

        // The next start of the app notices, and the note goes on naming the picture.
        val next = RoomLocalStore(context, db, OpenNotes())
        assertEquals(doc.media.map { it.sha256 }, next.missingBlobs())
        assertEquals(emptySet<String>(), next.syncedBlobs())
        assertEquals(doc.hash(), next.load(Kind.NOTE, "n")!!.doc.hash())

        // The user puts the same picture into another note, which the account does not know yet.
        val other = repo.createNote(NoteType.TEXT, null, "Other")
        val own = download(bytes).let { File(it.parentFile, "own.png").apply { it.renameTo(this) } }
        repo.addAttachment(AttachmentEntity(noteId = other, path = own.path, type = AttachmentType.IMAGE))
        next.items()
        next.load(Kind.NOTE, uid(Kind.NOTE, other))
        assertEquals(emptyList<String>(), next.missingBlobs())
        assertEquals(own.path, repo.attachmentsForNote(id).single().path)
        repo.deleteForever(listOf(id, other))
        assertFalse(own.exists())
    }

    @Test fun picturesOfNotesTheAccountDoesNotKnowAreNotOffered() = runBlocking {
        val file = download("private".toByteArray())
        val id = repo.createNote(NoteType.TEXT, null, "Locked")
        repo.addAttachment(AttachmentEntity(noteId = id, path = file.path, type = AttachmentType.IMAGE))
        store.items()
        store.load(Kind.NOTE, uid(Kind.NOTE, id))
        assertEquals(emptySet<String>(), store.syncedBlobs())
        repo.deleteForever(listOf(id))
    }

    @Test fun aBackupRemembersWhatHadYetToCome() = runBlocking {
        val bytes = "late".toByteArray()
        val doc = NoteDoc("late", "Late", media = listOf(MediaRef(sha256(bytes), "png", "IMAGE")), createdAt = 1, updatedAt = 1)
        store.apply(doc, base(doc), null)
        val file = File.createTempFile("sync-backup", ".zip", context.cacheDir)
        val fresh = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).setDriver(BundledSQLiteDriver()).build()
        try {
            BackupManager(context, db).exportTo(Uri.fromFile(file))
            BackupManager(context, fresh).importFrom(Uri.fromFile(file))
            val restored = RoomLocalStore(context, fresh, OpenNotes())
            assertEquals(listOf(sha256(bytes)), restored.missingBlobs())
        } finally {
            fresh.close()
            file.delete()
        }
    }

    private fun download(bytes: ByteArray) = File.createTempFile("test", ".part", store.tempDir).apply { writeBytes(bytes) }
    private suspend fun arrive(bytes: ByteArray) = store.addBlob(sha256(bytes), download(bytes))

    private suspend fun uid(kind: Kind, id: Long) = db.syncDao().item(kind.key, id)!!.uid

    private fun base(doc: Doc) = Base("test-revision", emptyList(), doc.hash())

    private suspend fun import(note: BackupManager.NoteDto) {
        val file = File.createTempFile("sync-backup", ".zip", context.cacheDir)
        try {
            ZipOutputStream(file.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("data.json"))
                zip.write(Json.encodeToString(BackupManager.Payload(notes = listOf(note))).toByteArray())
                zip.closeEntry()
            }
            BackupManager(context, db).importFrom(Uri.fromFile(file))
        } finally {
            file.delete()
        }
    }
}
