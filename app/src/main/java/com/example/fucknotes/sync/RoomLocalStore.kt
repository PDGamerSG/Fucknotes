package com.example.fucknotes.sync

import android.content.Context
import com.example.fucknotes.data.db.AppDatabase
import com.example.fucknotes.data.db.AttachmentEntity
import com.example.fucknotes.data.db.FolderEntity
import com.example.fucknotes.data.db.NoteEntity
import com.example.fucknotes.data.db.NoteTagCrossRef
import com.example.fucknotes.data.db.SyncBlobEntity
import com.example.fucknotes.data.db.SyncItemEntity
import com.example.fucknotes.data.db.TagEntity
import com.example.fucknotes.data.db.writeTransaction
import com.example.fucknotes.data.ink.InkCache
import com.example.fucknotes.data.model.AttachmentType
import com.example.fucknotes.data.model.MAX_NOTEBOOK_PAGES
import com.example.fucknotes.data.model.NoteType
import com.example.fucknotes.data.model.PageAppearance
import com.example.fucknotes.data.model.PaperStyle
import com.example.fucknotes.media.MediaStore
import com.example.fucknotes.reminder.ReminderScheduler
import com.example.fucknotes.ui.editor.ink.PageInkStore
import com.example.fucknotes.ui.editor.tabs.OpenTabs
import com.example.fucknotes.ui.home.PageCovers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** The app's rows are authoritative locally; only this adapter needs to know about remote ids. */
class RoomLocalStore internal constructor(
    private val context: Context,
    private val db: AppDatabase,
    private val openNotes: OpenNotes,
) : LocalStore {
    private val sync = db.syncDao()
    private val notes = db.noteDao()
    private val folders = db.folderDao()
    private val tags = db.tagDao()
    private val attachments = db.attachmentDao()
    private val json = Json { ignoreUnknownKeys = true }

    override val tempDir: File
        get() = File(MediaStore.mediaDir(context), "downloads").apply {
            check(isDirectory || mkdirs()) { "Cannot create sync download folder" }
        }

    override suspend fun items(): List<LocalItem> {
        findShortened()
        return itemsNow()
    }

    private val checking = Mutex()

    /**
     * Notes that an earlier version stored without one of their pages are fetched again. This reads
     * every note, so it is done once; a record of its own kind in the database says that it was.
     */
    suspend fun findShortened() = checking.withLock {
        if (sync.item(CHECKED, 0) != null) return@withLock
        sync.items().filter { it.kind == Kind.NOTE.key && it.baseJson != null }.forEach { record ->
            val stored = load(Kind.NOTE, record.uid) ?: return@forEach
            val base = json.decodeFromString<Base>(checkNotNull(record.baseJson))
            if (stored.stamp == record.syncedStamp && !base.isWhole(stored.doc as NoteDoc)) {
                markSynced(Kind.NOTE, record.uid, stored.stamp, Base.UNREAD)
            }
        }
        sync.put(SyncItemEntity(CHECKED, 0, CHECKED))
    }

    private suspend fun itemsNow(): List<LocalItem> = db.writeTransaction {
        val records = sync.items().associateByTo(mutableMapOf()) { it.kind to it.localId }
        suspend fun item(kind: Kind, id: Long, stamp: String, locked: Boolean = false): LocalItem {
            val record = records.remove(kind.key to id) ?: newIdentity(kind, id)
            return record.toItem(kind, stamp, locked, kind == Kind.NOTE && openNotes.isBusy(id))
        }
        buildList {
            folders.allFolders().forEach { add(item(Kind.FOLDER, it.id, it.stamp())) }
            sync.notes().forEach { add(item(Kind.NOTE, it.id, it.stamp(), it.locked)) }
            records.values.filter { it.baseJson != null }.forEach { record ->
                val kind = Kind.entries.first { it.key == record.kind }
                add(record.toItem(kind, null))
            }
        }
    }

    override suspend fun load(kind: Kind, uid: String): LocalDoc? = db.writeTransaction {
        val id = sync.itemByUid(kind.key, uid)?.localId ?: return@writeTransaction null
        when (kind) {
            Kind.FOLDER -> folders.getFolder(id)?.let { folder ->
                LocalDoc(
                    FolderDoc(uid, folder.name, folderUid(folder.parentId), folder.colorArgb,
                        folder.createdAt, folder.updatedAt),
                    folder.stamp(),
                )
            }
            Kind.NOTE -> {
                val note = notes.getNote(id) ?: return@writeTransaction null
                val media = attachments.forNote(id).mapNotNull { attachment ->
                    val blob = db.mediaHash(attachment.path) ?: return@mapNotNull null
                    attachment.toMedia(blob.sha256)
                }
                LocalDoc(note.toDoc(uid, folderUid(note.folderId), tags.namesForNote(id), media),
                    checkNotNull(sync.note(id)).stamp())
            }
        }
    }

    override suspend fun apply(doc: Doc, base: Base, expectedStamp: String?): Boolean = when (doc) {
        is FolderDoc -> db.writeTransaction {
            val record = sync.itemByUid(Kind.FOLDER.key, doc.uid)
            val old = record?.let { folders.getFolder(it.localId) }
            if (old?.stamp() != expectedStamp) return@writeTransaction false
            val parent = folderId(doc.parentUid)?.takeUnless { isDescendant(it, old?.id) }
            val next = FolderEntity(old?.id ?: 0, doc.name, parent, doc.colorArgb, doc.createdAt, doc.updatedAt)
            val id = if (old == null) folders.insert(next) else old.id.also { folders.update(next) }
            recordApplied(Kind.FOLDER, id, doc.uid, next.stamp(), base, record)
            true
        }
        is NoteDoc -> changeNote(doc.uid, expectedStamp) { record, old ->
            val next = doc.toEntity(old?.id ?: 0, folderId(doc.folderUid))
            val id = if (old == null) notes.insert(next) else old.id.also { notes.update(next) }
            val replacement = doc.media.map { ref ->
                ref.toAttachment(id, db.keepMediaPlace(context, ref.sha256, ref.extension).path)
            }
            val oldPaths = attachments.forNote(id).map { it.path }
            attachments.deleteForNote(id)
            replacement.forEach { attachments.insert(it) }
            tags.unlinkAll(id)
            doc.tags.distinct().forEach { name ->
                val tagId = tags.findByName(name)?.id ?: tags.insert(TagEntity(name = name))
                tags.link(NoteTagCrossRef(id, tagId))
            }
            recordApplied(Kind.NOTE, id, doc.uid, checkNotNull(sync.note(id)).stamp(), base, record)
            NoteChange(id, old, next.copy(id = id), oldPaths)
        }
    }

    override suspend fun applyRemoval(kind: Kind, uid: String, expectedStamp: String?): Boolean = when (kind) {
        Kind.FOLDER -> db.writeTransaction {
            val record = sync.itemByUid(kind.key, uid)
            val old = record?.let { folders.getFolder(it.localId) }
            if (old?.stamp() != expectedStamp) return@writeTransaction false
            if (old != null) {
                notes.detachFromFolders(listOf(old.id))
                folders.detachChildren(old.id, System.currentTimeMillis())
                folders.deleteAll(listOf(old.id))
            }
            record?.let { sync.forget(kind.key, it.localId) }
            true
        }
        Kind.NOTE -> changeNote(uid, expectedStamp) { record, old ->
            val paths = old?.let { attachments.forNote(it.id).map { row -> row.path } }.orEmpty()
            if (old != null) notes.delete(old)
            record?.let { sync.forget(kind.key, it.localId) }
            NoteChange(old?.id, old, null, paths)
        }
    }

    private class EditDuringApply : Exception()

    private data class NoteChange(val id: Long?, val old: NoteEntity?, val next: NoteEntity?, val oldPaths: List<String>)

    private suspend fun changeNote(
        uid: String,
        expectedStamp: String?,
        write: suspend (SyncItemEntity?, NoteEntity?) -> NoteChange,
    ): Boolean = withContext(Dispatchers.IO + NonCancellable) {
        var reserved: Long? = null
        var committed: NoteChange? = null
        try {
            val change = db.writeTransaction {
                val record = sync.itemByUid(Kind.NOTE.key, uid)
                val stamp = record?.let { sync.note(it.localId) }
                if (stamp?.stamp() != expectedStamp) return@writeTransaction null
                val old = stamp?.let { notes.getNote(it.id) }
                if (old != null) {
                    if (!withContext(Dispatchers.Main.immediate) { openNotes.reserve(old.id) }) {
                        return@writeTransaction null
                    }
                    reserved = old.id
                }
                val result = write(record, old)
                if (old != null && !withContext(Dispatchers.Main.immediate) { openNotes.canCommit(old.id) }) {
                    throw EditDuringApply()
                }
                result
            } ?: return@withContext false
            committed = change
            change.id?.let { id ->
                PageCovers.invalidate(context, id)
                if (change.old?.drawingJson != change.next?.drawingJson || change.next == null) {
                    InkCache.evict(id)
                    PageInkStore.forget(context, listOf(id))
                }
                updateReminder(id, change.old, change.next)
            }
            db.pruneMedia(change.oldPaths)
            true
        } catch (_: EditDuringApply) {
            false
        } finally {
            withContext(Dispatchers.Main.immediate) {
                reserved?.let { openNotes.finish(it, committed != null, committed?.next) }
                committed?.let { change ->
                    change.id?.let { id ->
                        if (change.next == null || change.next.deletedAt != null) OpenTabs.forget(id)
                        else OpenTabs.rename(id, change.next.title)
                    }
                }
            }
        }
    }

    private fun updateReminder(id: Long, old: NoteEntity?, next: NoteEntity?) {
        val oldAt = old?.takeIf { it.deletedAt == null }?.reminderAt
        val nextAt = next?.takeIf { it.deletedAt == null }?.reminderAt
        if (oldAt != nextAt || (nextAt != null && old?.title != next.title)) {
            if (nextAt == null) ReminderScheduler.cancel(context, id)
            else ReminderScheduler.schedule(context, id, checkNotNull(next).title, nextAt)
        }
    }

    override suspend fun markSynced(kind: Kind, uid: String, stamp: String, base: Base) {
        sync.markSynced(kind.key, uid, stamp, json.encodeToString(base))
    }

    override suspend fun forget(kind: Kind, uid: String) {
        db.writeTransaction {
            val record = sync.itemByUid(kind.key, uid) ?: return@writeTransaction
            val exists = when (kind) {
                Kind.NOTE -> sync.note(record.localId) != null
                Kind.FOLDER -> folders.getFolder(record.localId) != null
            }
            if (!exists) sync.forget(kind.key, record.localId)
        }
    }

    suspend fun resetBases() = sync.resetBases()

    /** Sync bookkeeping isn't observed, so recording a base cannot start another pass. */
    override fun changes(): Flow<Unit> =
        db.invalidationTracker.createFlow("notes", "folders", "attachments", "note_tags", emitInitialState = false)
            .map { }

    override suspend fun blob(ref: MediaRef): File? = db.writeTransaction { db.mediaFile(ref.sha256) }

    @Volatile private var lookedForLostFiles = false

    override suspend fun missingBlobs(): List<String> {
        if (!lookedForLostFiles) {
            awaitLostFiles()
            lookedForLostFiles = true
        }
        val elsewhere = sync.awaitedButHeld()
        if (elsewhere.isNotEmpty()) db.writeTransaction {
            elsewhere.distinctBy { it.awaited }.filter { File(it.held).isFile }.forEach { useInstead(it.awaited, it.held) }
        }
        return sync.awaitedBlobs()
    }

    /** A file that disappeared from the media folder is fetched again. Asked once, when the app starts. */
    private suspend fun awaitLostFiles() = withContext(Dispatchers.IO) {
        val folder = MediaStore.mediaDir(context)
        val names = folder.list()?.toHashSet() ?: return@withContext
        val lost = sync.heldPaths().filter { path ->
            val file = File(path)
            !(file.name in names && file.parentFile == folder) && !file.isFile
        }
        if (lost.isNotEmpty()) db.writeTransaction { lost.forEach { sync.setBlobSize(it, AWAITED) } }
    }

    override suspend fun syncedBlobs(): Set<String> = sync.syncedBlobs().toSet()

    override suspend fun addBlob(sha256: String, file: File) = withContext(Dispatchers.IO) {
        // Before the transaction: an editor's save must not wait for a long recording to be read.
        if (fileHash(file) != sha256) throw WrongBytes(sha256)
        val covers = db.writeTransaction {
            // None: the note was changed or deleted while the file was on its way.
            val places = sync.blobs(sha256).filter { it.size < 0 }.map { it.path }
            val target = places.firstOrNull()?.let(::File) ?: return@writeTransaction emptyList()
            check(file.renameTo(target)) { "Cannot move downloaded media" }
            sync.setBlobSize(target.path, target.length())
            places.drop(1).forEach { useInstead(it, target.path) }
            attachments.coversWith(target.path)
        }
        covers.forEach { PageCovers.invalidate(context, it) }
    }

    private suspend fun useInstead(awaited: String, held: String) {
        attachments.movePath(awaited, held)
        sync.forgetBlob(awaited)
    }

    val waiting: Flow<Map<Long, Arrival>> = db.observeWaiting()
    val noteCount: Flow<Int> = sync.observeNoteCount().distinctUntilChanged()

    /** What the notes take up on this device, their pictures and recordings included. */
    suspend fun bytesUsed(): Long = withContext(Dispatchers.IO) {
        val database = context.getDatabasePath(AppDatabase.NAME)
        val files = database.parentFile?.listFiles { file -> file.name.startsWith(database.name) }.orEmpty().asList() +
            MediaStore.mediaDir(context).listFiles().orEmpty()
        files.sumOf { if (it.isFile) it.length() else 0 }
    }

    private suspend fun newIdentity(kind: Kind, id: Long): SyncItemEntity =
        SyncItemEntity(kind.key, id, UUID.randomUUID().toString()).also { sync.put(it) }

    private suspend fun recordApplied(kind: Kind, id: Long, uid: String, stamp: String, base: Base, old: SyncItemEntity?) {
        // A missing row may be recreated with a new autoincrement id. Free its unique uid first.
        old?.takeIf { it.localId != id }?.let { sync.forget(kind.key, it.localId) }
        sync.put(SyncItemEntity(kind.key, id, uid, json.encodeToString(base), stamp))
    }

    private fun SyncItemEntity.toItem(kind: Kind, stamp: String?, locked: Boolean = false, busy: Boolean = false) =
        LocalItem(kind, uid, stamp, baseJson?.let { json.decodeFromString<Base>(it) }, syncedStamp, removedByUser, locked, busy)

    private suspend fun folderUid(id: Long?): String? {
        if (id == null || folders.getFolder(id) == null) return null
        return (sync.item(Kind.FOLDER.key, id) ?: newIdentity(Kind.FOLDER, id)).uid
    }

    private suspend fun folderId(uid: String?): Long? =
        uid?.let { sync.itemByUid(Kind.FOLDER.key, it)?.localId }?.takeIf { folders.getFolder(it) != null }

    private companion object { const val CHECKED = "checked-for-missing-pages" }

    private suspend fun isDescendant(parent: Long, child: Long?): Boolean {
        val seen = mutableSetOf<Long>()
        var id: Long? = parent
        while (id != null) {
            if (id == child || !seen.add(id)) return true
            id = folders.getFolder(id)?.parentId
        }
        return false
    }
}

