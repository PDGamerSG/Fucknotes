package com.example.fucknotes.desktop

import com.example.fucknotes.sync.Ancestor
import com.example.fucknotes.sync.Arrival
import com.example.fucknotes.sync.Base
import com.example.fucknotes.sync.FolderDoc
import com.example.fucknotes.sync.Kind
import com.example.fucknotes.sync.MediaRef
import com.example.fucknotes.sync.NoteDoc
import com.example.fucknotes.sync.WrongBytes
import com.example.fucknotes.sync.StateHash
import com.example.fucknotes.sync.sha256
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime

class FileLocalStoreTest {
    @get:Rule val temp = TemporaryFolder()

    private fun note(uid: String, title: String = uid) = NoteDoc(uid, title, updatedAt = 42)
    private fun base(rev: String, note: NoteDoc) = Base(rev, emptyList(), note.hash())
    private fun FileLocalStore.item(uid: String) = runBlocking { items().firstOrNull { it.uid == uid } }

    @Test
    fun restoresDocumentsBlobsAndBasesAcrossRestart() = runBlocking {
        val root = temp.newFolder().toPath()
        val store = FileLocalStore(root)
        val image = "image data".toByteArray()
        val ref = MediaRef(sha256(image), "png", "IMAGE")
        val download = Files.createTempFile(store.tempDir.toPath(), "download-", ".tmp")
        Files.write(download, image)
        store.addBlob(ref.sha256, download.toFile())
        assertFalse(Files.exists(download))
        val folder = FolderDoc("library", "Library")
        val note = NoteDoc("../note", title = "A note", media = listOf(ref), folderUid = folder.uid, updatedAt = 42, locked = true)
        val folderBase = Base("folder-r1", emptyList(), folder.hash())
        val noteBase = Base("note-r2", listOf(Ancestor("note-r1", StateHash("", ""))), note.hash())
        assertTrue(store.apply(folder, folderBase, null))
        assertTrue(store.apply(note, noteBase, null))
        assertNull("A version from the account is not an edit", withTimeoutOrNull(100) { store.changes().first() })

        val reopened = FileLocalStore(root)
        assertEquals(listOf(folder), reopened.index.value.folders)
        assertEquals(listOf("A note"), reopened.index.value.notes.map { it.title })
        val item = reopened.items().first { it.kind == Kind.NOTE }
        assertEquals(noteBase, item.base)
        assertEquals(item.stamp, item.syncedStamp)
        val newBase = Base("note-r3", listOf(Ancestor("note-r2", StateHash("", ""))), note.hash())
        reopened.markSynced(Kind.NOTE, note.uid, checkNotNull(item.stamp), newBase)
        val newItem = FileLocalStore(root).items().first { it.kind == Kind.NOTE }
        assertEquals(newBase, newItem.base)
        assertEquals(item.stamp, newItem.stamp)
        assertTrue(item.locked)
        assertEquals(note, reopened.load(Kind.NOTE, note.uid)?.doc)
        assertEquals(ref.sha256, reopened.blob(ref)?.name)
        assertArrayEquals(image, reopened.blob(ref)?.readBytes())
        assertFalse(reopened.applyRemoval(Kind.NOTE, note.uid, "old"))
        assertTrue(reopened.applyRemoval(Kind.NOTE, note.uid, item.stamp))
        assertTrue(FileLocalStore(root).index.value.notes.isEmpty())
    }

    @Test
    fun skipsInvalidDiskEntriesKeepsThemAndAcceptsRemoteReplacement() = runBlocking {
        val root = temp.newFolder().toPath()
        val store = FileLocalStore(root)
        val bad = NoteDoc("bad")
        val good = NoteDoc("good")
        assertTrue(store.apply(bad, base("r1", good), null))
        assertTrue(store.apply(good, base("r1", good), null))
        val items = root.resolve("items")
        Files.writeString(items.resolve("note.${sha256(bad.uid)}.json"), "{\"base\":")
        Files.writeString(items.resolve("leftover.tmp"), "{}")
        Files.writeString(items.resolve("bad-schema.json"), "{}")
        val reopened = FileLocalStore(root)
        assertEquals(listOf("good"), reopened.index.value.notes.map { it.uid })
        assertTrue(reopened.apply(bad, base("r1", bad), null))
        assertFalse(reopened.apply(bad.copy(title = "stale"), base("r1", bad), null))
        assertEquals(bad, reopened.load(Kind.NOTE, bad.uid)?.doc)
        assertEquals("What could not be read is kept", 1, Files.list(root.resolve("damaged")).use { it.count() })
    }

