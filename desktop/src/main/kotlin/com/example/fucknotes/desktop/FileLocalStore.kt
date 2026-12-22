package com.example.fucknotes.desktop

import com.example.fucknotes.sync.Arrival
import com.example.fucknotes.sync.Base
import com.example.fucknotes.sync.Doc
import com.example.fucknotes.sync.FolderDoc
import com.example.fucknotes.sync.Kind
import com.example.fucknotes.sync.LocalDoc
import com.example.fucknotes.sync.LocalItem
import com.example.fucknotes.sync.LocalStore
import com.example.fucknotes.sync.MediaRef
import com.example.fucknotes.sync.NoteDoc
import com.example.fucknotes.sync.StateHash
import com.example.fucknotes.sync.WrongBytes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.isRegularFile

internal val desktopJson = Json { ignoreUnknownKeys = true }

/** An open note, whose writing may be ahead of its file. */
internal interface OpenNote {
    val busy: Boolean

    /**
     * Runs [commit], which puts another device's version in place, and shows [doc] (null: gone) in
     * one step no edit can fall into. Does nothing and returns false while there is unsaved writing.
     */
    fun replace(doc: NoteDoc?, commit: () -> Unit): Boolean
}

/**
 * The library on disk: a file for every folder and note, and the pictures by their SHA-256.
 *
 * Only headers stay in memory. A note's file is read when somebody opens, changes or sends it.
 */
class FileLocalStore(private val root: Path) : LocalStore, AutoCloseable {
    private val itemsDir = Files.createDirectories(root.resolve("items"))
    private val blobsDir = Files.createDirectories(root.resolve("blobs"))
    override val tempDir: File = Files.createDirectories(root.resolve("downloads")).toFile()

    private data class Key(val kind: Kind, val uid: String)

    @Serializable
    private data class Entry(
        /** Null for an item no other device has seen. */
        val base: Base? = null,
        val note: NoteDoc? = null,
        val folder: FolderDoc? = null,
        val stamp: String = base?.rev.orEmpty(),
        /** What [stamp] was when the item was last level with [base]. Up to 1.3.0 every stored item was level. */
        val syncedStamp: String? = stamp,
        /** Set, with neither document, on the record of an item the user deleted for good. */
        val removed: Removed? = null,
    ) {
        val doc: Doc? get() = note ?: folder
        val key: Key get() = removed?.let { Key(it.kind, it.uid) } ?: Key(if (note != null) Kind.NOTE else Kind.FOLDER, doc!!.uid)
        val valid: Boolean get() = listOfNotNull(note, folder, removed).size == 1 && key.uid.isNotBlank() && stamp.isNotBlank()
    }

    @Serializable
    private data class Removed(val kind: Kind, val uid: String)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val headerCache = HeaderCache(root.resolve("index.json"), scope) {
        lock.withLock { headers.values.filter { it.file.isNotEmpty() } }
    }
    /** Files that did not make sense. They are kept, and never taken for deleted notes. */
    private var damaged = 0
    private val headers: LinkedHashMap<Key, Header> = readHeaders()

    private val library = MutableStateFlow(snapshot())
    internal val index = library.asStateFlow()
    private val blobUpdates = MutableStateFlow(0L)
    internal val blobGeneration = blobUpdates.asStateFlow()
    private val verifiedBlobs = ConcurrentHashMap.newKeySet<String>()
    private val edits = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val open = ConcurrentHashMap<String, OpenNote>()
    internal val words = WordIndex(root.resolve("words.json"), scope) { (load(Kind.NOTE, it)?.doc as? NoteDoc)?.words() }

    // ---- what the engine calls -------------------------------------------------------------------

    override suspend fun items(): List<LocalItem> = lock.withLock {
        headers.values.filter { !it.removed || it.base != null }.map { header ->
            LocalItem(
                header.kind, header.uid, header.stamp.takeUnless { header.removed }, header.base, header.syncedStamp,
                removedByUser = header.removed, locked = header.note?.locked == true,
                busy = header.kind == Kind.NOTE && open[header.uid]?.busy == true,
            )
        }
    }

