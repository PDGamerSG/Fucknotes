package com.example.fucknotes.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.random.Random

/**
 * The engine against the real Google Drive. Runs only when FUCKNOTES_LIVE_TOKEN holds an access
 * token for the drive.appdata scope, and only on an account whose app folder is empty, because it
 * empties the folder again when it is done.
 */
class LiveDriveCheck {
    private val token = System.getenv("FUCKNOTES_LIVE_TOKEN").orEmpty()

    private inner class Device(name: String, canWrite: Boolean = true) {
        val store = MemoryStore()
        val remote = DriveRemote({ token })
        val engine = SyncEngine(store, remote, DeviceInfo("live-$name", name, "android"), canWrite)
    }

    @Test fun `devices sync through the real Drive`() = runBlocking {
        assumeTrue("no live token", token.isNotBlank())
        val phone = Device("Phone"); val tablet = Device("Tablet"); val mac = Device("Mac", canWrite = false)
        println("account ok: ${phone.remote.account().email.isNotBlank()}")
        val found = phone.remote.list().files
        assumeTrue("the app folder holds ${found.size} files already", found.isEmpty())
        try {
            suspend fun timed(what: String, block: suspend () -> Unit) {
                val start = System.nanoTime(); block(); println("$what: ${(System.nanoTime() - start) / 1_000_000} ms")
            }
            val small = Random(1).nextBytes(80_000); val large = Random(2).nextBytes(5 * 1024 * 1024)
            val media = listOf(small, large).map { MediaRef(phone.store.addMedia(it), "png", "IMAGE", pageIndex = 0) }
            phone.store.put(FolderDoc("live-folder", "Folder"))
            phone.store.put(NoteDoc("live-note", "Ünï 'quoted' ✍️", body = "one", folderUid = "live-folder", media = media, updatedAt = 1))
            timed("first upload, 5 MB picture") { phone.engine.syncOnce() }
            timed("first download") { tablet.engine.syncOnce() }
            assertEquals("Ünï 'quoted' ✍️", tablet.store.note("live-note")!!.title)
            assertArrayEquals(large, tablet.store.media(media[1].sha256))
            timed("pass with nothing new") { tablet.engine.syncOnce() }

            // Both write at once: whatever the change feed's lag, both writings must survive.
            phone.store.edit("live-note") { copy(body = "phone", updatedAt = 2) }
            tablet.store.edit("live-note") { copy(body = "tablet", updatedAt = 3) }
            listOf(phone, tablet).map { launch(Dispatchers.Default) { runCatching { it.engine.syncOnce() } } }.forEach { it.join() }

            val running = listOf(phone, tablet, mac).map { launch(Dispatchers.Default) { it.engine.run() } }
            timed("both writings on all three") {
                withTimeout(60_000) {
                    while (listOf(phone, tablet, mac).any { d -> d.store.notes.map { it.body }.toSet() != setOf("phone", "tablet") }) delay(50)
                }
            }
            repeat(3) { round ->
                timed("edit seen on the tablet") {
                    phone.store.edit("live-note") { copy(body = "live $round", updatedAt = 10L + round) }
                    withTimeout(60_000) { while (tablet.store.note("live-note")?.body != "live $round") delay(25) }
                }
            }
            timed("deletion seen on the Mac") {
                phone.store.deleteForever(Kind.NOTE, "live-note")
                withTimeout(60_000) { while (mac.store.note("live-note") != null) delay(25) }
            }
            println("devices: ${mac.engine.devices.value.map { it.name }.sorted()}")
            assertEquals(listOf("Mac", "Phone", "Tablet"), mac.engine.devices.value.map { it.name }.sorted())
            running.forEach { it.cancelAndJoin() }
        } finally {
            phone.remote.list().files.forEach { phone.remote.delete(it.id) }
            println("left behind: ${phone.remote.list().files.size}")
        }
    }
}
