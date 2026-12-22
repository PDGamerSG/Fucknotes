package com.example.fucknotes.desktop

import com.example.fucknotes.desktop.library.Library
import com.example.fucknotes.desktop.library.NoteDraft
import com.example.fucknotes.sync.DeviceInfo
import com.example.fucknotes.sync.DriveRemote
import com.example.fucknotes.sync.FakeDrive
import com.example.fucknotes.sync.FolderDoc
import com.example.fucknotes.sync.Kind
import com.example.fucknotes.sync.LocalStore
import com.example.fucknotes.sync.MediaRef
import com.example.fucknotes.sync.MemoryStore
import com.example.fucknotes.sync.NoteDoc
import com.example.fucknotes.sync.SyncEngine
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.random.Random

/** The real engine and the real wire format; only Google is made up. */
class DesktopSyncTest {
    @get:Rule val temp = TemporaryFolder()
    private val drive = FakeDrive()

    @After fun stop() = drive.close()

    private fun engine(store: LocalStore, name: String) =
        SyncEngine(store, DriveRemote(DriveRemote.Tokens { "me" }, drive.url), DeviceInfo(name, name, "macos"))

    private inner class Desktop(val name: String) {
        val store = FileLocalStore(temp.newFolder(name).toPath())
        val library = Library(store)
        val engine = engine(store, name)
        fun titles() = store.index.value.notes.map { it.title }.sorted()
        suspend fun note(uid: String) = store.load(Kind.NOTE, uid)?.doc as NoteDoc?
    }

    private suspend fun settle(vararg engines: SyncEngine) = repeat(3) { engines.forEach { it.syncOnce() } }
    private fun versions() = drive.files("me").filter { it.name.startsWith("note.") || it.name.startsWith("folder.") }

    @Test
    fun firstStartAfter130UploadsNothing() = runBlocking {
        val tablet = MemoryStore()
        val tabletEngine = engine(tablet, "tablet")
        repeat(5) { tablet.put(NoteDoc("n$it", "Note $it", updatedAt = 10L + it)) }
        tabletEngine.syncOnce()
        // What 1.3.0 had on disk when it last ran: the same versions, in its own format.
        val root = temp.newFolder("upgraded").toPath()
        tablet.items().forEach { write130(root, checkNotNull(tablet.note(it.uid)), checkNotNull(it.base).rev) }
        val before = versions().map { it.id }
        val desktop = FileLocalStore(root)
        val engine = engine(desktop, "mac")
        engine.syncOnce()
        engine.syncOnce()
        assertEquals("No note was written or replaced", before, versions().map { it.id })
        assertEquals(5, desktop.index.value.notes.size)

        // From here on it is a full device.
        Library(desktop).rename("n0", "Renamed on the Mac")
        settle(engine, tabletEngine)
        assertEquals("Renamed on the Mac", tablet.note("n0")?.title)
    }

    @Test
    fun pagesThat130LeftOutComeBackAndNoEditTakesThemFromTheAccount() = runBlocking {
        val tablet = MemoryStore()
        val tabletEngine = engine(tablet, "tablet")
        val media = List(3) { page -> MediaRef(tablet.addMedia("page $page".toByteArray()), "png", "IMAGE", pageIndex = page) }
        for (uid in listOf("read", "edited")) tablet.put(NoteDoc(uid, uid, "NOTEBOOK", pageCount = 3, media = media, updatedAt = 10))
        tabletEngine.syncOnce()
        val root = temp.newFolder("shortened").toPath()
        tablet.items().forEach { item ->
            val whole = checkNotNull(tablet.note(item.uid))
            write130(root, whole.copy(media = media - media[1]), checkNotNull(item.base).rev, whole)
        }
        val desktop = FileLocalStore(root)
        // Written on before the new version had a chance to look at the account.
        Library(desktop).change(listOf("edited")) { it.copy(body = "Written on the Mac") }
        val engine = engine(desktop, "mac")
        settle(engine, tabletEngine)
        Library(desktop).change(listOf("read")) { it.copy(body = "Read, then written on") }
        settle(engine, tabletEngine)

        assertEquals("Read, then written on", tablet.note("read")?.body)
        assertEquals("The page is back before an edit goes up", media, tablet.note("read")?.media)
        val notes = tablet.items().mapNotNull { tablet.note(it.uid) }
        assertTrue("The edit is kept", notes.any { it.body == "Written on the Mac" })
        assertTrue("So are all the pages", notes.any { it.uid != "read" && it.media == media })
        assertEquals(emptyList<String>(), desktop.missingBlobs())
        desktop.close()
    }

