package com.example.fucknotes.sync

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import java.io.File
import java.nio.file.Files

/** A device's notes in memory, with the user's side of things: edit, delete, hold open. */
class MemoryStore : LocalStore {
    private class Row(var doc: Doc?, var version: Int, var base: Base? = null, var synced: String? = null, var removed: Boolean = false)

    private val rows = LinkedHashMap<Pair<Kind, String>, Row>()
    private val blobs = HashMap<String, File>()
    private var versions = 0
    private val edits = MutableSharedFlow<Unit>(extraBufferCapacity = 64)
    val busy = mutableSetOf<String>()
    /** Runs right before a write is checked, to slip an edit in. */
    var beforeApply: (() -> Unit)? = null
    var applied = 0

    val notes: List<NoteDoc> get() = synchronized(this) { rows.values.mapNotNull { it.doc as? NoteDoc } }
    val folders: List<FolderDoc> get() = synchronized(this) { rows.values.mapNotNull { it.doc as? FolderDoc } }
    fun note(uid: String) = notes.firstOrNull { it.uid == uid }

    fun put(doc: Doc) = synchronized(this) {
        val row = rows.getOrPut((if (doc is NoteDoc) Kind.NOTE else Kind.FOLDER) to doc.uid) { Row(null, 0) }
        row.doc = doc; row.version = ++versions
        edits.tryEmit(Unit); Unit
    }

    fun edit(uid: String, change: NoteDoc.() -> NoteDoc) = put(note(uid)!!.change())

    fun deleteForever(kind: Kind, uid: String) = synchronized(this) {
        rows.getValue(kind to uid).apply { doc = null; removed = true }
        edits.tryEmit(Unit); Unit
    }

    /** A row lost without the user asking for it, as after a damaged database. */
    fun lose(uid: String) = synchronized(this) { rows.getValue(Kind.NOTE to uid).doc = null }

    fun addMedia(bytes: ByteArray): String = synchronized(this) {
        sha256(bytes).also { sha -> blobs[sha] = File(tempDir, sha).apply { writeBytes(bytes) } }
    }
    /** The file is gone although a note still names it, as after a bad disk. */
    fun loseMedia(sha: String) = synchronized(this) { blobs.remove(sha)?.delete() }
    fun media(sha: String): ByteArray? = synchronized(this) { blobs[sha] }?.readBytes()

    private fun Row.stamp() = doc?.let { "v$version" }

    override suspend fun items() = synchronized(this) {
        rows.map { (key, row) ->
            LocalItem(key.first, key.second, row.stamp(), row.base, row.synced, row.removed,
                locked = (row.doc as? NoteDoc)?.locked == true, busy = key.second in busy)
        }
    }

    override suspend fun load(kind: Kind, uid: String) = synchronized(this) {
        rows[kind to uid]?.let { row -> row.doc?.let { LocalDoc(it, row.stamp()!!) } }
    }

    override suspend fun apply(doc: Doc, base: Base, expectedStamp: String?): Boolean {
        beforeApply?.also { beforeApply = null }?.invoke()
        return synchronized(this) {
            val key = (if (doc is NoteDoc) Kind.NOTE else Kind.FOLDER) to doc.uid
            if (rows[key]?.stamp() != expectedStamp || doc.uid in busy) return false
            rows[key] = Row(doc, ++versions, base).also { it.synced = it.stamp() }
            applied++
            true
        }
    }

    override suspend fun applyRemoval(kind: Kind, uid: String, expectedStamp: String?) = synchronized(this) {
        if (rows[kind to uid]?.stamp() != expectedStamp || uid in busy) return@synchronized false
        rows.remove(kind to uid); true
    }

    override suspend fun markSynced(kind: Kind, uid: String, stamp: String, base: Base) = synchronized(this) {
        rows[kind to uid]?.let { it.base = base; it.synced = stamp }; Unit
    }

    override suspend fun forget(kind: Kind, uid: String) = synchronized(this) { rows.remove(kind to uid); Unit }
    override suspend fun blob(ref: MediaRef) = synchronized(this) { blobs[ref.sha256] }
    override suspend fun missingBlobs() = synchronized(this) { notes.flatMap { it.media }.map { it.sha256 }.distinct().filter { it !in blobs } }
    override suspend fun syncedBlobs() = synchronized(this) {
        rows.values.filter { it.base != null }.flatMap { (it.doc as? NoteDoc)?.media.orEmpty() }.mapTo(HashSet()) { it.sha256 }.apply { retainAll(blobs.keys) }
    }
    override suspend fun addBlob(sha256: String, file: File) = synchronized(this) {
        if (sha256(file.readBytes()) != sha256) throw WrongBytes(sha256)
        val target = File(tempDir, sha256); check(file.renameTo(target)); blobs[sha256] = target
    }
    override val tempDir: File = object : File(Files.createTempDirectory("sync-test").toString()) {
        override fun getUsableSpace() = space ?: super.getUsableSpace()
    }.apply { deleteOnExit() }
    /** Set to pretend how much room the disk has left. */
    @Volatile var space: Long? = null
    override fun changes(): Flow<Unit> = edits
}
