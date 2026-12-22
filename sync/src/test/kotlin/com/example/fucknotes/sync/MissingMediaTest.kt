package com.example.fucknotes.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.net.SocketException
import kotlin.random.Random

/** Pictures and recordings that are on their way, broken off, lost, or do not fit. */
class MissingMediaTest {
    private val drive = FakeDrive()
    @After fun stop() = drive.close()

    private fun engine(store: MemoryStore, name: String) = SyncEngine(store, DriveRemote({ "alice" }, drive.url), DeviceInfo(name, name, "android"),
        timing = SyncEngine.Timing(pollMs = 40, quietMs = 20, maxWaitMs = 100))

    /** A PDF of [pages] pages, as an import makes it, on a device that has synced it. */
    private suspend fun pdf(pages: Int): Pair<MemoryStore, NoteDoc> {
        val store = MemoryStore()
        val media = List(pages) { MediaRef(store.addMedia(Random(it).nextBytes(400)), "png", "IMAGE", pageIndex = it, width = 595f, height = 842f) }
        val note = NoteDoc("pdf", "Reader", "NOTEBOOK", pageCount = pages, media = media, createdAt = 1, updatedAt = 1)
        store.put(note)
        engine(store, "origin").syncOnce()
        return store to note
    }

    private fun MemoryStore.has(note: NoteDoc) = note.media.count { media(it.sha256) != null }

    @Test fun `an interrupted PDF goes on with the pages it has`() = runBlocking {
        val (_, note) = pdf(60)
        val tablet = MemoryStore()
        drive.downloadsLeft = 25
        assertThrows(Exception::class.java) { runBlocking { engine(tablet, "tablet").syncOnce() } }
        assertEquals("every page is named from the start", note, tablet.note("pdf"))
        val had = tablet.has(note)
        assertTrue("$had pages", had in 20..25)

        // The app is started again, first without and then with a network.
        val again = engine(tablet, "tablet")
        assertThrows(Exception::class.java) { runBlocking { again.syncOnce() } }
        assertEquals(SyncStatus.Phase.OFFLINE, again.status.value.phase)
        assertEquals(note, tablet.note("pdf"))
        drive.unreachable = false
        drive.downloadsLeft = Int.MAX_VALUE
        drive.downloads.set(0)
        again.syncOnce()
        assertEquals(60, tablet.has(note))
        assertEquals("only what was missing", 60 - had, drive.downloads.get())
        assertEquals("no half files stay", 0, tablet.tempDir.listFiles()!!.count { it.name.endsWith(".part") })
    }

    @Test fun `writing on a PDF with missing pages takes no page away`() = runBlocking {
        val (origin, note) = pdf(6)
        val lost = note.media[3].sha256
        drive.lose("alice", "blob.$lost")
        val tablet = MemoryStore()
        val engine = engine(tablet, "tablet")
        engine.syncOnce()
        assertEquals(5, tablet.has(note))
        assertEquals(listOf(lost), tablet.missingBlobs())
        tablet.edit("pdf") { copy(drawingJson = "ink", updatedAt = 5) }
        engine.syncOnce()

        // The device that made the notebook gets the ink, keeps its page, and gives the file back.
        val first = engine(origin, "origin")
        first.syncOnce()
        assertEquals(note.media, origin.note("pdf")!!.media)
        assertEquals("ink", origin.note("pdf")!!.drawingJson)
        assertEquals(6, origin.has(note))
        engine.syncOnce()
        assertEquals(6, tablet.has(note))
    }

    @Test fun `a version seen before its pictures loses none of them`() = runBlocking {
        val tablet = MemoryStore()
        val engine = engine(tablet, "tablet")
        engine.syncOnce()
        // The quick listing shows the newest hundred files, the complete feed comes later.
        drive.feedLag = 1_000
        val (_, note) = pdf(150)
        engine.syncOnce()
        assertEquals(note, tablet.note("pdf"))
        assertTrue(tablet.has(note) < 150)
        drive.feedLag = 0
        engine.syncOnce()
        assertEquals(150, tablet.has(note))
    }

    @Test fun `a download that breaks off is made again`() = runBlocking {
        val (_, note) = pdf(3)
        repeat(2) { drive.cuts += Regex("blob") }
        val tablet = MemoryStore()
        engine(tablet, "tablet").syncOnce()
        assertEquals(3, tablet.has(note))
    }

    @Test fun `a connection that ends without an answer counts as being offline`() = runBlocking {
        val tablet = MemoryStore()
        val engine = engine(tablet, "tablet")
        drive.unreachable = true
        assertThrows(java.net.SocketException::class.java) { runBlocking { engine.syncOnce() } }
        assertEquals(SyncStatus.Phase.OFFLINE, engine.status.value.phase)
        drive.unreachable = false
        engine.syncOnce()
        assertEquals(SyncStatus.Phase.IDLE, engine.status.value.phase)
    }