    @Test
    fun twoDesktopsAndATabletSeeEachOthersWork() = runBlocking {
        val mac = Desktop("mac"); val pc = Desktop("pc")
        val tablet = MemoryStore(); val tabletEngine = engine(tablet, "tablet")
        val folder = checkNotNull(mac.library.createFolder("Fieldwork", null))
        val uid = mac.library.create(NoteDraft("TEXT", "Brief", folder, body = "Meet at the jetty"))
        val picture = mac.store.addMedia("a picture".toByteArray())
        val book = mac.library.create(NoteDraft("NOTEBOOK", "Survey", pageCount = 3))
        mac.library.change(listOf(book)) { it.copy(media = listOf(com.example.fucknotes.sync.MediaRef(picture, "png", "IMAGE", pageIndex = 0, width = 9f, height = 9f))) }
        settle(mac.engine, pc.engine, tabletEngine)
        assertEquals(listOf("Brief", "Survey"), pc.titles())
        assertEquals(folder, pc.store.index.value.notes.first { it.uid == uid }.folderUid)
        assertEquals("a picture", tablet.media(picture)?.decodeToString())
        assertEquals("Fieldwork", tablet.folders.single().name)

        pc.library.setPinned(listOf(uid), true)
        tablet.edit(uid) { copy(body = "Meet at the east jetty", updatedAt = updatedAt + 5) }
        settle(pc.engine, tabletEngine, mac.engine)
        val merged = checkNotNull(mac.note(uid))
        assertTrue(merged.pinned)
        assertEquals("Meet at the east jetty", merged.body)
        assertEquals(0, mac.store.pending.value + pc.store.pending.value)
    }

    @Test
    fun bothSidesOfAConflictAreKept() = runBlocking {
        val mac = Desktop("mac"); val pc = Desktop("pc")
        val uid = mac.library.create(NoteDraft("TEXT", "Plan", body = "first"))
        settle(mac.engine, pc.engine)
        // Both offline.
        mac.library.change(listOf(uid)) { it.copy(body = "from the Mac") }
        pc.library.change(listOf(uid)) { it.copy(body = "from the PC") }
        settle(mac.engine, pc.engine)
        for (desktop in listOf(mac, pc)) {
            val bodies = desktop.store.index.value.notes.map { desktop.note(it.uid)!!.body }.sorted()
            assertEquals(listOf("from the Mac", "from the PC"), bodies)
        }
    }

    @Test
    fun deletionsSpreadButNotOverNewWriting() = runBlocking {
        val mac = Desktop("mac"); val pc = Desktop("pc")
        val gone = mac.library.create(NoteDraft("TEXT", "Gone"))
        val kept = mac.library.create(NoteDraft("TEXT", "Kept", body = "old"))
        settle(mac.engine, pc.engine)
        mac.library.trash(listOf(gone, kept))
        settle(mac.engine, pc.engine)
        mac.library.emptyTrash()
        pc.library.change(listOf(kept)) { it.copy(body = "new writing", deletedAt = null) }
        settle(mac.engine, pc.engine)
        assertEquals(listOf("Kept"), mac.titles())
        assertEquals(listOf("Kept"), pc.titles())
        assertEquals("new writing", mac.note(kept)?.body)
    }

    @Test
    fun deletingAFolderKeepsItsNotes() = runBlocking {
        val mac = Desktop("mac"); val tablet = MemoryStore(); val tabletEngine = engine(tablet, "tablet")
        val outer = checkNotNull(mac.library.createFolder("Outer", null))
        val inner = checkNotNull(mac.library.createFolder("Inner", outer))
        mac.library.create(NoteDraft("TEXT", "Inside", inner))
        settle(mac.engine, tabletEngine)
        assertEquals(2, tablet.folders.size)
        mac.library.deleteFolder(outer)
        settle(mac.engine, tabletEngine)
        assertTrue(tablet.folders.isEmpty())
        assertEquals("Inside", tablet.notes.single().title)
        assertTrue(mac.store.index.value.folders.isEmpty())
    }

