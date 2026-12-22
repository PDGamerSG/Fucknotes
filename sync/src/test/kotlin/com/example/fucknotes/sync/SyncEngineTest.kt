package com.example.fucknotes.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

/** Whole devices syncing through the HTTP client and a fake Drive server. */
class SyncEngineTest {
    private val drive = FakeDrive()
    @After fun stop() = drive.close()

    private inner class Device(val name: String, val account: String = "alice", val canWrite: Boolean = true, val store: MemoryStore = MemoryStore()) {
        var engine = start()
            private set
        private fun start() = SyncEngine(store, DriveRemote({ account }, drive.url), DeviceInfo("id-$name", name, "android"), canWrite,
            SyncEngine.Timing(pollMs = 60, quietMs = 30, maxWaitMs = 200, heartbeatMs = 100))
        suspend fun sync() = engine.syncOnce()
        /** The app was closed and opened again. */
        fun restart() { engine = start() }
    }

    private fun note(uid: String, title: String = uid, body: String = "", at: Long = 1) = NoteDoc(uid = uid, title = title, body = body, createdAt = 1, updatedAt = at)
    private fun noteFiles() = drive.files("alice").filter { it.name.startsWith("note.") }

    @Test fun `a note travels, then its edits travel both ways`() = runBlocking {
        val phone = Device("Phone"); val tablet = Device("Tablet")
        phone.store.put(note("n", body = "one")); phone.sync(); tablet.sync()
        assertEquals("one", tablet.store.note("n")!!.body)
        tablet.store.edit("n") { copy(body = "two", updatedAt = 2) }; tablet.sync(); phone.sync()
        assertEquals("two", phone.store.note("n")!!.body)
        assertEquals("replaced versions are removed", 1, noteFiles().size)
    }

    @Test fun `accounts do not see each other`() = runBlocking {
        val a = Device("A"); val b = Device("B", account = "bob")
        a.store.put(note("n")); a.sync(); b.sync()
        assertTrue(b.store.notes.isEmpty())
    }

    @Test fun `nested folders arrive with their notes`() = runBlocking {
        val a = Device("A"); val b = Device("B")
        a.store.put(note("n").copy(folderUid = "leaf"))
        a.store.put(FolderDoc("leaf", "Leaf", parentUid = "mid")); a.store.put(FolderDoc("mid", "Mid", parentUid = "top")); a.store.put(FolderDoc("top", "Top"))
        a.sync(); b.sync()
        assertEquals(listOf("top", "mid", "leaf"), b.store.folders.map { it.uid })
        assertEquals("leaf", b.store.note("n")!!.folderUid)
    }

    @Test fun `both write offline, both writings survive on every device`() = runBlocking {
        val a = Device("Phone"); val b = Device("Tablet")
        a.store.put(note("n", "Plan", "start")); a.sync(); b.sync()
        a.store.edit("n") { copy(body = "from phone", updatedAt = 5) }
        b.store.edit("n") { copy(body = "from tablet", updatedAt = 6) }
        a.sync(); b.sync(); a.sync(); b.sync()
        assertEquals(a.store.notes.toSet(), b.store.notes.toSet())
        assertEquals(setOf("from phone", "from tablet"), a.store.notes.map { it.body }.toSet())
        assertEquals("the device being written on keeps its own text", "from tablet", b.store.note("n")!!.body)
        assertTrue(a.store.notes.any { it.title == "Plan (from Phone)" })
        assertEquals(2, a.store.notes.size)
    }

    @Test fun `writing here and moving there fit in one note`() = runBlocking {
        val a = Device("A"); val b = Device("B")
        a.store.put(note("n", body = "x")); a.sync(); b.sync()
        a.store.edit("n") { copy(body = "written", updatedAt = 5) }
        b.store.edit("n") { copy(archived = true, tags = listOf("t"), updatedAt = 4) }
        b.sync(); a.sync(); b.sync()
        for (d in listOf(a, b)) {
            val n = d.store.notes.single()
            assertEquals("written", n.body); assertTrue(n.archived); assertEquals(listOf("t"), n.tags)
        }
    }

    @Test fun `trashing elsewhere does not bury new writing`() = runBlocking {
        val a = Device("A"); val b = Device("B")
        a.store.put(note("n")); a.sync(); b.sync()
        a.store.edit("n") { copy(body = "new", updatedAt = 5) }; b.store.edit("n") { copy(deletedAt = 6, updatedAt = 6) }
        b.sync(); a.sync(); b.sync()
        assertEquals("new", b.store.notes.single().body); assertNull(b.store.notes.single().deletedAt)
    }