private fun FolderEntity.stamp() = "$updatedAt:$createdAt:$parentId:$colorArgb:$name"

private fun NoteEntity.toDoc(uid: String, folderUid: String?, tags: List<String>, media: List<MediaRef>) =
    NoteDoc(uid, title, type.name, body, checklistJson, drawingJson, paperStyle.name, colorArgb,
        lineColorArgb, lineSpacingDp, pageFormat, pageCount, pagesExplicitlyCreated, appearance.name,
        media, documentJson, folderUid = folderUid, pinned = pinned, archived = archived, locked = locked, deletedAt = deletedAt,
        reminderAt = reminderAt, position = position, tags = tags, createdAt = createdAt, updatedAt = updatedAt)

private fun NoteDoc.toEntity(id: Long, folderId: Long?) = NoteEntity(
    id = id, title = title, body = body, type = enumOr(type, NoteType.TEXT),
    checklistJson = checklistJson, drawingJson = drawingJson, folderId = folderId,
    colorArgb = colorArgb, paperStyle = enumOr(paperStyle, PaperStyle.PLAIN), lineColorArgb = lineColorArgb,
    lineSpacingDp = lineSpacingDp, pageFormat = pageFormat, pageCount = pageCount.coerceIn(1, MAX_NOTEBOOK_PAGES),
    pagesExplicitlyCreated = pagesExplicitlyCreated, pinned = pinned, archived = archived, locked = locked,
    deletedAt = deletedAt, reminderAt = reminderAt, createdAt = createdAt, updatedAt = updatedAt,
    position = position, appearance = PageAppearance.fromStored(appearance), documentJson = documentJson,
)

