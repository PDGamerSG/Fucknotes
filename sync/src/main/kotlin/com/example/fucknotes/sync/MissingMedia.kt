package com.example.fucknotes.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** What the user reads when there is no room left. The same words on every device. */
const val DISK_FULL = "This device is full. Free up some space and the rest of your notes will come."

/**
 * Brings the pictures and recordings that notes on this device name and that are not here yet.
 *
 * One file at a time is finished and put in place, so whatever interrupts this, the next run goes
 * on with the files that are left.
 */
internal class MissingMedia(
    private val local: LocalStore,
    private val remote: RemoteStore,
    /** The remote file holding a blob, or null while the account has none. */
    private val find: (String) -> RemoteStore.RemoteFile?,
    private val gone: (String) -> Unit,
    private val spareBytes: Long,
) {
    private class Setback(val tries: Int, val until: Long)

    private val fetching = Mutex()
    private var cleared = false

    /** Remote files whose bytes came out wrong, and when to try them again. */
    private val setbacks = ConcurrentHashMap<String, Setback>()

    /** True while something may be missing here that the account has. */
    @Volatile var wanted = true

    suspend fun fetch() = fetching.withLock {
        clearLeftovers()
        wanted = false
        try {
            val now = System.currentTimeMillis()
            // What the account does not have either is looked for again when a new file shows up.
            val files = local.missingBlobs().mapNotNull { sha -> find(sha)?.let { sha to it } }
            val (later, due) = files.partition { (_, file) -> (setbacks[file.id]?.until ?: 0) > now }
            if (later.isNotEmpty()) wanted = true
            val gate = Semaphore(PARALLEL)
            coroutineScope { due.map { (sha, file) -> async { gate.withPermit { fetchOne(sha, file) } } }.awaitAll() }
        } catch (error: Throwable) {
            wanted = true
            throw error
        }
    }

    private suspend fun fetchOne(sha256: String, file: RemoteStore.RemoteFile) {
        try {
            try {
                download(sha256, file)
            } catch (_: WrongBytes) {
                download(sha256, file) // most likely the connection broke off
            }
            setbacks.remove(file.id)
        } catch (_: RemoteStore.Missing) {
            gone(file.id)
            wanted = true
        } catch (_: WrongBytes) {
            // Costs only itself, and asking again soon does not help.
            val tries = (setbacks[file.id]?.tries ?: 0) + 1
            setbacks[file.id] = Setback(tries, System.currentTimeMillis() + (FIRST_WAIT_MS shl minOf(tries, 10)))
            wanted = true
        }
    }

    private suspend fun download(sha256: String, file: RemoteStore.RemoteFile) {
        if (local.tempDir.usableSpace < spareBytes) throw IOException(DISK_FULL)
        val part = File(local.tempDir, "$sha256.${UUID.randomUUID()}$PART")
        try {
            remote.read(file.id, part)
            // The file is about to count as here for good, also after a power cut.
            withContext(Dispatchers.IO) { RandomAccessFile(part, "rw").use { it.fd.sync() } }
            local.addBlob(sha256, part)
        } finally {
            part.delete()
        }
    }

    /** Downloads that a killed app left half done. */
    private suspend fun clearLeftovers() {
        if (cleared) return
        withContext(Dispatchers.IO) { local.tempDir.listFiles { file -> file.name.endsWith(PART) }?.forEach { it.delete() } }
        cleared = true
    }

    private companion object {
        const val PARALLEL = 4
        const val PART = ".part"
        const val FIRST_WAIT_MS = 1_000L
    }
}

/**
 * Whether [error] came from a disk without room. Java has no exception of its own for that, the
 * words depend on the system and its language, and so the space itself is asked as well.
 */
internal fun isDiskFull(error: Throwable, folder: File): Boolean {
    val chain = generateSequence(error) { it.cause }.take(8).toList()
    if (chain.any { cause -> cause.message?.let { text -> FULL.any { text.contains(it, ignoreCase = true) } } == true }) return true
    return chain.any { it is IOException } && folder.exists() && folder.usableSpace < NOTHING_LEFT
}

private val FULL = listOf(DISK_FULL, "No space left", "ENOSPC", "not enough space", "disk is full", "disk full")
private const val NOTHING_LEFT = 1024L * 1024
