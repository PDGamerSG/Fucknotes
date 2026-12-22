package com.example.fucknotes.desktop

import com.example.fucknotes.desktop.library.Library
import com.example.fucknotes.desktop.library.NoteDraft
import com.example.fucknotes.desktop.library.NotePositions
import com.example.fucknotes.desktop.library.Place
import com.example.fucknotes.desktop.library.SortOrder
import com.example.fucknotes.desktop.library.shelf
import com.example.fucknotes.sync.Kind
import com.example.fucknotes.sync.NoteDoc
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files

class LibraryTest {
    @get:Rule val temp = TemporaryFolder()
    private var clock = 1_000L
    private fun library() = Library(FileLocalStore(temp.newFolder().toPath())) { ++clock }
    private fun Library.shown(sort: SortOrder = SortOrder.MANUAL, place: Place = Place.All) = index.value.shelf(place, sort).map { it.title }

    @Test
    fun sortsAsAndroidDoesWithPinnedNotesFirst() = runBlocking {
        val library = library()
        val uids = listOf("b", "a", "c").map { library.create(NoteDraft("TEXT", it)) }
        assertEquals(listOf("b", "a", "c"), library.shown())
        assertEquals(listOf("c", "a", "b"), library.shown(SortOrder.CREATED_DESC))
        assertEquals(listOf("a", "b", "c"), library.shown(SortOrder.TITLE_ASC))
        library.setPinned(listOf(uids[2]), true)
        assertEquals(listOf("c", "b", "a"), library.shown())
        library.rename(uids[0], "bb")
        assertEquals(listOf("c", "bb", "a"), library.shown(SortOrder.UPDATED_DESC))
    }

    @Test
    fun aDragWritesAsFewNotesAsItCan() = runBlocking {
        val library = library()
        val uids = listOf("a", "b", "c", "d").map { library.create(NoteDraft("TEXT", it)) }
        val dates = library.index.value.notes.associate { it.uid to it.updatedAt }
        val stamps = { library.index.value.notes.associate { it.uid to it.stamp } }
        val before = stamps()
        library.reorder(uids[3], uids[0], library.index.value.shelf(Place.All, SortOrder.MANUAL), manual = true)
        assertEquals(listOf("d", "a", "b", "c"), library.shown())
        assertEquals(1, before.count { stamps()[it.key] != it.value })
        assertEquals("Moving is not editing", dates, library.index.value.notes.associate { it.uid to it.updatedAt })
        // Shown by title, and then dragged: what is on screen becomes the manual order.
        library.reorder(uids[2], uids[0], library.index.value.shelf(Place.All, SortOrder.TITLE_ASC), manual = false)
        assertEquals(listOf("c", "a", "b", "d"), library.shown())
        // Neighbours created a millisecond apart leave no room between them.
        library.reorder(uids[3], uids[1], library.index.value.shelf(Place.All, SortOrder.MANUAL), manual = true)
        assertEquals(listOf("c", "a", "d", "b"), library.shown())
    }

    @Test
    fun positionsRiseAndTheLongestRunStays() {
        val random = kotlin.random.Random(3)
        repeat(500) {
            val positions = List(random.nextInt(1, 12)) { random.nextLong(-50, 50) }
            val moved = NotePositions.inOrder(positions)
            val result = positions.mapIndexed { i, p -> moved[i] ?: p }
            assertTrue("$positions -> $result", result.zipWithNext().all { (a, b) -> a < b })
        }
        assertEquals(setOf(0), NotePositions.inOrder(listOf(900L, 100L, 200L, 300L)).keys)
    }

    @Test
    fun foldersNestThreeDeepAndNeverIntoThemselves() = runBlocking {
        val library = library()
        val a = checkNotNull(library.createFolder("a", null))
        val b = checkNotNull(library.createFolder("b", a))
        val c = checkNotNull(library.createFolder("c", b))
        assertNull(library.createFolder("d", c))
        assertFalse(library.canMoveFolder(a, c))
        val e = checkNotNull(library.createFolder("e", null))
        assertFalse(library.canMoveFolder(a, e))
        assertTrue(library.canMoveFolder(b, e))
        library.moveFolder(b, e)
        assertEquals(e, library.index.value.folders.first { it.uid == b }.parentUid)
    }

    @Test
    fun actionsOnAnOpenNoteGoThroughItsEditor() = runBlocking {
        val library = library()
        val uid = library.create(NoteDraft("TEXT", "Open"))
        val session = checkNotNull(library.open(uid))
        session.edit { it.copy(body = "typed") }
        library.setPinned(listOf(uid), true)
        library.addTag(listOf(uid), "#Field ")
        library.addTag(listOf(uid), "field")
        assertEquals("typed", session.note.value.body)
        assertTrue(session.note.value.pinned)
        val saved = library.store.load(Kind.NOTE, uid)?.doc as NoteDoc
        assertEquals("typed" to listOf("Field"), saved.body to saved.tags)
        val copy = checkNotNull(library.duplicate(uid))
        assertEquals("Open (copy)", library.index.value.notes.first { it.uid == copy }.title)
        library.deleteForever(listOf(uid))
        assertTrue(session.gone.value)
        assertNull(library.open(uid))
    }

    @Test
    fun aFailedSaveKeepsTheWritingAndTriesAgain() = runBlocking {
        val root = temp.newFolder().toPath()
        val library = Library(FileLocalStore(root))
        val uid = library.create(NoteDraft("TEXT", "Full disk"))
        val session = checkNotNull(library.open(uid))
        val items = root.resolve("items")
        // A file where the folder was refuses every save, on Windows too.
        val aside = Files.move(items, root.resolve("items-aside"))
        Files.createFile(items)
        try {
            session.edit { it.copy(body = "precious") }
            assertTrue(runCatching { session.flush() }.isFailure)
            assertNotNull(session.failure.value)
            assertTrue(session.busy)
        } finally {
            Files.delete(items)
            Files.move(aside, items)
        }
        session.flush()
        assertNull(session.failure.value)
        assertEquals("precious", (library.store.load(Kind.NOTE, uid)?.doc as NoteDoc).body)
    }

    @Test
    fun theLocalLibraryJoinsAnAccountOnceWhateverHappensInBetween() = runBlocking {
        val local = library()
        val folder = checkNotNull(local.createFolder("Mine", null))
        val sha = local.store.addMedia("pic".toByteArray())
        local.create(NoteDraft("TEXT", "Local", folder, media = listOf(com.example.fucknotes.sync.MediaRef(sha, "png", "IMAGE"))))
        val account = library()
        account.create(NoteDraft("TEXT", "There before"))
        assertEquals(2, account.store.adopt(local.store))
        assertEquals("Again after a crash", 0, account.store.adopt(local.store))
        assertEquals(setOf("Local", "There before"), account.index.value.notes.map { it.title }.toSet())
        assertEquals(folder, account.index.value.notes.first { it.title == "Local" }.folderUid)
        assertNotNull(account.store.blob(com.example.fucknotes.sync.MediaRef(sha, "png", "IMAGE")))
    }
}