    @Test fun `deleting for good spreads and does not come back`() = runBlocking {
        val a = Device("A"); val b = Device("B"); val late = Device("Late")
        a.store.put(note("n")); a.store.put(FolderDoc("f", "F")); a.sync(); b.sync()
        a.store.edit("n") { copy(deletedAt = 2) }; a.sync()
        a.store.deleteForever(Kind.NOTE, "n"); a.store.deleteForever(Kind.FOLDER, "f")
        a.sync(); b.sync(); b.sync(); a.sync(); late.sync()
        for (d in listOf(a, b, late)) { assertTrue(d.store.notes.isEmpty()); assertTrue(d.store.folders.isEmpty()) }
    }

    @Test fun `an edit outlives a deletion made elsewhere`() = runBlocking {
        val a = Device("A"); val b = Device("B")
        a.store.put(note("n")); a.sync(); b.sync()
        a.store.deleteForever(Kind.NOTE, "n"); b.store.edit("n") { copy(body = "still needed", updatedAt = 9) }
        a.sync(); b.sync(); a.sync()
        assertEquals("still needed", a.store.note("n")!!.body)
        // The other order: the edit is already up when the deletion is noticed.
        a.store.edit("n") { copy(body = "again") }; b.store.deleteForever(Kind.NOTE, "n")
        a.sync(); b.sync()
        assertEquals("again", b.store.note("n")!!.body)
    }

    @Test fun `a row that went missing is fetched, not deleted everywhere`() = runBlocking {
        val a = Device("A"); a.store.put(note("n", body = "x")); a.sync()
        a.store.lose("n"); a.sync()
        assertEquals("x", a.store.note("n")!!.body)
    }

    @Test fun `an edit made during a download is not overwritten`() = runBlocking {
        val a = Device("A"); val b = Device("B")
        a.store.put(note("n")); a.sync(); b.sync()
        a.store.edit("n") { copy(body = "remote", updatedAt = 2) }; a.sync()
        b.store.beforeApply = { b.store.edit("n") { copy(body = "typed just now", updatedAt = 3) } }
        b.sync(); a.sync()
        assertEquals(setOf("remote", "typed just now"), a.store.notes.map { it.body }.toSet())
        assertEquals("typed just now", b.store.note("n")!!.body)
    }

    @Test fun `a note open with unsaved changes is left alone until saved`() = runBlocking {
        val a = Device("A"); val b = Device("B")
        a.store.put(note("n", body = "0")); a.sync(); b.sync()
        b.store.busy += "n"
        a.store.edit("n") { copy(body = "1") }; a.sync(); b.sync()
        assertEquals("0", b.store.note("n")!!.body)
        b.store.busy -= "n"; b.sync()
        assertEquals("1", b.store.note("n")!!.body)
    }

    @Test fun `pictures travel once`() = runBlocking {
        val a = Device("A"); val b = Device("B")
        val small = Random(1).nextBytes(2_000); val large = Random(2).nextBytes(5 * 1024 * 1024)
        fun ref(bytes: ByteArray, page: Int) = MediaRef(a.store.addMedia(bytes), "png", "IMAGE", pageIndex = page)
        val media = listOf(ref(small, 0), ref(large, 1), ref(small, 2))
        a.store.put(note("n").copy(media = media)); a.store.put(note("copy").copy(media = media)); a.sync(); b.sync()
        assertEquals(2, drive.files("alice").count { it.name.startsWith("blob.") })
        assertArrayEquals(large, b.store.media(media[1].sha256)); assertArrayEquals(small, b.store.media(media[0].sha256))
        assertEquals(media, b.store.note("n")!!.media)
    }

    @Test fun `a locked note stays until it has been synced once`() = runBlocking {
        val a = Device("A"); a.store.put(note("n", body = "secret").copy(locked = true)); a.sync()
        assertTrue(noteFiles().isEmpty()); assertEquals(1, a.engine.status.value.heldBack)
        a.store.edit("n") { copy(locked = false) }; a.sync(); a.store.edit("n") { copy(locked = true) }; a.sync()
        val b = Device("B"); b.sync()
        assertTrue(b.store.note("n")!!.locked); assertEquals(0, a.engine.status.value.heldBack)
    }

