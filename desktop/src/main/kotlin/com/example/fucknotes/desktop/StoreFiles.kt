package com.example.fucknotes.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.HexFormat
import java.util.concurrent.ConcurrentHashMap

internal fun writeAtomically(path: Path, value: String, permissions: Set<PosixFilePermission>? = null) =
    writeAtomically(path, value.toByteArray(), permissions)

internal fun writeAtomically(path: Path, value: ByteArray, permissions: Set<PosixFilePermission>? = null) {
    val temp = writeBeside(path, value, durable = true, permissions)
    try {
        moveInto(temp, path)
    } finally {
        Files.deleteIfExists(temp)
    }
}

/** A finished temporary file in the folder of [path]. [durable] waits until the disk has it. */
internal fun writeBeside(path: Path, value: ByteArray, durable: Boolean, permissions: Set<PosixFilePermission>? = null): Path {
    val temp = if (permissions == null) Files.createTempFile(path.parent, ".write-", ".tmp")
        else Files.createTempFile(path.parent, ".write-", ".tmp", PosixFilePermissions.asFileAttribute(permissions))
    try {
        FileChannel.open(temp, WRITE).use { channel ->
            val buffer = ByteBuffer.wrap(value)
            while (buffer.hasRemaining()) channel.write(buffer)
            if (durable) channel.force(false)
        }
    } catch (error: Throwable) {
        Files.deleteIfExists(temp)
        throw error
    }
    return temp
}

/** A virus scanner on Windows can hold a new file for a moment, and then the move is refused. */
internal fun moveInto(temp: Path, path: Path) {
    var tries = 0
    while (true) {
        try {
            Files.move(temp, path, ATOMIC_MOVE, REPLACE_EXISTING)
            return
        } catch (error: AccessDeniedException) {
            if (++tries > 5) throw error
            Thread.sleep(20L * tries)
        }
    }
}

internal fun digest(path: Path): String {
    val sha = MessageDigest.getInstance("SHA-256")
    DigestInputStream(Files.newInputStream(path), sha).use { it.transferTo(java.io.OutputStream.nullOutputStream()) }
    return HexFormat.of().formatHex(sha.digest())
}

internal fun digest(bytes: ByteArray): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

/** Something written a little after it changed, however often that is. Losing the file only costs time. */
private class Later(scope: CoroutineScope, private val waitMs: Long, private val write: suspend () -> Unit) {
    private val signal = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var waiting = false

    init {
        scope.launch {
            for (change in signal) {
                delay(waitMs)
                flush()
            }
        }
    }

    fun changed() {
        waiting = true
        signal.trySend(Unit)
    }

    suspend fun flush() {
        if (!waiting) return
        waiting = false
        runCatching { write() }.onFailure { waiting = true }
    }
}

/** The headers of all items in one file, so that a start does not open every note. */
internal class HeaderCache(private val path: Path, scope: CoroutineScope, private val current: suspend () -> List<Header>) {
    @Serializable
    private data class Stored(val version: Int, val headers: List<Header>)

    private val later = Later(scope, 1_500) {
        writeAtomically(path, desktopJson.encodeToString(Stored(VERSION, current())))
    }

    /** Empty when there is none, or when another build wrote it. */
    fun read(): List<Header> = runCatching {
        desktopJson.decodeFromString<Stored>(Files.readString(path)).takeIf { it.version == VERSION }?.headers
    }.getOrNull().orEmpty()

    fun changed() = later.changed()
    suspend fun flush() = later.flush()

    private companion object {
        /** Raise it when what a [NoteHead] holds changes. */
        const val VERSION = 2
    }
}

/** The words of every unlocked note, for search. Read in the background: a start does not need them. */
internal class WordIndex(private val path: Path, scope: CoroutineScope, private val fetch: suspend (String) -> String?) {
    @Serializable
    private data class Words(val stamp: String, val text: String)

    private val known = ConcurrentHashMap<String, Words>()
    private val loading = Mutex()
    @Volatile private var loaded = false
    private val later = Later(scope, 8_000) { if (loaded) writeAtomically(path, desktopJson.encodeToString(known.toMap())) }

    fun put(uid: String, stamp: String, text: String) {
        known[uid] = Words(stamp, text)
        later.changed()
    }

    fun remove(uid: String) { if (known.remove(uid) != null) later.changed() }

    /** Level with [notes] afterwards; only notes whose words are not known yet are read. */
    suspend fun prepare(notes: List<NoteHead>) = loading.withLock {
        if (!loaded) {
            runCatching { desktopJson.decodeFromString<Map<String, Words>>(Files.readString(path)) }.getOrNull()
                ?.forEach { (uid, words) -> known.putIfAbsent(uid, words) }
            loaded = true
        }
        // A note can have been locked or deleted since the words were written down.
        val shown = notes.mapNotNullTo(HashSet()) { note -> note.uid.takeUnless { note.locked } }
        if (known.keys.retainAll(shown)) later.changed()
        for (note in notes) {
            if (note.locked || known[note.uid]?.stamp == note.stamp) continue
            fetch(note.uid)?.let { put(note.uid, note.stamp, it) }
        }
    }

    fun contains(uid: String, query: String): Boolean = known[uid]?.text?.contains(query, ignoreCase = true) == true

    /** The words around the first hit, for the list. */
    fun excerpt(uid: String, query: String): String? {
        val text = known[uid]?.text ?: return null
        val at = text.indexOf(query, ignoreCase = true).takeIf { it >= 0 } ?: return null
        val from = (at - 24).coerceAtLeast(0)
        return (if (from > 0) "…" else "") + text.substring(from, minOf(text.length, at + 120)).replace(Regex("\\s+"), " ")
    }

    suspend fun flush() = later.flush()
}
