package com.example.fucknotes.desktop

import com.example.fucknotes.sync.Base
import com.example.fucknotes.sync.Doc
import com.example.fucknotes.sync.FolderDoc
import com.example.fucknotes.sync.Kind
import com.example.fucknotes.sync.LocalDoc
import com.example.fucknotes.sync.LocalItem
import com.example.fucknotes.sync.LocalStore
import com.example.fucknotes.sync.MediaRef
import com.example.fucknotes.sync.NoteDoc
import com.example.fucknotes.sync.sha256
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.UUID
import kotlin.io.path.isRegularFile

internal val desktopJson = Json { ignoreUnknownKeys = true }

data class LibraryIndex(val notes: List<NoteDoc> = emptyList(), val folders: List<FolderDoc> = emptyList())

/** A replica. The only writes are remote applies and sync bookkeeping. */
class FileLocalStore(private val root: Path) : LocalStore {
    private val itemsDir = Files.createDirectories(root.resolve("items"))
    private val blobsDir = Files.createDirectories(root.resolve("blobs"))
    override val tempDir: File = Files.createDirectories(root.resolve("downloads")).toFile()

    private data class Key(val kind: Kind, val uid: String)

    @Serializable
    private data class Entry(
        val base: Base,
        val note: NoteDoc? = null,
        val folder: FolderDoc? = null,
        val stamp: String = base.rev,
    ) {
        val doc: Doc get() = checkNotNull(note ?: folder)
        val key: Key get() = Key(if (note != null) Kind.NOTE else Kind.FOLDER, doc.uid)
    }

    private val lock = Mutex()
    private val entries = Files.list(itemsDir).use { paths ->
        paths.filter { it.isRegularFile() && it.fileName.toString().endsWith(".json") }
            .map { path ->
                runCatching {
                    desktopJson.decodeFromString<Entry>(Files.readString(path)).also {
                        check((it.note == null) != (it.folder == null) && it.doc.uid.isNotBlank() && it.base.rev.isNotBlank())
                        check(path == itemPath(it.key))
                    }
                }.getOrNull()
            }.filter { it != null }.toList().filterNotNull().associateByTo(LinkedHashMap()) { it.key }
    }
    private val library = MutableStateFlow(snapshot())
    val index = library.asStateFlow()
    private val blobUpdates = MutableStateFlow(0L)
    val blobGeneration = blobUpdates.asStateFlow()
    private val verifiedBlobs = HashSet<String>()

    override suspend fun items(): List<LocalItem> = lock.withLock {
        entries.values.map { entry ->
            val (kind, uid) = entry.key
            LocalItem(kind, uid, entry.stamp, entry.base, entry.stamp, locked = entry.note?.locked == true)
        }
    }

    override suspend fun load(kind: Kind, uid: String): LocalDoc? = lock.withLock {
        entries[Key(kind, uid)]?.let { LocalDoc(it.doc, it.stamp) }
    }

    override suspend fun apply(doc: Doc, base: Base, expectedStamp: String?): Boolean = onDisk {
        // A compare-and-set stamp identifies the document, independently of its recorded base.
        val stamp = UUID.randomUUID().toString()
        val entry = when (doc) {
            is NoteDoc -> Entry(base, note = doc, stamp = stamp)
            is FolderDoc -> Entry(base, folder = doc, stamp = stamp)
        }
        val key = entry.key
        if (entries[key]?.stamp != expectedStamp) return@onDisk false
        save(entry)
        library.value = snapshot()
        true
    }

    override suspend fun applyRemoval(kind: Kind, uid: String, expectedStamp: String?): Boolean = onDisk {
        val key = Key(kind, uid)
        if (entries[key]?.stamp != expectedStamp) return@onDisk false
        Files.deleteIfExists(itemPath(key))
        if (entries.remove(key) != null) library.value = snapshot()
        true
    }

    override suspend fun markSynced(kind: Kind, uid: String, stamp: String, base: Base) = onDisk {
        val entry = entries[Key(kind, uid)]
        if (entry != null && entry.stamp == stamp && entry.base != base) save(entry.copy(base = base))
    }

    override suspend fun forget(kind: Kind, uid: String) = Unit
    override fun changes() = emptyFlow<Unit>()

    override suspend fun blob(ref: MediaRef): File? = onDisk {
        val path = blobPath(ref)
        if (!path.isRegularFile()) return@onDisk null
        if (ref.sha256 !in verifiedBlobs) {
            if (runCatching { digest(path) }.getOrNull() != ref.sha256) return@onDisk null
            verifiedBlobs.add(ref.sha256)
        }
        path.toFile()
    }

    override suspend fun addBlob(ref: MediaRef, file: File) = onDisk {
        val target = blobPath(ref)
        val source = file.toPath()
        require(digest(source) == ref.sha256) { "Downloaded media failed its checksum" }
        Files.move(source, target, ATOMIC_MOVE, REPLACE_EXISTING)
        verifiedBlobs.add(ref.sha256)
        blobUpdates.value++
        Unit
    }

    private suspend fun <T> onDisk(action: () -> T): T = withContext(Dispatchers.IO) { lock.withLock { action() } }

    private fun itemPath(key: Key) = itemsDir.resolve("${key.kind.key}.${sha256(key.uid)}.json")
    private fun blobPath(ref: MediaRef): Path {
        require(ref.sha256.matches(Regex("[0-9a-f]{64}"))) { "Invalid media checksum" }
        return blobsDir.resolve(ref.sha256)
    }

    private fun save(entry: Entry) {
        writeAtomically(itemPath(entry.key), desktopJson.encodeToString(entry))
        entries[entry.key] = entry
    }

    private fun snapshot() = LibraryIndex(entries.values.mapNotNull { it.note }, entries.values.mapNotNull { it.folder })
}

internal fun writeAtomically(path: Path, value: String, permissions: Set<java.nio.file.attribute.PosixFilePermission>? = null) {
    val temp = if (permissions == null) Files.createTempFile(path.parent, ".write-", ".tmp")
        else Files.createTempFile(path.parent, ".write-", ".tmp", java.nio.file.attribute.PosixFilePermissions.asFileAttribute(permissions))
    try {
        Files.writeString(temp, value)
        Files.move(temp, path, ATOMIC_MOVE, REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(temp)
    }
}

private fun digest(path: Path): String {
    val sha = MessageDigest.getInstance("SHA-256")
    DigestInputStream(Files.newInputStream(path), sha).use { it.transferTo(java.io.OutputStream.nullOutputStream()) }
    return java.util.HexFormat.of().formatHex(sha.digest())
}
