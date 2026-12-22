package com.example.fucknotes.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class SyncStatus(
    val phase: Phase = Phase.IDLE,
    val message: String = "",
    val done: Int = 0,
    val total: Int = 0,
    val lastSyncAt: Long = 0,
    /** Locked notes that were never synced; they stay on their device. */
    val heldBack: Int = 0,
    /** Why the missing pictures and recordings are not coming. Blank while nothing stands in their way. */
    val mediaProblem: String = "",
) {
    enum class Phase { IDLE, SYNCING, OFFLINE, SIGN_IN, ERROR }
}

/**
 * Keeps one device's notes level with the account's.
 *
 * Remote files are never overwritten. A change is a new file that names the versions it grew from;
 * the file it replaces is deleted afterwards. Whatever two devices do at the same moment, both
 * versions exist until some device has joined them, and joining is deterministic: devices that do
 * it at once write the same version under the same name. See the design in
 * docs/superpowers/specs/2026-12-21-device-sync-design.md.
 */
class SyncEngine(
    private val local: LocalStore,
    private val remote: RemoteStore,
    private val device: DeviceInfo,
    /** False for a device that only shows notes: it never writes notes, only its own device entry. */
    private val canWrite: Boolean = true,
    private val timing: Timing = Timing(),
    /** Downloads stop while this little space is left, so that there is always room to write. */
    spareBytes: Long = 100L * 1024 * 1024,
) {
    data class Timing(
        /** How often to look while things are changing, here or elsewhere. */
        val pollMs: Long = 2_000,
        /** How often once nothing has changed for [calmAfterMs]. */
        val calmPollMs: Long = 5_000,
        val calmAfterMs: Long = 120_000,
        val quietMs: Long = 600,
        val maxWaitMs: Long = 10_000,
        val heartbeatMs: Long = 60_000,
        val maxBackoffMs: Long = 60_000,
    )

    private val _status = MutableStateFlow(SyncStatus())
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    private val _devices = MutableStateFlow<List<DeviceInfo>>(emptyList())
    val devices: StateFlow<List<DeviceInfo>> = _devices.asStateFlow()

    private val lock = Mutex()

    /** Every remote file, by id. Filled by one listing, then kept level by the change feed. */
    private val files = ConcurrentHashMap<String, RemoteStore.RemoteFile>()
    private var cursor: String? = null
    private var lastHeartbeat = 0L

    /** Set when a pass left something for the next one: a busy note, a copy to fetch, a failure. */
    @Volatile private var unfinished = true

    /** When something last had to be synced, in either direction. */
    @Volatile private var lastActivity = System.currentTimeMillis()

    /** True until the first pass after a full listing is done: the time to clear leftovers. */
    private var tidying = true

    private val missing = MissingMedia(local, remote, ::blobFile, { files.remove(it) }, spareBytes)

    // ---- entry points ----------------------------------------------------------------------------

    /** One full pass and every missing file, whether or not anything seems to have changed. Throws what stopped it. */
    suspend fun syncOnce() {
        guarded { pass(force = true) }
        try {
            fetchMissing()
        } catch (error: Exception) {
            // While [run] is at work its next pass finds this out; here nobody else would say it.
            if (error !is CancellationException && !isDiskFull(error, local.tempDir)) report(error)
            throw error
        }
    }

    /** Syncs until cancelled. Problems end up in [status] and are tried again, ever less often. */
    suspend fun run(): Unit = coroutineScope {
        // Beside the passes, so that an edit does not wait for the five hundred pages of a PDF.
        val fetches = Channel<Unit>(Channel.CONFLATED)
        launch {
            for (signal in fetches) {
                try {
                    fetchMissing()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // Still marked as wanted: the next pass that gets through starts it again.
                }
            }
        }
        val edits = Channel<Unit>(Channel.CONFLATED)
        // A flag beside the channel: a signal received just as a wait times out would be lost.
        val edited = AtomicBoolean(true)
        launch { local.changes().collect { edited.set(true); edits.trySend(Unit) } }
        var backoff = 0L
        while (true) {
            val force = edited.getAndSet(false)
            backoff = try {
                guarded { pass(force) }
                if (missing.wanted) fetches.trySend(Unit)
                0
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                edited.set(true)
                (backoff * 2).coerceIn(timing.pollMs, timing.maxBackoffMs)
            }
            val calm = System.currentTimeMillis() - lastActivity > timing.calmAfterMs
            if (withTimeoutOrNull(maxOf(if (calm) timing.calmPollMs else timing.pollMs, backoff)) { edits.receive() } != null) {
                // Wait for a pause in the writing, but not for ever.
                withTimeoutOrNull(timing.maxWaitMs) {
                    while (withTimeoutOrNull(timing.quietMs) { edits.receive() } != null) { /* still writing */ }
                }
            }
        }
    }

    /** Takes a device off the list. A device that is still in use puts itself back. */
    suspend fun removeDevice(id: String) = guarded {
        refresh()
        filesNamed("$DEVICE.$id").forEach { drop(it) }
        publishDevices()
    }

    private suspend fun guarded(block: suspend () -> Unit) = lock.withLock {
        try {
            block()
        } catch (error: CancellationException) {
            _status.update { it.copy(phase = SyncStatus.Phase.IDLE, done = 0, total = 0) }
            throw error
        } catch (error: Exception) {
            unfinished = true
            report(error)
            throw error
        }
    }

    private fun report(error: Exception) {
        val phase = when (error) {
            is RemoteStore.SignInRequired -> SyncStatus.Phase.SIGN_IN
            is java.net.UnknownHostException, is java.net.SocketException, is java.net.SocketTimeoutException,
            is javax.net.ssl.SSLException -> SyncStatus.Phase.OFFLINE
            else -> SyncStatus.Phase.ERROR
        }
        val message = if (isDiskFull(error, local.tempDir)) DISK_FULL else error.message ?: error.javaClass.simpleName
        _status.update { it.copy(phase = phase, message = message, done = 0, total = 0) }
    }

    /** Brings the files that notes here name and this device lacks. Throws what stopped it. */
    private suspend fun fetchMissing() {
        try {
            missing.fetch()
            _status.update { it.copy(mediaProblem = "") }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (error is RemoteStore.SignInRequired) report(error)
            _status.update { it.copy(mediaProblem = if (isDiskFull(error, local.tempDir)) DISK_FULL else "") }
            throw error
        }
    }

    // ---- a pass ----------------------------------------------------------------------------------

    private class Pass(
        val items: Map<Pair<Kind, String>, LocalItem>,
        /** Versions read during this pass, by file id. */
        val read: ConcurrentHashMap<String, Revision> = ConcurrentHashMap(),
        val uploads: ConcurrentHashMap<String, Mutex> = ConcurrentHashMap(),
        val problems: MutableList<Exception> = java.util.Collections.synchronizedList(mutableListOf()),
    )

    private suspend fun pass(force: Boolean) {
        val changed = refresh()
        heartbeat()
        publishDevices()
        if (force || changed || unfinished) {
            var rounds = 0
            do {
                unfinished = false
                reconcile()
            } while (unfinished && ++rounds < MAX_ROUNDS)
            if (tidying && canWrite) returnLostBlobs()
            // A file here can turn out damaged long after it came.
            if (tidying) missing.wanted = true
            tidying = false
        }
        _status.update {
            it.copy(phase = SyncStatus.Phase.IDLE, message = "", done = 0, total = 0, lastSyncAt = System.currentTimeMillis())
        }
    }

    private suspend fun reconcile() {
        val pass = Pass(local.items().associateBy { it.kind to it.uid })
        val heads = files.values.mapNotNull(::headOf).groupBy { it.kind to it.uid }
        val keys = (pass.items.keys + heads.keys).filter { needsWork(pass.items[it], heads[it].orEmpty()) }
        val heldBack = pass.items.values.count { heldBack(it, heads[it.kind to it.uid].orEmpty()) }
        _status.update { it.copy(heldBack = heldBack) }
        if (keys.isEmpty()) return

        lastActivity = System.currentTimeMillis()
        val done = AtomicInteger()
        _status.update { it.copy(phase = SyncStatus.Phase.SYNCING, message = "", done = 0, total = keys.size) }
        suspend fun settleOne(key: Pair<Kind, String>) {
            try {
                settle(pass, key.first, key.second, heads[key].orEmpty())
            } catch (error: RemoteStore.Missing) {
                unfinished = true // someone replaced it while we were looking; look again
            } catch (error: Exception) {
                // A damaged item costs only itself, and with a full disk the edits made here still go
                // up; a lost login or connection stops the pass.
                val costsOnlyItself = error !is CancellationException && error !is RemoteStore.SignInRequired &&
                    (error !is IOException || isDiskFull(error, local.tempDir))
                if (!costsOnlyItself) throw error
                pass.problems += error
            }
            _status.update { it.copy(done = done.incrementAndGet()) }
        }

        // Folders first and parents first, so that a note finds its folder and a folder its parent.
        val (folders, notes) = keys.partition { it.first == Kind.FOLDER }
        parentsFirst(pass, folders, heads).forEach { settleOne(it) }
        val gate = Semaphore(PARALLEL)
        coroutineScope { notes.map { async { gate.withPermit { settleOne(it) } } }.awaitAll() }
        pass.problems.firstOrNull()?.let { first ->
            throw IllegalStateException(
                if (pass.problems.size == 1) "One item could not sync: ${first.message}"
                else "${pass.problems.size} items could not sync: ${first.message}", first,
            )
        }
    }

    private fun needsWork(item: LocalItem?, heads: List<Head>): Boolean = when {
        item?.busy == true -> { unfinishedLater(item, heads); false }
        item == null -> heads.size > 1 || heads.any { !it.deleted }
        heads.size > 1 -> true
        heldBack(item, heads) -> false
        item.stamp == null -> true
        heads.isEmpty() -> canWrite
        else -> heads.single().rev != item.base?.rev || (canWrite && item.stamp != item.syncedStamp)
    }

    /** A note being written in saves within a second, and that save starts a pass of its own. */
    private fun unfinishedLater(item: LocalItem, heads: List<Head>) {
        if (heads.any { it.rev != item.base?.rev }) busyBehind = true
    }

    @Volatile private var busyBehind = false

    private fun heldBack(item: LocalItem, heads: List<Head>) =
        item.locked && item.stamp != null && item.base == null && heads.isEmpty()

    private suspend fun settle(pass: Pass, kind: Kind, uid: String, found: List<Head>) {
        val item = pass.items[kind to uid]
        val head = oneHead(pass, kind, uid, found)
        when {
            item == null -> if (head != null && !head.deleted) accept(pass, kind, null, head)
            item.stamp == null -> settleGone(pass, item, head)
            head == null -> if (canWrite) pushNew(pass, item)
            head.rev == item.base?.rev -> if (canWrite && item.stamp != item.syncedStamp) pushEdit(pass, item, head)
            else -> catchUp(pass, item, head)
        }
    }

    /** The item is no longer on this device: spread the deletion, or bring the item back. */
    private suspend fun settleGone(pass: Pass, item: LocalItem, head: Head?) {
        if (head == null || head.deleted) return local.forget(item.kind, item.uid)
        val base = item.base
        if (canWrite && item.removedByUser && base != null) {
            val theirs = if (head.rev == base.rev) null else read(pass, head).note
            // Writing done elsewhere since, or a rescue from the trash, outlives the deletion.
            val outlives = theirs != null && (theirs.hash().content != base.hash.content || theirs.deletedAt == null)
            if (!outlives) {
                write(item.kind, item.uid, null, listOf(head to read(pass, head)))
                return local.forget(item.kind, item.uid)
            }
        }
        accept(pass, item.kind, item, head)
    }

    private suspend fun pushNew(pass: Pass, item: LocalItem) {
        val mine = local.load(item.kind, item.uid) ?: return
        val base = write(pass, mine.doc, emptyList())
        local.markSynced(item.kind, item.uid, mine.stamp, base)
    }

    private suspend fun pushEdit(pass: Pass, item: LocalItem, head: Head) {
        val mine = local.load(item.kind, item.uid) ?: return
        val base = checkNotNull(item.base)
        // Changed and changed back, or a touch that altered nothing that travels.
        if (mine.doc.hash() == base.hash) return local.markSynced(item.kind, item.uid, mine.stamp, base)
        val next = write(pass, mine.doc, base, head)
        local.markSynced(item.kind, item.uid, mine.stamp, next)
    }

    /** The account moved on since this device last looked. */
    private suspend fun catchUp(pass: Pass, item: LocalItem, head: Head) {
        if (!canWrite || item.stamp == item.syncedStamp) return accept(pass, item.kind, item, head)
        val mine = local.load(item.kind, item.uid) ?: return
        val doc = mine.doc
        val now = item.copy(stamp = mine.stamp)
        if (item.base != null && doc.hash() == item.base.hash) return accept(pass, item.kind, now, head)
        if (head.deleted) {
            // Deleted there, edited here: a note with new writing stays, unless it is trash here too.
            if (doc !is NoteDoc || doc.deletedAt != null) return accept(pass, item.kind, now, head)
            val base = write(pass, doc, listOf(head to read(pass, head)))
            return local.markSynced(item.kind, item.uid, mine.stamp, base)
        }
        val revision = read(pass, head)
        val theirs = checkNotNull(revision.doc)
        val theirHash = theirs.hash()
        if (doc !is NoteDoc || theirs !is NoteDoc) {
            if (doc.hash() == theirHash || theirs.updatedAt > doc.updatedAt) return accept(pass, item.kind, now, head)
            val base = write(pass, doc, listOf(head to revision))
            return local.markSynced(item.kind, item.uid, mine.stamp, base)
        }
        val merged = merge(doc, theirs, item.base?.hash)
        merged.spare?.let { keepAsCopy(pass, it, revision) }
        if (merged.note.hash() == theirHash) return accept(pass, item.kind, now, head)
        val base = write(pass, merged.note, listOf(head to revision))
        val same = merged.note.hash() == doc.hash()
        if (same || !local.apply(merged.note, base, mine.stamp)) {
            // Ours holds the writing, or was edited in the meantime: it is the next edit on top.
            if (same || merged.note.hash().content == doc.hash().content) local.markSynced(item.kind, item.uid, mine.stamp, base)
            if (!same) unfinished = true
        }
    }

    /** Makes this device's copy the remote version, unless it changed since [item] was read. */
    private suspend fun accept(pass: Pass, kind: Kind, item: LocalItem?, head: Head) {
        val uid = head.uid
        if (head.deleted) {
            if (item?.stamp != null) { if (!local.applyRemoval(kind, uid, item.stamp)) unfinished = true }
            else if (item != null) local.forget(kind, uid)
            return
        }
        val revision = read(pass, head)
        var doc = checkNotNull(revision.doc) { "Empty version ${head.rev}" }
        val base = Base(revision.rev, revision.ancestors, doc.hash())
        if (doc is FolderDoc && wouldLoop(doc)) doc = doc.copy(parentUid = null)
        if (!local.apply(doc, base, item?.stamp)) unfinished = true
        else if (doc is NoteDoc && doc.media.isNotEmpty()) missing.wanted = true
    }

    /** Two devices can each put one of two folders into the other; neither may end up in itself. */
    private suspend fun wouldLoop(folder: FolderDoc): Boolean {
        var parent = folder.parentUid
        var steps = 0
        while (parent != null && steps++ < 64) {
            if (parent == folder.uid) return true
            parent = (local.load(Kind.FOLDER, parent)?.doc as? FolderDoc)?.parentUid
        }
        return parent != null
    }

    private suspend fun parentsFirst(
        pass: Pass, keys: List<Pair<Kind, String>>, heads: Map<Pair<Kind, String>, List<Head>>,
    ): List<Pair<Kind, String>> {
        val parents = keys.associateWith { key ->
            heads[key].orEmpty().firstOrNull { !it.deleted }?.let { head ->
                // What is wrong with it comes out when the folder itself is settled.
                try { read(pass, head).folder?.parentUid } catch (_: RemoteStore.Missing) { null } catch (_: Revision.Damaged) { null }
            }
        }
        fun depth(key: Pair<Kind, String>): Int {
            var at = parents[key]
            var depth = 0
            while (at != null && depth < 64) { depth++; at = parents[Kind.FOLDER to at] }
            return depth
        }
        return keys.sortedBy(::depth)
    }

    // ---- versions --------------------------------------------------------------------------------

    /** One version of one item, as its remote file name tells it. */
    private class Head(val file: RemoteStore.RemoteFile, val kind: Kind, val uid: String, val rev: String, val deleted: Boolean)

    private fun headOf(file: RemoteStore.RemoteFile): Head? {
        val parts = file.name.split('.')
        if (parts.size !in 3..4) return null
        val kind = Kind.entries.firstOrNull { it.key == parts[0] } ?: return null
        return Head(file, kind, parts[1], parts[2], parts.getOrNull(3) == DELETED)
    }

    /** Brings the versions found for an item down to the one that counts, joining them if need be. */
    private suspend fun oneHead(pass: Pass, kind: Kind, uid: String, found: List<Head>): Head? {
        // The same version twice: an upload whose answer was lost, or two devices joining at once.
        val distinct = found.groupBy { it.rev }.map { (_, same) ->
            same.minBy { it.file.id }.also { keep -> same.filter { it !== keep }.forEach { discard(it) } }
        }
        if (distinct.size <= 1) return distinct.singleOrNull()

        // The usual case: the version this device has, and one written on top of it. Its writer is
        // about to remove the old file, so there is no need to read it or to remove it as well.
        val known = pass.items[kind to uid]?.base?.rev
        val unread = distinct.filter { it.rev != known }.map { it to read(pass, it) }
        val replaced = distinct.firstOrNull { head -> head.rev == known && unread.any { (_, revision) -> revision.ancestors.any { it.rev == head.rev } } }
        replaced?.let { if (tidying) discard(it) else files.remove(it.file.id) }
        val versions = (distinct - setOfNotNull(replaced)).map { it to read(pass, it) }
        val outdated = versions.filter { (head, _) ->
            versions.any { (other, revision) -> other !== head && revision.ancestors.any { it.rev == head.rev } }
        }
        outdated.forEach { discard(it.first) }
        val current = versions - outdated.toSet()
        val live = current.filter { !it.first.deleted }
        if (current.size == 1 || live.size <= 1) {
            val keep = live.firstOrNull() ?: current.minBy { it.first.rev }
            current.filter { it !== keep }.forEach { discard(it.first) }
            return keep.first
        }

        // Newest first, so every device joins them in the same order.
        val order = live.sortedWith(compareByDescending<Pair<Head, Revision>> { it.second.doc?.updatedAt }.thenBy { it.first.rev })
        if (!canWrite) return order.first().first
        val (first, rest) = order.first() to order.drop(1)
        var doc = checkNotNull(first.second.doc)
        for ((_, revision) in rest) {
            val ours = doc
            val theirs = revision.doc
            if (ours is NoteDoc && theirs is NoteDoc) {
                val joined = merge(ours, theirs, commonState(first.second, revision))
                joined.spare?.let { keepAsCopy(pass, it, revision) }
                doc = joined.note
            }
        }
        if (doc.hash() == checkNotNull(first.second.doc).hash()) {
            rest.forEach { discard(it.first) }
            current.filter { it.first.deleted }.forEach { discard(it.first) }
            return first.first
        }
        val rev = UUID.nameUUIDFromBytes(order.map { it.first.rev }.sorted().joinToString("+").toByteArray()).toString()
        // Another device may be joining them too, and one version must read the same whoever wrote it.
        write(pass, doc, current, rev, by = first.second.device)
        return files.values.mapNotNull(::headOf).first { it.kind == kind && it.uid == uid && it.rev == rev }
    }

    private fun commonState(a: Revision, b: Revision): StateHash? {
        val known = b.ancestors.associateBy { it.rev }
        return a.ancestors.firstNotNullOfOrNull { known[it.rev]?.hash }
    }

    /** Keeps [note], a version that lost, as a note of its own. Its uid follows from the version. */
    private suspend fun keepAsCopy(pass: Pass, note: NoteDoc, from: Revision) {
        val uid = UUID.nameUUIDFromBytes("${note.uid}:${from.rev}".toByteArray()).toString()
        unfinished = true
        if (files.values.any { headOf(it)?.uid == uid }) return
        val place = from.device.ifBlank { "another device" }
        val copy = note.copy(uid = uid, title = "${note.title.ifBlank { "Untitled" }} (from $place)", position = note.position + 1, deletedAt = null)
        write(pass, copy, emptyList(), rev = uid)
    }

    private suspend fun read(pass: Pass, head: Head): Revision {
        pass.read[head.file.id]?.let { return it }
        val bytes = try {
            remote.read(head.file.id)
        } catch (error: RemoteStore.Missing) {
            files.remove(head.file.id)
            throw error
        }
        return Revision.decode(bytes).also { pass.read[head.file.id] = it }
    }

    private suspend fun write(pass: Pass, doc: Doc, base: Base, over: Head): Base {
        if (doc is NoteDoc) sendBlobs(pass, doc.media)
        return write(kindOf(doc), doc.uid, doc, listOf(Ancestor(base.rev, base.hash)) + base.ancestors, listOf(over), newRev())
    }

    private suspend fun write(pass: Pass, doc: Doc, over: List<Pair<Head, Revision>>, rev: String = newRev(), by: String = device.name): Base {
        if (doc is NoteDoc) sendBlobs(pass, doc.media)
        return write(kindOf(doc), doc.uid, doc, over, rev, by)
    }

    private suspend fun write(kind: Kind, uid: String, doc: Doc?, over: List<Pair<Head, Revision>>, rev: String = newRev(), by: String = device.name): Base {
        val ancestors = over.map { (head, revision) -> Ancestor(head.rev, revision.doc?.hash() ?: GONE) } +
            over.flatMap { it.second.ancestors }
        return write(kind, uid, doc, ancestors.distinctBy { it.rev }, over.map { it.first }, rev, by)
    }

    /** Writes a version, then removes the ones it replaces. In that order a crash loses nothing. */
    private suspend fun write(kind: Kind, uid: String, doc: Doc?, ancestors: List<Ancestor>, over: List<Head>, rev: String, by: String = device.name): Base {
        check(canWrite) { "This device only shows notes" }
        val base = Base(rev, ancestors.take(Revision.MAX_ANCESTORS), doc?.hash() ?: GONE)
        val revision = Revision(
            rev = rev, ancestors = base.ancestors, device = by, hash = base.hash,
            note = doc as? NoteDoc, folder = doc as? FolderDoc,
        )
        val name = listOfNotNull(kind.key, uid, rev, DELETED.takeIf { doc == null }).joinToString(".")
        remote.create(name, revision.encode()).let { files[it.id] = it }
        over.forEach { discard(it) }
        return base
    }

    private fun kindOf(doc: Doc) = if (doc is NoteDoc) Kind.NOTE else Kind.FOLDER

    private fun newRev() = UUID.randomUUID().toString()

    private suspend fun discard(head: Head) { if (canWrite) drop(head.file) }

    private suspend fun drop(file: RemoteStore.RemoteFile) {
        remote.delete(file.id)
        files.remove(file.id)
    }

    // ---- pictures and recordings -----------------------------------------------------------------

    private fun filesNamed(name: String) = files.values.filter { it.name == name }

    private fun blobFile(sha256: String) = filesNamed("$BLOB.$sha256").minByOrNull { it.id }

    /**
     * Puts the bytes up before the version that names them. A file this device is itself still
     * waiting for is skipped, but the version keeps naming it: only the user takes a page away.
     */
    private suspend fun sendBlobs(pass: Pass, media: List<MediaRef>) {
        val gate = Semaphore(PARALLEL)
        coroutineScope {
            media.distinctBy { it.sha256 }.map { ref ->
                // Two notes can share a picture; it travels once.
                async { gate.withPermit { pass.uploads.getOrPut(ref.sha256) { Mutex() }.withLock { sendBlob(ref) } } }
            }.awaitAll()
        }
    }

    private suspend fun sendBlob(ref: MediaRef) {
        if (blobFile(ref.sha256) != null) return
        local.blob(ref)?.let { file -> remote.create("$BLOB.${ref.sha256}", file).let { files[it.id] = it } }
    }

    /** A file that the account has lost comes back from any device that still has it. */
    private suspend fun returnLostBlobs() {
        val known = files.values.mapNotNullTo(HashSet()) { file -> file.name.removePrefix("$BLOB.").takeIf { it != file.name } }
        (local.syncedBlobs() - known).forEach { sendBlob(MediaRef(it, extension = "", type = "")) }
    }

    // ---- the remote index and the device list ----------------------------------------------------

    /** Brings [files] level with the server. True when anything about notes or folders changed. */
    private suspend fun refresh(): Boolean {
        val since = cursor
        if (since == null) {
            val listing = remote.list()
            files.clear()
            listing.files.forEach { files[it.id] = it }
            cursor = listing.cursor
            return true
        }
        val delta = remote.changesSince(since)
        var changed = busyBehind
        busyBehind = false
        delta.removedIds.forEach { id -> files.remove(id)?.let { if (headOf(it) != null) changed = true } }
        delta.changed.forEach { file ->
            if (files.put(file.id, file) == file) return@forEach
            if (headOf(file) != null) changed = true
            // A version can be seen before the pictures it names, which were there first.
            if (file.name.startsWith("$BLOB.")) missing.wanted = true
        }
        cursor = delta.cursor
        return changed
    }

    private suspend fun heartbeat() {
        val now = System.currentTimeMillis()
        val mine = filesNamed("$DEVICE.${device.id}").sortedBy { it.id }
        if (mine.isNotEmpty() && now - lastHeartbeat < timing.heartbeatMs) return
        val description = syncJson.encodeToString(device.copy(lastSeenAt = remote.serverNow()))
        val file = mine.firstOrNull()
        if (file == null) remote.create("$DEVICE.${device.id}", ByteArray(0), description).let { files[it.id] = it }
        else {
            try {
                remote.describe(file.id, description)
                files[file.id] = file.copy(description = description)
            } catch (_: RemoteStore.Missing) {
                files.remove(file.id)
                return heartbeat()
            }
        }
        mine.drop(1).forEach { drop(it) }
        lastHeartbeat = now
    }

    private fun publishDevices() {
        // Shown against this device's clock, which can be off from the server's.
        val skew = System.currentTimeMillis() - remote.serverNow()
        _devices.value = files.values.filter { it.name.startsWith("$DEVICE.") }
            .mapNotNull { runCatching { syncJson.decodeFromString<DeviceInfo>(it.description) }.getOrNull() }
            .groupBy { it.id }.map { (_, same) -> same.maxBy { it.lastSeenAt } }
            .map { it.copy(lastSeenAt = it.lastSeenAt + skew) }
            .sortedWith(compareByDescending<DeviceInfo> { it.id == device.id }.thenByDescending { it.lastSeenAt })
    }

    private companion object {
        const val BLOB = "blob"
        const val DEVICE = "device"
        const val DELETED = "del"
        const val PARALLEL = 4
        const val MAX_ROUNDS = 4
        val GONE = StateHash("", "")
    }
}