    @Test fun `a view-only device never writes notes but is on the list`() = runBlocking {
        val a = Device("A"); val mac = Device("Mac", canWrite = false)
        a.store.put(note("n", body = "1")); a.sync(); mac.sync()
        val before = noteFiles().map { it.id }
        mac.store.edit("n") { copy(body = "local") }; mac.sync()
        assertEquals(before, noteFiles().map { it.id })
        a.store.edit("n") { copy(body = "2") }; a.sync(); mac.sync()
        assertEquals("2", mac.store.note("n")!!.body)
        assertEquals(listOf("Mac", "A"), mac.engine.devices.value.map { it.name })
        assertTrue(mac.engine.devices.value.all { it.isOnline(System.currentTimeMillis()) })
        a.engine.removeDevice("id-Mac"); assertEquals(listOf("A"), a.engine.devices.value.map { it.name })
        Unit
    }

    @Test fun `an unchanged account costs a couple of small requests`() = runBlocking {
        val a = Device("A"); a.store.put(note("n")); a.sync(); a.sync(); a.sync()
        val before = drive.requests; val applied = a.store.applied
        a.sync(); assertTrue("${drive.requests - before}", drive.requests - before <= 3); assertEquals(applied, a.store.applied)
    }

    @Test fun `a lost answer does not make a second note`() = runBlocking {
        val a = Device("A"); val b = Device("B")
        a.store.put(note("n", body = "0")); a.sync(); b.sync()
        a.store.edit("n") { copy(body = "1") }
        drive.failures += Regex("DELETE") to 400 // the new version is up, the old one could not go
        assertThrows(Exception::class.java) { runBlocking { a.sync() } }
        b.sync(); a.sync(); b.sync()
        assertEquals(listOf("1"), b.store.notes.map { it.body }); assertEquals(listOf("1"), a.store.notes.map { it.body })
        assertEquals(1, noteFiles().size)
    }

    @Test fun `server trouble is retried and a rejected login is reported`() = runBlocking {
        val a = Device("A"); a.store.put(note("n"))
        drive.failures += Regex("POST /upload") to 503; a.sync(); assertEquals(1, noteFiles().size)
        drive.rejectedToken = "alice"
        assertThrows(RemoteStore.SignInRequired::class.java) { runBlocking { a.sync() } }
        assertEquals(SyncStatus.Phase.SIGN_IN, a.engine.status.value.phase)
    }

    @Test fun `one damaged note does not stop the others`() = runBlocking {
        val a = Device("A"); a.store.put(note("good"))
        DriveRemote({ "alice" }, drive.url).create("note.bad.r1", byteArrayOf(1, 2, 3))
        assertThrows(Exception::class.java) { runBlocking { a.sync() } }
        val b = Device("B"); runCatching { b.sync() }
        assertEquals(listOf("good"), b.store.notes.map { it.uid })
        assertEquals(SyncStatus.Phase.ERROR, b.engine.status.value.phase)
    }

    @Test fun `a change shows up on a running device by itself`() = runBlocking {
        val a = Device("A"); val b = Device("B")
        val jobs = listOf(a, b).map { launch(Dispatchers.Default) { it.engine.run() } }
        a.store.put(note("n", body = "live"))
        withTimeout(5_000) { while (b.store.note("n")?.body != "live") delay(20) }
        b.store.edit("n") { copy(body = "back") }
        withTimeout(5_000) { while (a.store.note("n")?.body != "back") delay(20) }
        jobs.forEach { it.cancelAndJoin() }
    }

    @Test fun `a joined version is the same whichever device joins it`() = runBlocking {
        fun joinedBy(name: String): Revision = runBlocking {
            val remote = DriveRemote({ name }, drive.url)
            for ((writer, at) in listOf("Phone" to 2L, "Tablet" to 3L)) {
                val doc = note("n", body = "by $writer", at = at)
                remote.create("note.n.$writer", Revision(rev = writer, device = writer, hash = doc.hash(), note = doc).encode())
            }
            Device(name, account = name).sync()
            val file = remote.list().files.single { it.name.startsWith("note.n.") }
            Revision.decode(remote.read(file.id))
        }
        val (one, other) = joinedBy("Mac") to joinedBy("PC")
        assertEquals(one, other)
        assertEquals("Tablet", one.device)
    }