    @Test fun `wrong bytes cost only their own page`() = runBlocking {
        val (_, note) = pdf(3)
        val name = "blob.${note.media[1].sha256}"
        drive.lose("alice", name)
        DriveRemote({ "alice" }, drive.url).create(name, byteArrayOf(1))
        val tablet = MemoryStore()
        val engine = engine(tablet, "tablet")
        engine.syncOnce()
        assertEquals(2, tablet.has(note))
        assertEquals(note, tablet.note("pdf"))
        val before = drive.downloads.get()
        engine.syncOnce()
        assertEquals("not asked for again at once", before, drive.downloads.get())
    }

    @Test fun `a file lost on the device comes back`() = runBlocking {
        val (origin, note) = pdf(3)
        origin.loseMedia(note.media[0].sha256)
        origin.edit("pdf") { copy(title = "Renamed", updatedAt = 9) }
        engine(origin, "origin").syncOnce()
        assertEquals(3, origin.has(note))
        assertEquals(note.media, origin.note("pdf")!!.media)
    }

    @Test fun `a full disk is said clearly, leaves nothing half and stops no edit`() = runBlocking {
        val (origin, note) = pdf(4)
        val tablet = MemoryStore().apply { put(NoteDoc("mine", "Mine", body = "written here", updatedAt = 1)); space = 10_000 }
        val engine = engine(tablet, "tablet")
        assertThrows(Exception::class.java) { runBlocking { engine.syncOnce() } }
        assertEquals(DISK_FULL, engine.status.value.mediaProblem)
        assertEquals(note, tablet.note("pdf"))
        assertEquals(0, tablet.has(note))
        engine(origin, "origin").syncOnce()
        assertEquals("written here", origin.note("mine")!!.body)
        tablet.space = null
        engine.syncOnce()
        assertEquals(4, tablet.has(note))
        assertEquals("", engine.status.value.mediaProblem)
    }

    @Test fun `a disk that is full when a note arrives stops no edit either`() = runBlocking {
        val (origin, _) = pdf(1)
        val tablet = MemoryStore().apply { put(NoteDoc("mine", "Mine", updatedAt = 1)) }
        tablet.beforeApply = { throw java.io.IOException("No space left on device") }
        val engine = engine(tablet, "tablet")
        assertThrows(Exception::class.java) { runBlocking { engine.syncOnce() } }
        assertEquals(DISK_FULL, engine.status.value.message)
        assertNull(tablet.note("pdf"))
        engine(origin, "origin").syncOnce()
        assertNotNull(origin.note("mine"))
        engine.syncOnce()
        assertNotNull(tablet.note("pdf"))
    }

    @Test fun `edits travel while a long PDF is still coming`() = runBlocking {
        val (origin, note) = pdf(80)
        val tablet = MemoryStore().apply { put(NoteDoc("mine", "Mine", updatedAt = 1)) }
        drive.downloadDelayMs = 100
        val engine = engine(tablet, "tablet")
        val running = launch(Dispatchers.Default) { engine.run() }
        withTimeout(20_000) { while (tablet.has(note) == 0) delay(5) }
        tablet.edit("mine") { copy(body = "meanwhile", updatedAt = 2) }
        withTimeout(20_000) {
            while (drive.files("alice").count { it.name.startsWith("note.mine.") } != 1 || tablet.items().first { it.uid == "mine" }.let { it.stamp != it.syncedStamp }) delay(5)
        }
        assertTrue("the edit was up before the last page was here", tablet.has(note) < 80)
        drive.downloadDelayMs = 0
        withTimeout(20_000) { while (tablet.has(note) < 80) delay(10) }
        running.cancelAndJoin()
        assertEquals(80, origin.has(note))
    }

    @Test fun `an expired sign-in keeps everything and goes on afterwards`() = runBlocking {
        val (_, note) = pdf(10)
        val tablet = MemoryStore()
        drive.downloadsLeft = 4
        assertThrows(SocketException::class.java) { runBlocking { engine(tablet, "tablet").syncOnce() } }
        drive.unreachable = false; drive.downloadsLeft = Int.MAX_VALUE; drive.rejectedToken = "alice"
        val engine = engine(tablet, "tablet")
        assertThrows(RemoteStore.SignInRequired::class.java) { runBlocking { engine.syncOnce() } }
        assertEquals(SyncStatus.Phase.SIGN_IN, engine.status.value.phase)
        assertEquals(note, tablet.note("pdf"))
        tablet.edit("pdf") { copy(drawingJson = "written meanwhile", updatedAt = 7) }
        drive.rejectedToken = null
        engine.syncOnce()
        assertEquals(10, tablet.has(note))
        assertEquals("written meanwhile", tablet.note("pdf")!!.drawingJson)
    }
}