    @Test
    fun anOpenCleanNoteIsRefreshedInPlaceAndAnUnsavedOneIsLeftAlone() = runBlocking {
        val mac = Desktop("mac"); val pc = Desktop("pc")
        val uid = mac.library.create(NoteDraft("TEXT", "Shared", body = "one"))
        settle(mac.engine, pc.engine)
        val session = checkNotNull(mac.library.open(uid))
        pc.library.change(listOf(uid)) { it.copy(body = "two") }
        settle(pc.engine, mac.engine)
        assertEquals("two", session.note.value.body)
        assertEquals(1, session.generation.value)
        assertFalse("A text field still showing version one", session.edit(from = 0) { it.copy(body = "one, typed on") })
        assertEquals("two", session.note.value.body)

        pc.library.change(listOf(uid)) { it.copy(body = "three") }
        pc.engine.syncOnce()
        assertTrue(session.edit(from = 1) { it.copy(body = "two and mine") })
        assertTrue(session.busy)
        mac.engine.syncOnce()
        assertEquals("two and mine", session.note.value.body)
        session.flush()
        settle(mac.engine, pc.engine)
        val bodies = mac.store.index.value.notes.map { mac.note(it.uid)!!.body }.sorted()
        assertEquals(listOf("three", "two and mine"), bodies)
    }

    @Test
    fun savesAfterAPauseAndTheRunningEngineSendsIt() = runBlocking {
        val mac = Desktop("mac")
        val uid = mac.library.create(NoteDraft("TEXT", "Live"))
        val running = launch { mac.engine.run() }
        val session = checkNotNull(mac.library.open(uid))
        repeat(5) { i -> session.edit { it.copy(body = it.body + i) }; delay(20) }
        withTimeout(10_000) { session.unsaved.first { !it } }
        assertEquals("01234", mac.note(uid)?.body)
        withTimeout(10_000) { mac.store.pending.first { it == 0 } }
        session.editLater(0) { it.copy(body = "worked out late") }
        mac.library.close(uid)
        assertEquals("worked out late", mac.note(uid)?.body)
        assertFalse(session.edit(0) { it.copy(body = "after closing") })
        running.cancelAndJoin()
    }

    @Test
    fun randomWorkOnThreeDevicesEndsLevelAndLosesNoWriting() = runBlocking {
        for (seed in 0 until (System.getenv("SYNC_SEEDS")?.toInt() ?: 6)) {
            val random = Random(seed)
            val token = "seed$seed"
            fun engineOf(store: LocalStore, name: String) =
                SyncEngine(store, DriveRemote(DriveRemote.Tokens { token }, drive.url), DeviceInfo(name, name, "macos"))
            val desktops = List(2) { Library(FileLocalStore(temp.newFolder("r$seed-$it").toPath())) }
            val tablet = MemoryStore()
            val engines = desktops.mapIndexed { i, d -> engineOf(d.store, "d$i") } + engineOf(tablet, "tablet")
            val written = HashSet<String>()
            repeat(60) { step ->
                val desktop = desktops.random(random)
                val uid = desktop.index.value.notes.randomOrNull(random)?.uid
                val line = "w$step"
                when (random.nextInt(9)) {
                    0, 1 -> { desktop.create(NoteDraft("TEXT", "n$step", body = line)); written += line }
                    2, 3 -> uid?.let { desktop.open(it)?.edit { n -> n.copy(body = n.body + " " + line) }; written += line }
                    4 -> uid?.let { desktop.setArchived(listOf(it), random.nextBoolean()) }
                    5 -> tablet.notes.randomOrNull(random)?.let { n -> tablet.edit(n.uid) { copy(body = "$body $line", updatedAt = System.currentTimeMillis()) }; written += line }
                    6 -> uid?.let { desktop.close(it) }
                    else -> engines.random(random).let { runCatching { it.syncOnce() } }
                }
            }
            desktops.forEach { it.flush() }
            repeat(6) { engines.forEach { it.syncOnce() } }
            val states = desktops.map { d -> d.index.value.notes.associate { it.uid to (d.store.load(Kind.NOTE, it.uid)!!.doc as NoteDoc).hash() } } +
                tablet.notes.associate { it.uid to it.hash() }
            assertEquals("seed $seed", states[0], states[1])
            assertEquals("seed $seed", states[0], states[2])
            val all = tablet.notes.flatMapTo(HashSet()) { it.body.split(' ') }
            assertEquals("seed $seed", emptySet<String>(), written - all)
        }
    }
}
