package com.example.fucknotes.data.backup

import android.content.Context
import android.net.Uri
import com.example.fucknotes.data.db.AppDatabase
import com.example.fucknotes.data.db.AttachmentEntity
import com.example.fucknotes.data.db.FolderEntity
import com.example.fucknotes.data.db.NoteEntity
import com.example.fucknotes.data.db.NoteTagCrossRef
import com.example.fucknotes.data.db.TagEntity
import com.example.fucknotes.data.db.SyncItemEntity
import com.example.fucknotes.data.db.writeTransaction
import com.example.fucknotes.data.ink.InkCache
import com.example.fucknotes.sync.Kind
import com.example.fucknotes.sync.keepMediaPlace
import com.example.fucknotes.sync.pruneMedia
import com.example.fucknotes.ui.editor.ink.PageInkStore
import com.example.fucknotes.ui.home.PageCovers
import com.example.fucknotes.data.model.AttachmentType
import com.example.fucknotes.data.model.NoteType
import com.example.fucknotes.data.model.PaperStyle
import com.example.fucknotes.media.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Local backup and restore.
 *
 * A backup is a zip holding `data.json` plus every attachment file under `media/`, so a restore on
 * a fresh install brings images and voice notes back with the text.
 */
class BackupManager(private val context: Context, private val db: AppDatabase) {

    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

    @Serializable
    data class Payload(
        val version: Int = 1,
        val exportedAt: Long = System.currentTimeMillis(),
        val notes: List<NoteDto> = emptyList(),
        val folders: List<FolderDto> = emptyList(),
        val tags: List<TagDto> = emptyList(),
        val noteTags: List<NoteTagDto> = emptyList(),
        val attachments: List<AttachmentDto> = emptyList(),
    )

    @Serializable
    data class NoteDto(
        val id: Long, val title: String, val body: String, val type: String,
        val checklistJson: String, val drawingJson: String, val folderId: Long?,
        val colorArgb: Int, val paperStyle: String, val pinned: Boolean, val archived: Boolean,
        val locked: Boolean, val deletedAt: Long?, val reminderAt: Long?,
        val createdAt: Long, val updatedAt: Long,
        // Paper, added after the first format: a backup written by an older build has none of
        // these, and the defaults are exactly the "unset" values the app already understands.
        val lineColorArgb: Int = 0,
        val lineSpacingDp: Int = 0,
        val pageFormat: String = "A4",
        val pageCount: Int = 1,
        val pagesExplicitlyCreated: Boolean = false,
        /** Manual shelf position; a backup from before manual order restores in creation order. */
        val position: Long = 0,
        /** Light, dark or the app's own; empty in a backup from before it was carried. */
        val appearance: String = "",
        val syncUid: String? = null,
        /** A document's own JSON; its words are in [body]. */
        val documentJson: String = "",
    )

    @Serializable
    data class FolderDto(
        val id: Long, val name: String, val parentId: Long?, val colorArgb: Int, val createdAt: Long,
        val updatedAt: Long = createdAt, val syncUid: String? = null,
    )

    @Serializable
    data class TagDto(val id: Long, val name: String, val colorArgb: Int)

    @Serializable
    data class NoteTagDto(val noteId: Long, val tagId: Long)

    @Serializable
    data class AttachmentDto(
        val id: Long, val noteId: Long, val fileName: String,
        val type: String, val durationMs: Long, val createdAt: Long,
        val pageIndex: Int? = null, val pageX: Float = 0f, val pageY: Float = 0f,
        val pageWidth: Float = 0f, val pageHeight: Float = 0f, val syncExtension: String? = null,
        /** Only for a file that had yet to come from the account, so that it still can after a restore. */
        val awaitedSha256: String? = null,
    )