    override suspend fun load(kind: Kind, uid: String): LocalDoc? = onDisk {
        val header = headers[Key(kind, uid)]?.takeUnless { it.removed } ?: return@onDisk null
        // Folders are small enough to live in the index whole.
        header.folder?.let { return@onDisk LocalDoc(it, header.stamp) }
        read(itemPath(Key(kind, uid)))?.let { entry -> LocalDoc(checkNotNull(entry.doc), entry.stamp) }
    }

    override suspend fun apply(doc: Doc, base: Base, expectedStamp: String?): Boolean = onDisk {
        // The stamp names this very state of the item, whatever its recorded base is.
        val stamp = UUID.randomUUID().toString()
        val entry = when (doc) {
            is NoteDoc -> Entry(base, note = doc, stamp = stamp)
            is FolderDoc -> Entry(base, folder = doc, stamp = stamp)
        }
        if (liveStamp(entry.key) != expectedStamp) return@onDisk false
        val note = open[doc.uid].takeIf { doc is NoteDoc }
        if (note?.busy == true) return@onDisk false
        // Nothing is lost if the power goes now: the account still has this version.
        val stored = place(entry, durable = false) { move ->
            if (note == null) { move(); true } else note.replace(doc as NoteDoc, move)
        }
        if (stored) publish()
        stored
    }

    override suspend fun applyRemoval(kind: Kind, uid: String, expectedStamp: String?): Boolean = onDisk {
        val key = Key(kind, uid)
        if (liveStamp(key) != expectedStamp) return@onDisk false
        fun drop() { Files.deleteIfExists(itemPath(key)) }
        val note = open[uid].takeIf { kind == Kind.NOTE }
        if (note == null) drop() else if (!note.replace(null, ::drop)) return@onDisk false
        if (headers.remove(key) != null) publish()
        true
    }

    override suspend fun markSynced(kind: Kind, uid: String, stamp: String, base: Base) = onDisk {
        val key = Key(kind, uid)
        val header = headers[key] ?: return@onDisk
        if (header.base == base && header.syncedStamp == stamp) return@onDisk
        val entry = if (header.removed) removal(key, base) else read(itemPath(key))?.copy(base = base, syncedStamp = stamp)
        // An edit made while this version was on its way is not in it, and exists only here.
        if (entry != null) place(entry, durable = entry.stamp != stamp) { it(); true }
        headerCache.changed()
        countPending()
        if (header.removed) edits.tryEmit(Unit)
    }

    override suspend fun forget(kind: Kind, uid: String) = onDisk {
        val key = Key(kind, uid)
        if (headers[key]?.removed != true) return@onDisk
        Files.deleteIfExists(itemPath(key))
        headers.remove(key)
        publish()
    }

    override fun changes(): Flow<Unit> = edits

    override suspend fun blob(ref: MediaRef): File? = withContext(Dispatchers.IO) {
        val path = blobPath(ref.sha256)
        if (!path.isRegularFile()) return@withContext null
        if (ref.sha256 !in verifiedBlobs) {
            // One that cannot be read right now is not damaged, and stays.
            val found = runCatching { digest(path) }.getOrNull() ?: return@withContext null
            if (found != ref.sha256) {
                // Out of the way, so that the account's copy can take its place.
                runCatching { setAside(path) }
                present.remove(ref.sha256)
                countArrivals()
                return@withContext null
            }
            verifiedBlobs.add(ref.sha256)
        }
        path.toFile()
    }

    override suspend fun missingBlobs(): List<String> = lock.withLock {
        live().sortedByDescending { it.updatedAt }.flatMap { it.media }.distinct().filter { it !in present }
    }

    override suspend fun syncedBlobs(): Set<String> = lock.withLock {
        headers.values.filter { !it.removed && it.base != null }.flatMap { it.note?.media.orEmpty() }.filterTo(HashSet()) { it in present }
    }

    override suspend fun addBlob(sha256: String, file: File) = withContext(Dispatchers.IO) {
        val source = file.toPath()
        if (digest(source) != sha256) throw WrongBytes(sha256)
        moveInto(source, blobPath(sha256))
        verifiedBlobs.add(sha256)
        arrived(sha256)
    }

