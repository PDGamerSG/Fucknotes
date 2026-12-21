package com.example.fucknotes.desktop

import com.example.fucknotes.sync.StateHash
import com.example.fucknotes.sync.Ancestor
import com.example.fucknotes.sync.Base
import com.example.fucknotes.sync.FolderDoc
import com.example.fucknotes.sync.Kind
import com.example.fucknotes.sync.MediaRef
import com.example.fucknotes.sync.NoteDoc
import com.example.fucknotes.sync.sha256
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files

class FileLocalStoreTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun restoresDocumentsBlobsAndBasesAcrossRestart() = runTest {
        val root = temp.newFolder().toPath()
        val store = FileLocalStore(root)
        val image = "image data".toByteArray()
        val ref = MediaRef(sha256(image), "png", "IMAGE")
        val download = Files.createTempFile(store.tempDir.toPath(), "download-", ".tmp")
        Files.write(download, image)
        store.addBlob(ref, download.toFile())
        assertFalse(Files.exists(download))
        val folder = FolderDoc("library", "Library")
        val note = NoteDoc("../note", title = "A note", media = listOf(ref), folderUid = folder.uid,
            updatedAt = 42, locked = true)
        val folderBase = Base("folder-r1", emptyList(), folder.hash())
        val noteBase = Base("note-r2", listOf(Ancestor("note-r1", StateHash("", ""))), note.hash())
        assertTrue(store.apply(folder, folderBase, null))
        assertTrue(store.apply(note, noteBase, null))
        assertTrue(store.changes().toList().isEmpty())

        val reopened = FileLocalStore(root)
        assertEquals(LibraryIndex(listOf(note), listOf(folder)), reopened.index.value)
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
    fun skipsInvalidDiskEntriesAndAcceptsRemoteReplacement() = runTest {
        val root = temp.newFolder().toPath()
        val store = FileLocalStore(root)
        val bad = NoteDoc("bad")
        val good = NoteDoc("good")
        val base = Base("r1", emptyList(), good.hash())
        assertTrue(store.apply(bad, base, null))
        assertTrue(store.apply(good, base, null))
        val items = root.resolve("items")
        Files.writeString(items.resolve("note.${sha256(bad.uid)}.json"), "{\"base\":")
        Files.writeString(items.resolve("leftover.tmp"), "{}")
        Files.writeString(items.resolve("bad-schema.json"), "{}")
        val reopened = FileLocalStore(root)
        assertEquals(listOf(good), reopened.index.value.notes)
        assertTrue(reopened.apply(bad, base, null))
        assertFalse(reopened.apply(bad.copy(title = "stale"), base, null))
        assertEquals(bad, reopened.load(Kind.NOTE, bad.uid)?.doc)
    }

    @Test
    fun rejectsBadDownloadsAndTreatsCorruptSavedBlobAsMissing() = runTest {
        val root = temp.newFolder().toPath()
        val store = FileLocalStore(root)
        val ref = MediaRef(sha256("expected"), "png", "IMAGE")
        val download = Files.writeString(store.tempDir.toPath().resolve("partial"), "wrong")
        assertTrue(runCatching { store.addBlob(ref, download.toFile()) }.isFailure)
        assertNull(store.blob(ref))
        Files.writeString(download, "expected")
        store.addBlob(ref, download.toFile())
        Files.writeString(root.resolve("blobs").resolve(ref.sha256), "broken")
        assertNull(FileLocalStore(root).blob(ref))
    }
}