    @Test
    fun knowsWhatHasYetToComeAndSaysHowFarEachNoteIs() = runBlocking {
        val root = temp.newFolder().toPath()
        val store = FileLocalStore(root)
        val pages = List(3) { "page $it".toByteArray() }
        val media = pages.mapIndexed { i, it -> MediaRef(sha256(it), "png", "IMAGE", pageIndex = i) }
        val pdf = NoteDoc("pdf", type = "NOTEBOOK", media = media, updatedAt = 1)
        val newer = NoteDoc("newer", media = listOf(MediaRef(sha256("photo"), "png", "IMAGE")), updatedAt = 9)
        for (note in listOf(pdf, newer)) assertTrue(store.apply(note, base("r1", note), null))
        assertEquals("Newest note first, then page by page", newer.media.map { it.sha256 } + media.map { it.sha256 }, store.missingBlobs())
        suspend fun arrive(bytes: ByteArray) = store.addBlob(sha256(bytes), Files.write(store.tempDir.toPath().resolve("part"), bytes).toFile())
        arrive(pages[0])
        assertEquals(Arrival(2, 3), store.arriving.first { it.notes["pdf"]?.missing == 2 }.notes["pdf"])
        assertEquals(setOf(media[0].sha256), store.syncedBlobs())
        assertTrue(store.awaits(media[1].sha256))
        assertFalse(store.awaits(sha256("nobody names this")))

        // Started again, with one file that a crash left empty and one that went bad.
        arrive(pages[1]); arrive(pages[2])
        store.close()
        Files.write(root.resolve("blobs").resolve(media[0].sha256), ByteArray(0))
        Files.writeString(root.resolve("blobs").resolve(media[1].sha256), "damaged")
        val again = FileLocalStore(root)
        assertEquals(listOf(newer.media[0].sha256, media[0].sha256), again.missingBlobs())
        assertNull(again.blob(media[1]))
        assertEquals(listOf(newer.media[0].sha256, media[0].sha256, media[1].sha256), again.missingBlobs())
        assertEquals("damaged", Files.readString(Files.list(root.resolve("damaged")).use { it.toList() }.single()))
        assertEquals(pdf, again.load(Kind.NOTE, "pdf")?.doc)
        assertEquals(setOf(media[2].sha256), again.syncedBlobs())
        assertTrue(again.bytesUsed() > 0)
        again.close()
    }

    @Test
    fun rejectsBadDownloadsAndTreatsCorruptSavedBlobAsMissing() = runBlocking {
        val root = temp.newFolder().toPath()
        val store = FileLocalStore(root)
        val ref = MediaRef(sha256("expected"), "png", "IMAGE")
        val download = Files.writeString(store.tempDir.toPath().resolve("partial"), "wrong")
        assertTrue(runCatching { store.addBlob(ref.sha256, download.toFile()) }.exceptionOrNull() is WrongBytes)
        assertNull(store.blob(ref))
        Files.writeString(download, "expected")
        store.addBlob(ref.sha256, download.toFile())
        Files.writeString(root.resolve("blobs").resolve(ref.sha256), "broken")
        assertNull(FileLocalStore(root).blob(ref))
    }

    @Test
    fun itemsOf130LoadAndDoNotLookEdited() = runBlocking {
        val root = temp.newFolder().toPath()
        val note = note("old", "Written by 1.3.0")
        write130(root, note, "r9")
        val store = FileLocalStore(root)
        val item = checkNotNull(store.item("old"))
        assertEquals("s-old", item.stamp)
        assertEquals("s-old", item.syncedStamp)
        assertEquals("r9", item.base?.rev)
        assertEquals(0, store.pending.value)
        assertEquals(note, store.load(Kind.NOTE, "old")?.doc)
    }

    @Test
    fun anEditIsApartFromTheSyncedStampAndSurvivesARestart() = runBlocking {
        val root = temp.newFolder().toPath()
        val store = FileLocalStore(root)
        val note = note("a")
        store.apply(note, base("r1", note), null)
        val synced = checkNotNull(store.item("a")).stamp
        store.edit(listOf("a")) { it.copy(title = "Edited") }
        for (each in listOf(store, FileLocalStore(root))) {
            val item = checkNotNull(each.item("a"))
            assertNotEquals(synced, item.stamp)
            assertEquals(synced, item.syncedStamp)
            assertEquals("r1", item.base?.rev)
            assertEquals(1, each.pending.value)
        }
        assertFalse("An edit is never overwritten", store.apply(note, base("r2", note), synced))

        // The first edit is up; a second one was made meanwhile.
        val sent = checkNotNull(store.item("a")).stamp
        store.edit(listOf("a")) { it.copy(title = "Edited again") }
        store.markSynced(Kind.NOTE, "a", checkNotNull(sent), base("r2", note))
        val item = checkNotNull(store.item("a"))
        assertEquals(sent, item.syncedStamp)
        assertNotEquals(sent, item.stamp)
        assertEquals("Edited again", (store.load(Kind.NOTE, "a")?.doc as NoteDoc).title)
    }