private fun AttachmentEntity.toMedia(hash: String) = MediaRef(
    hash, syncExtension ?: File(path).extension, type.name, durationMs, createdAt, pageIndex, pageX, pageY, pageWidth, pageHeight,
)

private fun MediaRef.toAttachment(id: Long, path: String) = AttachmentEntity(
    noteId = id, path = path, type = enumOr(type, AttachmentType.IMAGE), durationMs = durationMs,
    createdAt = createdAt, pageIndex = pageIndex, pageX = x, pageY = y, pageWidth = width, pageHeight = height,
    syncExtension = extension,
)

private inline fun <reified T : Enum<T>> enumOr(name: String, fallback: T): T =
    enumValues<T>().firstOrNull { it.name == name } ?: fallback

/** Recheck references under the writer lock, after the transaction removing them has committed. */
internal suspend fun AppDatabase.pruneMedia(paths: Collection<String>) {
    if (paths.isEmpty()) return
    withContext(Dispatchers.IO) {
        writeTransaction {
            paths.toSet().filterNot { attachmentDao().referencesPath(it) }.forEach { path ->
                val file = File(path)
                if (!file.exists() || file.delete()) syncDao().forgetBlob(path)
            }
        }
    }
}

internal suspend fun AppDatabase.recordUserRemoval(kind: Kind, ids: List<Long>) {
    ids.chunked(900).forEach { chunk ->
        syncDao().markRemoved(kind.key, chunk)
        syncDao().forgetUnpublished(kind.key, chunk)
    }
}