    // ---- what is here for reading offline --------------------------------------------------------

    /** The files that notes wait for, and how far each note is that waits for some. */
    internal class Arrivals(val files: Set<String> = emptySet(), val notes: Map<String, Arrival> = emptyMap())

    /** The names of the pictures and recordings that are here. An empty file is one that a full disk cut off. */
    private val present: MutableSet<String> by lazy {
        val names = ConcurrentHashMap.newKeySet<String>()
        Files.walkFileTree(blobsDir, emptySet(), 1, object : java.nio.file.SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): java.nio.file.FileVisitResult {
                if (attrs.isRegularFile && attrs.size() > 0) names += file.fileName.toString()
                return java.nio.file.FileVisitResult.CONTINUE
            }
        })
        names
    }

    private val arrivals = MutableStateFlow(Arrivals())
    internal val arriving = arrivals.asStateFlow()
    private val recount = Channel<Unit>(Channel.CONFLATED)

    init {
        // Beside the first picture of the window, which does not wait for this.
        scope.launch {
            for (ask in recount) arrivals.value = lock.withLock {
                val files = HashSet<String>()
                val notes = HashMap<String, Arrival>()
                for (note in live()) {
                    val missing = note.media.filter { it !in present }
                    if (missing.isEmpty()) continue
                    files += missing
                    if (note.deletedAt == null) notes[note.uid] = Arrival(missing.size, note.media.size)
                }
                Arrivals(files, notes)
            }
        }
        countArrivals()
    }

    private fun live(): List<NoteHead> = headers.values.mapNotNull { header -> header.note?.takeUnless { header.removed } }

    private fun countArrivals() { recount.trySend(Unit) }

    private fun arrived(sha256: String) {
        present.add(sha256)
        blobUpdates.value++
        countArrivals()
    }

    /** Whether a note names this file and it has yet to come. */
    internal suspend fun awaits(sha256: String): Boolean =
        withContext(Dispatchers.IO) { sha256 !in present && lock.withLock { live().any { sha256 in it.media } } }

    /** What the notes take up on this computer. */
    internal suspend fun bytesUsed(): Long = withContext(Dispatchers.IO) {
        listOf(itemsDir, blobsDir).sumOf { folder -> Files.list(folder).use { files -> files.mapToLong { runCatching { Files.size(it) }.getOrDefault(0) }.sum() } }
    }

    // ---- what the user does ----------------------------------------------------------------------

    /** How many folders and notes the account does not have as they are here. */
    private val pendingCount = MutableStateFlow(0).also { countPending(it) }
    internal val pending = pendingCount.asStateFlow()

    private fun countPending(into: MutableStateFlow<Int> = pendingCount) {
        into.value = headers.values.count { it.edited && !(it.removed && it.base == null) }
    }

    /** Stores [docs] as the user left them. Returns their new stamps. A note deleted meanwhile stays deleted. */
    internal suspend fun save(docs: List<Doc>, create: Boolean): List<String?> = withContext(NonCancellable) {
        onDisk {
            docs.map { doc ->
                val key = Key(if (doc is NoteDoc) Kind.NOTE else Kind.FOLDER, doc.uid)
                val old = headers[key]
                if ((old == null || old.removed) != create) return@map null
                store(doc, old)
            }.also { published() }
        }
    }

    internal suspend fun save(doc: Doc, create: Boolean = false): String? = save(listOf(doc), create).single()

    /** Changes notes from their files. Notes that are open must be changed through their session instead. */
    internal suspend fun edit(uids: Collection<String>, change: (NoteDoc) -> NoteDoc) = withContext(NonCancellable) {
        onDisk {
            for (uid in uids) {
                val old = headers[Key(Kind.NOTE, uid)]?.takeUnless { it.removed } ?: continue
                val note = read(itemPath(Key(Kind.NOTE, uid)))?.note ?: continue
                val next = change(note)
                if (next != note) store(next, old)
            }
            published()
        }
    }

    /** Deletes for good. The other devices are told, unless they never knew the item. */
    internal suspend fun remove(kind: Kind, uids: Collection<String>) = withContext(NonCancellable) {
        onDisk {
            for (uid in uids) {
                val key = Key(kind, uid)
                val old = headers[key]?.takeUnless { it.removed } ?: continue
                if (old.base != null) place(removal(key, old.base), durable = true) { it(); true }
                else {
                    Files.deleteIfExists(itemPath(key))
                    // Its first version may be on its way right now; then [markSynced] turns this into a record.
                    headers[key] = Header("", kind, uid, old.stamp, null, removed = true)
                }
            }
            published()
        }
    }

    /** Keeps [bytes] under their own SHA-256, which is returned. */
    internal suspend fun addMedia(bytes: ByteArray): String = withContext(Dispatchers.IO) {
        val name = digest(bytes)
        val target = blobPath(name)
        if (!target.isRegularFile() || Files.size(target) != bytes.size.toLong()) {
            writeAtomically(target, bytes)
            arrived(name)
        }
        verifiedBlobs.add(name)
        name
    }

    internal fun hold(uid: String, note: OpenNote) { check(open.putIfAbsent(uid, note) == null) { "The note is already open" } }
    internal fun release(uid: String, note: OpenNote) { open.remove(uid, note) }

    /** Clears files that no note has named for a week. Never when a note could not be read. */
    internal suspend fun clearUnusedMedia(now: Long = System.currentTimeMillis()): Int = onDisk {
        if (damaged > 0) return@onDisk 0
        val used = headers.values.flatMapTo(HashSet()) { it.note?.media.orEmpty() }
        val old = Files.list(blobsDir).use { paths ->
            paths.filter { it.fileName.toString() !in used && now - Files.getLastModifiedTime(it).toMillis() > WEEK_MS }.toList()
        }
        old.forEach { verifiedBlobs.remove(it.fileName.toString()); present.remove(it.fileName.toString()); Files.deleteIfExists(it) }
        old.size
    }

    /** Brings every note, folder and picture of [other] in, as things the account has not seen. Can be repeated. */
    internal suspend fun adopt(other: FileLocalStore): Int {
        for (path in withContext(Dispatchers.IO) { Files.list(other.blobsDir).use { it.toList() } }) {
            if (!blobsDir.resolve(path.fileName).isRegularFile()) withContext(Dispatchers.IO) {
                val copy = Files.createTempFile(tempDir.toPath(), "join-", ".part")
                Files.copy(path, copy, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                moveInto(copy, blobsDir.resolve(path.fileName))
                arrived(path.fileName.toString())
            }
        }
        var added = 0
        for (header in other.lock.withLock { other.headers.values.toList() }) {
            if (header.removed) continue
            val doc = other.load(header.kind, header.uid)?.doc ?: continue
            if (save(doc, create = true) != null) added++
        }
        return added
    }

    /** Writes what is still waiting. The store must not be used afterwards. */
    override fun close() {
        runBlocking { headerCache.flush(); words.flush() }
        scope.cancel()
    }

    // ---- files -----------------------------------------------------------------------------------

    private suspend fun <T> onDisk(action: () -> T): T = withContext(Dispatchers.IO) { lock.withLock { action() } }

    private fun liveStamp(key: Key) = headers[key]?.takeUnless { it.removed }?.stamp

    private fun removal(key: Key, base: Base) =
        Entry(base, stamp = UUID.randomUUID().toString(), syncedStamp = null, removed = Removed(key.kind, key.uid))

    private fun store(doc: Doc, old: Header?): String {
        val stamp = UUID.randomUUID().toString()
        val base = old?.takeUnless { it.removed }?.base
        val synced = old?.takeUnless { it.removed }?.syncedStamp
        place(Entry(base, doc as? NoteDoc, doc as? FolderDoc, stamp, synced), durable = true) { it(); true }
        return stamp
    }

    /** Writes [entry] beside its file and lets [commit] move it into place. [durable]: it exists nowhere else. */
    private fun place(entry: Entry, durable: Boolean, commit: (move: () -> Unit) -> Boolean): Boolean {
        check(entry.valid)
        val target = itemPath(entry.key)
        val temp = writeBeside(target, desktopJson.encodeToString(entry).toByteArray(), durable)
        try {
            if (entry.key !in headers && Files.exists(target)) setAside(target)
            if (!commit { moveInto(temp, target) }) return false
        } finally {
            Files.deleteIfExists(temp)
        }
        headers[entry.key] = entry.header(target, Files.readAttributes(target, BasicFileAttributes::class.java))
        if (entry.note?.locked == false) words.put(entry.note.uid, entry.stamp, entry.note.words()) else words.remove(entry.key.uid)
        return true
    }

    private fun published() {
        publish()
        edits.tryEmit(Unit)
    }

    private fun publish() {
        headerCache.changed()
        library.value = snapshot()
        countPending()
        countArrivals()
    }

    private fun snapshot(): LibraryIndex {
        val live = headers.values.filter { !it.removed }
        return LibraryIndex(live.mapNotNull { it.note }, live.mapNotNull { it.folder })
    }

    private fun Entry.header(path: Path, attributes: BasicFileAttributes) = Header(
        path.fileName.toString(), key.kind, key.uid, stamp, syncedStamp, base, note?.head(stamp), folder, removed != null,
        attributes.size(), attributes.modified(),
    )

    private fun BasicFileAttributes.modified() = lastModifiedTime().toInstant().let { it.epochSecond * 1_000_000 + it.nano / 1000 }

    private fun read(path: Path): Entry? =
        runCatching { desktopJson.decodeFromString<Entry>(Files.readString(path)).takeIf { it.valid && itemPath(it.key) == path } }.getOrNull()

    /** From the index where a file is as the index knew it; the others are read, all processors at once. */
    private fun readHeaders(): LinkedHashMap<Key, Header> {
        val known = headerCache.read().associateBy { it.file }
        val files = ArrayList<Pair<Path, BasicFileAttributes>>()
        Files.walkFileTree(itemsDir, emptySet(), 1, object : java.nio.file.SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): java.nio.file.FileVisitResult {
                val name = file.fileName.toString()
                if (attrs.isRegularFile && name.endsWith(".json")) files += file to attrs
                return java.nio.file.FileVisitResult.CONTINUE
            }
        })
        val found = files.parallelStream().map { (path, attributes) ->
            known[path.fileName.toString()]?.takeIf { it.size == attributes.size() && it.modified == attributes.modified() }
                ?: read(path)?.wholeOrUnread()?.header(path, attributes)
        }.toList()
        damaged = found.count { it == null }
        val changed = found.size != known.size || found.any { it != null && known[it.file] !== it }
        if (changed) headerCache.changed()
        return found.filterNotNull().associateByTo(LinkedHashMap(found.size * 2)) { Key(it.kind, it.uid) }
    }

    /**
     * Up to 1.3.0 a page whose file was not to be found was taken out of the note as it was stored,
     * beside the hash of the whole version. Such a note must never pass for that version, or the next
     * edit would take the page from every device. With a base nobody has, the engine reads the
     * version again, and an edit made before that is kept beside it.
     */
    private fun Entry.wholeOrUnread(): Entry {
        val whole = note == null || base == null || stamp != syncedStamp || note.hash().content == base.hash.content
        return if (whole) this else copy(base = Base("", emptyList(), StateHash("", "")))
    }

    /** A file nobody could read makes way for a good one, but is not thrown away. */
    private fun setAside(path: Path) {
        val folder = Files.createDirectories(root.resolve("damaged"))
        Files.move(path, folder.resolve("${System.currentTimeMillis()}-${path.fileName}"))
    }

    private fun itemPath(key: Key) = itemsDir.resolve("${key.kind.key}.${digest(key.uid.toByteArray())}.json")

    private fun blobPath(sha256: String): Path {
        require(sha256.matches(CHECKSUM)) { "Invalid media checksum" }
        return blobsDir.resolve(sha256)
    }

    private companion object {
        val CHECKSUM = Regex("[0-9a-f]{64}")
        const val WEEK_MS = 7L * 24 * 60 * 60 * 1000
    }
}