    /** Several devices edit, move, trash and delete at random, all syncing at the same time. */
    @Test fun `devices end up the same and no writing is lost`() = runBlocking {
        val seeds = System.getenv("SYNC_SEEDS")?.toInt() ?: 12
        repeat(seeds) { seed ->
            val random = Random(seed)
            val devices = List(3) { Device("D$it", account = "fuzz$seed") }
            drive.feedLag = seed % 4 * 2
            val written = mutableSetOf<String>()
            val pictures = mutableSetOf<String>()
            val takenAway = mutableSetOf<String>()
            val deleted = mutableSetOf<String>()
            var clock = 10L
            repeat(12) { round ->
                for (d in devices) repeat(random.nextInt(3)) {
                    val live = d.store.notes
                    val pick = live.randomOrNull(random)
                    when (random.nextInt(11)) {
                        0, 1 -> d.store.put(note("$seed-$round-${d.name}-$it", body = "new$round${d.name}$it;", at = ++clock)).also { _ -> written += "new$round${d.name}$it;" }
                        2, 3, 4 -> pick?.let { n -> val w = "w$round${d.name}$it;"; written += w; d.store.edit(n.uid) { copy(body = body + w, updatedAt = ++clock) } }
                        5 -> pick?.let { n -> d.store.edit(n.uid) { copy(position = clock, pinned = !pinned) } }
                        6 -> pick?.let { n -> d.store.edit(n.uid) { copy(archived = !archived, updatedAt = ++clock) } }
                        7 -> pick?.takeIf { random.nextInt(3) == 0 }?.let { n ->
                            deleted += n.body.split(';').map { "$it;" }; takenAway += n.media.map { it.sha256 }
                            d.store.deleteForever(Kind.NOTE, n.uid)
                        }
                        8 -> pick?.let { n ->
                            val refs = List(1 + random.nextInt(3)) { page -> MediaRef(d.store.addMedia(random.nextBytes(300)), "png", "IMAGE", pageIndex = page) }
                            pictures += refs.map { it.sha256 }
                            d.store.edit(n.uid) { copy(media = media + refs, updatedAt = ++clock) }
                        }
                        9 -> pick?.takeIf { it.media.isNotEmpty() }?.let { n ->
                            val page = n.media.random(random); takenAway += page.sha256
                            d.store.edit(n.uid) { copy(media = media - page, updatedAt = ++clock) }
                        }
                        // A file goes missing, on the devices with even seeds and in the account with odd ones.
                        10 -> pick?.media?.randomOrNull(random)?.sha256?.let { sha ->
                            if (seed % 2 == 1) { if (devices.any { it.store.media(sha) != null }) drive.lose("fuzz$seed", "blob.$sha") }
                            else if (drive.files("fuzz$seed").any { it.name == "blob.$sha" }) d.store.loseMedia(sha)
                        }
                    }
                }
                // Some rounds the server drops a request; the pass stops there and a later one repairs it.
                val faulty = random.nextInt(3) == 0
                drive.failures.clear(); drive.cuts.clear()
                // Now and then a download breaks off, or the network goes with some of the pictures here.
                if (random.nextInt(3) == 0) drive.cuts += Regex("^blob")
                drive.unreachable = false
                drive.downloadsLeft = if (faulty && random.nextBoolean()) random.nextInt(4) else Int.MAX_VALUE
                if (faulty) drive.failures += Regex(listOf("DELETE", "POST /upload", "GET /drive/v3/files/.", "changes")[random.nextInt(4)]) to 400
                coroutineScope {
                    devices.filter { random.nextInt(4) != 0 }.map { d -> async(Dispatchers.Default) {
                        try { d.sync() } catch (e: CancellationException) { throw e } catch (e: Exception) { if (!faulty) throw AssertionError("seed $seed", e) }
                    } }.awaitAll()
                }
            }
            drive.failures.clear(); drive.cuts.clear()
            drive.unreachable = false
            drive.downloadsLeft = Int.MAX_VALUE
            drive.feedLag = 0
            devices.forEach { it.restart() }
            repeat(4) { devices.forEach { it.sync() } }
            val first = devices[0].store.notes.associateBy { it.uid }.mapValues { it.value.hash() }
            devices.drop(1).forEach { assertEquals("seed $seed", first, it.store.notes.associateBy { n -> n.uid }.mapValues { n -> n.value.hash() }) }
            val present = devices[0].store.notes.joinToString("") { it.body }
            val lost = written.filter { it !in present && it !in deleted }
            assertTrue("seed $seed lost $lost", lost.isEmpty())
            val named = devices[0].store.notes.flatMapTo(HashSet()) { n -> n.media.map { it.sha256 } }
            assertEquals("seed $seed: only a user takes a picture away", emptySet<String>(), pictures - takenAway - named)
            devices.forEach { d -> assertEquals("seed $seed: ${d.name} has every picture", emptyList<String>(), named.filter { d.store.media(it) == null }) }
            assertEquals("seed $seed: one file per note", devices[0].store.notes.size, drive.files("fuzz$seed").count { it.name.startsWith("note.") && !it.name.endsWith(".del") })
        }
    }
}