    /** Writes a full backup zip to [target] (a SAF document uri). Returns the note count written. */
    suspend fun exportTo(target: Uri): Int = withContext(Dispatchers.IO) {
        val notes = db.noteDao().allNotes()
        val attachments = db.attachmentDao().allAttachments()
        val identities = db.syncDao().items().associateBy { it.kind to it.localId }
        val awaited = db.syncDao().awaitedRecords().associate { it.path to it.sha256 }
        val payload = Payload(
            // A build from before documents would restore one as its bare words, so it has to refuse.
            version = if (notes.any { it.type == NoteType.DOCUMENT }) FORMAT_VERSION else 1,
            notes = notes.map { it.toDto(identities[Kind.NOTE.key to it.id]?.uid) },
            folders = db.folderDao().allFolders().map {
                FolderDto(it.id, it.name, it.parentId, it.colorArgb, it.createdAt, it.updatedAt,
                    identities[Kind.FOLDER.key to it.id]?.uid)
            },
            tags = db.tagDao().allTags().map { TagDto(it.id, it.name, it.colorArgb) },
            noteTags = db.tagDao().allCrossRefs().map { NoteTagDto(it.noteId, it.tagId) },
            attachments = attachments.map {
                AttachmentDto(it.id, it.noteId, File(it.path).name, it.type.name, it.durationMs, it.createdAt,
                    it.pageIndex, it.pageX, it.pageY, it.pageWidth, it.pageHeight, it.syncExtension, awaited[it.path])
            },
        )

        context.contentResolver.openOutputStream(target)?.use { raw ->
            ZipOutputStream(raw.buffered()).use { zip ->
                zip.putNextEntry(ZipEntry(ENTRY_DATA))
                zip.write(json.encodeToString(payload).toByteArray())
                zip.closeEntry()

                attachments.distinctBy { it.path }.forEach { attachment ->
                    val file = File(attachment.path)
                    if (!file.exists()) return@forEach
                    zip.putNextEntry(ZipEntry("$DIR_MEDIA${file.name}"))
                    file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        } ?: error("Could not open the backup destination for writing")

        notes.size
    }

    /**
     * Restores from [source]. Existing rows are replaced by id, so restoring the same backup twice
     * is idempotent rather than duplicating every note.
     */
    suspend fun importFrom(source: Uri): Int = withContext(Dispatchers.IO) {
        var payload: Payload? = null
        val staged = mutableMapOf<String, File>()
        try {
            context.contentResolver.openInputStream(source)?.use { raw ->
                ZipInputStream(raw.buffered()).use { zip ->
                    var entry: ZipEntry? = zip.nextEntry
                    while (entry != null) {
                        val name = entry.name
                        when {
                            name == ENTRY_DATA -> payload = json.decodeFromString(zip.readBytes().decodeToString())
                            name.startsWith(DIR_MEDIA) && !entry.isDirectory -> {
                                // Import never overwrites a path shared with an existing note.
                                val fileName = File(name).name
                                val out = MediaStore.newFile(context, File(fileName).extension)
                                staged.put(fileName, out)?.delete()
                                out.outputStream().use { zip.copyTo(it) }
                            }
                        }
                        zip.closeEntry()
                        entry = zip.nextEntry
                    }
                }
            } ?: error("Could not open the backup file for reading")

            val data = payload ?: error("Backup file has no data.json")
            require(data.version <= FORMAT_VERSION) { "Backup was made by a newer version of the app" }
            withContext(NonCancellable) {
                val replacedPaths = restore(data, staged)
                staged.clear() // Room owns these files once the transaction commits.
                db.pruneMedia(replacedPaths)
                data.notes.forEach { note ->
                    PageCovers.invalidate(context, note.id)
                    InkCache.evict(note.id)
                    PageInkStore.forget(context, listOf(note.id))
                }
            }
            data.notes.size
        } finally {
            staged.values.forEach { it.delete() }
        }
    }

    private suspend fun restore(data: Payload, staged: Map<String, File>): List<String> = db.writeTransaction {
        val folders = db.folderDao()
        val notes = db.noteDao()
        val tags = db.tagDao()
        val attachments = db.attachmentDao()
        val now = System.currentTimeMillis()
        val touched = mutableSetOf<Long>()

        data.folders.forEach { folder ->
            val old = folders.getFolder(folder.id)
            invalidateIdentity(Kind.FOLDER, folder.id, old?.createdAt, folder.createdAt, folder.syncUid)
            folders.upsertAll(listOf(FolderEntity(folder.id, folder.name, folder.parentId, folder.colorArgb,
                folder.createdAt, old?.let { maxOf(now, it.updatedAt + 1) } ?: folder.updatedAt)))
        }
        data.notes.forEach { note ->
            val old = notes.getNote(note.id)
            invalidateIdentity(Kind.NOTE, note.id, old?.createdAt, note.createdAt, note.syncUid)
            notes.upsertAll(listOf(note.toEntity().let {
                if (old == null) it else it.copy(updatedAt = maxOf(now, old.updatedAt + 1))
            }))
        }
        val oldTags = if (data.tags.isEmpty()) emptyMap() else tags.allTags().associateBy { it.id }
        data.tags.forEach { tag ->
            val existing = oldTags[tag.id]
            if (existing != null && existing.name != tag.name) touched += tags.notesWithTag(tag.id)
        }
        tags.upsertAll(data.tags.map { TagEntity(it.id, it.name, it.colorArgb) })
        tags.upsertCrossRefs(data.noteTags.map { NoteTagCrossRef(it.noteId, it.tagId) })
        touched += data.noteTags.map { it.noteId }

        val oldAttachments = if (data.attachments.isEmpty()) emptyMap()
            else attachments.allAttachments().associateBy { it.id }
        val replacedPaths = mutableListOf<String>()
        val usedNames = mutableSetOf<String>()
        data.attachments.forEach { attachment ->
            val file = staged[attachment.fileName] ?: attachment.awaitedSha256?.let {
                db.keepMediaPlace(context, it, attachment.syncExtension ?: File(attachment.fileName).extension)
            } ?: return@forEach
            usedNames += attachment.fileName
            oldAttachments[attachment.id]?.let {
                touched += it.noteId
                replacedPaths += it.path
            }
            touched += attachment.noteId
            attachments.upsertAll(listOf(AttachmentEntity(
                id = attachment.id,
                noteId = attachment.noteId,
                path = file.absolutePath,
                type = runCatching { AttachmentType.valueOf(attachment.type) }.getOrDefault(AttachmentType.IMAGE),
                durationMs = attachment.durationMs,
                createdAt = attachment.createdAt,
                pageIndex = attachment.pageIndex, pageX = attachment.pageX, pageY = attachment.pageY,
                pageWidth = attachment.pageWidth, pageHeight = attachment.pageHeight, syncExtension = attachment.syncExtension,
            )))
        }
        touched.forEach { notes.touch(it, now) }
        replacedPaths + staged.filterKeys { it !in usedNames }.values.map { it.path }
    }

    private suspend fun invalidateIdentity(kind: Kind, id: Long, oldCreatedAt: Long?, createdAt: Long, uid: String?) {
        val dao = db.syncDao()
        val old = dao.item(kind.key, id)
        val backupOwner = uid?.let { dao.itemByUid(kind.key, it) }
        // Older backups only carry the creation time. A missing or reused local id must never
        // overwrite the old uid's remote content, even when both rows share the same edit time.
        if (old != null && oldCreatedAt == createdAt &&
            (uid == null || uid == old.uid)
        ) {
            dao.put(old.copy(syncedStamp = null))
            return
        }
        if (old != null) dao.forget(kind.key, id)
        // Preserve a known backup uid if no other row (including a tombstone) owns it.
        if (uid != null && backupOwner == null) dao.put(SyncItemEntity(kind.key, id, uid))
    }

    private fun NoteEntity.toDto(syncUid: String?) = NoteDto(
        id, title, body, type.name, checklistJson, drawingJson, folderId, colorArgb,
        paperStyle.name, pinned, archived, locked, deletedAt, reminderAt, createdAt, updatedAt,
        lineColorArgb, lineSpacingDp, pageFormat, pageCount, pagesExplicitlyCreated, position,
        appearance.name, syncUid, documentJson,
    )

    private fun NoteDto.toEntity() = NoteEntity(
        id = id,
        title = title,
        body = body,
        type = runCatching { NoteType.valueOf(type) }.getOrDefault(NoteType.TEXT),
        checklistJson = checklistJson,
        drawingJson = drawingJson,
        folderId = folderId,
        colorArgb = colorArgb,
        paperStyle = runCatching { PaperStyle.valueOf(paperStyle) }.getOrDefault(PaperStyle.PLAIN),
        pinned = false,
        archived = archived,
        locked = locked,
        deletedAt = deletedAt,
        reminderAt = null,
        createdAt = createdAt,
        updatedAt = updatedAt,
        lineColorArgb = lineColorArgb,
        lineSpacingDp = lineSpacingDp,
        pageFormat = pageFormat,
        pageCount = pageCount.coerceIn(1, com.example.fucknotes.data.model.MAX_NOTEBOOK_PAGES),
        pagesExplicitlyCreated = pagesExplicitlyCreated,
        position = if (position == 0L) createdAt else position,
        appearance = com.example.fucknotes.data.model.PageAppearance.fromStored(appearance),
        documentJson = documentJson,
    )

    companion object {
        /** 2 added documents. A backup without one still says 1, so older builds can read it. */
        const val FORMAT_VERSION = 2
        private const val ENTRY_DATA = "data.json"
        private const val DIR_MEDIA = "media/"
        const val MIME = "application/zip"

        fun suggestedFileName(): String {
            val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US)
                .format(java.util.Date())
            return "fucknotes-backup-$stamp.zip"
        }
    }
}