    @Test
    fun newNotesHaveNoBaseAndDeletionsAreRecordedOnlyForKnownNotes() = runBlocking {
        val root = temp.newFolder().toPath()
        val store = FileLocalStore(root)
        store.save(note("fresh"), create = true)
        assertNull(store.item("fresh")?.base)
        assertNull(store.item("fresh")?.syncedStamp)
        val known = note("known")
        store.apply(known, base("r1", known), null)
        store.remove(Kind.NOTE, listOf("fresh", "known"))
        assertNull(store.item("fresh"))
        for (each in listOf(store, FileLocalStore(root))) {
            val item = checkNotNull(each.item("known"))
            assertNull(item.stamp)
            assertTrue(item.removedByUser)
            assertTrue(each.index.value.notes.isEmpty())
            assertNull(each.load(Kind.NOTE, "known"))
        }
        assertNull("A deleted note does not come back through a late save", store.save(known))
        store.forget(Kind.NOTE, "known")
        assertNull(FileLocalStore(root).item("known"))
    }

    @Test
    fun aNoteDeletedWhileItsFirstVersionIsOnItsWayIsDeletedEverywhere() = runBlocking {
        val store = FileLocalStore(temp.newFolder().toPath())
        val stamp = checkNotNull(store.save(note("n"), create = true))
        store.remove(Kind.NOTE, listOf("n"))
        store.markSynced(Kind.NOTE, "n", stamp, base("r1", note("n")))
        val item = checkNotNull(store.item("n"))
        assertTrue(item.removedByUser)
        assertEquals("r1", item.base?.rev)
    }

    @Test
    fun theIndexIsOnlyTrustedForFilesThatAreAsItKnewThem() = runBlocking {
        val root = temp.newFolder().toPath()
        FileLocalStore(root).use { store -> for (uid in listOf("a", "b", "c")) store.save(note(uid), create = true) }
        assertTrue(Files.exists(root.resolve("index.json")))
        write130(root, note("b", "Changed behind its back"), "r1")
        Files.setLastModifiedTime(root.resolve("items/note.${sha256("b")}.json"), FileTime.fromMillis(1_700_000_000_000))
        Files.delete(root.resolve("items/note.${sha256("c")}.json"))
        FileLocalStore(root).use { store ->
            assertEquals(mapOf("a" to "a", "b" to "Changed behind its back"), store.index.value.notes.associate { it.uid to it.title })
        }
        Files.writeString(root.resolve("index.json"), "{ not an index")
        assertEquals(2, FileLocalStore(root).index.value.notes.size)
    }

    @Test
    fun mediaIsKeptWhileANoteNamesIt() = runBlocking {
        val root = temp.newFolder().toPath()
        val store = FileLocalStore(root)
        val used = store.addMedia("used".toByteArray())
        val unused = store.addMedia("unused".toByteArray())
        assertEquals(sha256("used"), used)
        store.save(note("n").copy(media = listOf(MediaRef(used, "png", "IMAGE"))), create = true)
        val later = System.currentTimeMillis() + 8L * 24 * 60 * 60 * 1000
        assertEquals("A week passes first", 0, store.clearUnusedMedia())
        assertEquals(1, store.clearUnusedMedia(later))
        assertNotNull(store.blob(MediaRef(used, "png", "IMAGE")))
        assertNull(store.blob(MediaRef(unused, "png", "IMAGE")))
    }

    @Test
    fun wordsAreFoundWithoutOpeningNotesAndNeverInLockedOnes() = runBlocking {
        val root = temp.newFolder().toPath()
        FileLocalStore(root).use { store ->
            store.save(note("open").copy(body = "The painted Tide gauge"), create = true)
            store.save(note("shut").copy(body = "tide of secrets", locked = true), create = true)
        }
        val store = FileLocalStore(root)
        store.words.prepare(store.index.value.notes)
        assertTrue(store.words.contains("open", "tide"))
        assertFalse(store.words.contains("shut", "tide"))
        assertEquals("", store.index.value.notes.first { it.uid == "shut" }.snippet)
        store.edit(listOf("open")) { it.copy(locked = true) }
        assertFalse(store.words.contains("open", "tide"))
    }
}

/** A file as the 1.3.0 app left it. */
/** [whole] is the version in the account, where 1.3.0 could store less of it. */
internal fun write130(root: Path, note: NoteDoc, rev: String, whole: NoteDoc = note) {
    val items = Files.createDirectories(root.resolve("items"))
    val hash = whole.hash()
    Files.writeString(
        items.resolve("note.${sha256(note.uid)}.json"),
        """{"base":{"rev":"$rev","ancestors":[],"hash":{"content":"${hash.content}","meta":"${hash.meta}"}},"note":${desktopJson.encodeToString(note)},"stamp":"s-${note.uid}"}""",
    )
}
