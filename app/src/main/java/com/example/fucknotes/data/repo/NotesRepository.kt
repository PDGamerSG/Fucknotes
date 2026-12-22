package com.example.fucknotes.data.repo

import com.example.fucknotes.data.db.AppDatabase
import com.example.fucknotes.data.db.AttachmentEntity
import com.example.fucknotes.data.db.FolderEntity
import com.example.fucknotes.data.db.ListedNote
import com.example.fucknotes.data.db.NoteContent
import com.example.fucknotes.data.db.NoteEntity
import com.example.fucknotes.data.db.NoteTagCrossRef
import com.example.fucknotes.data.db.TagEntity
import com.example.fucknotes.data.db.writeTransaction
import com.example.fucknotes.sync.Arrival
import com.example.fucknotes.sync.Kind
import com.example.fucknotes.sync.observeWaiting
import com.example.fucknotes.sync.pruneMedia
import com.example.fucknotes.sync.recordUserRemoval
import com.example.fucknotes.data.document.DocumentRepository
import com.example.fucknotes.data.document.MergePart
import com.example.fucknotes.data.document.documentOfChecklist
import com.example.fucknotes.data.document.documentOfWords
import com.example.fucknotes.data.document.mergeDocuments
import com.example.fucknotes.document.NewerDocument
import com.example.fucknotes.data.ink.InkCodec
import com.example.fucknotes.data.ink.InkStroke
import com.example.fucknotes.data.ink.NotebookPageEdit
import com.example.fucknotes.data.ink.PageSpec
import com.example.fucknotes.data.model.ChecklistItem
import com.example.fucknotes.data.model.NoteType
import com.example.fucknotes.data.model.AttachmentType
import com.example.fucknotes.data.model.PageAppearance
import com.example.fucknotes.data.model.MAX_NOTEBOOK_PAGES
import com.example.fucknotes.data.model.PaperStyle
import com.example.fucknotes.data.model.SortOrder
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

/** Single funnel for every read and write the UI performs. */
class NotesRepository(
    private val db: AppDatabase,
    /** Told when notes are gone for good, so what was derived from them can go too. */
    private val onDeleted: (List<Long>) -> Unit = {},
) {

    private val notes = db.noteDao()
    private val folders = db.folderDao()
    private val tags = db.tagDao()
    private val attachments = db.attachmentDao()

    private val documents = DocumentRepository(db)

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    // ---- notes -------------------------------------------------------------

    fun observeShelf(folderId: Long?, inFolderView: Boolean, archived: Boolean, sort: SortOrder) =
        notes.observeNotes(archived, inFolderView, folderId, sort.name)

    suspend fun tabTitle(id: Long) = notes.tabTitle(id)

    fun observeLocked(id: Long) = notes.observeLocked(id)

    suspend fun hasLockedNotes() = notes.hasLockedNotes()

    suspend fun rename(id: Long, title: String) = notes.rename(id, title, System.currentTimeMillis())

    fun observeNote(id: Long): Flow<NoteEntity?> = notes.observeNote(id)

    suspend fun getNote(id: Long): NoteEntity? = notes.getNote(id)

    suspend fun typeOf(id: Long): NoteType? = notes.typeOf(id)

    suspend fun createImportedNotebook(
        title: String, folderId: Long?, page: PageSpec, backgrounds: List<AttachmentEntity>,
    ): Long = db.writeTransaction {
        val id = createNote(NoteType.NOTEBOOK, folderId, title, paperStyle = PaperStyle.PLAIN,
            pageSpec = page, pageCount = backgrounds.size, pagesExplicitlyCreated = true)
        backgrounds.forEach { attachments.insert(it.copy(noteId = id)) }
        id
    }

    /** Folder names from the top down to [folderId]; empty for an unfiled note. */
    suspend fun folderPath(folderId: Long?): List<String> {
        if (folderId == null) return emptyList()
        val all = folders.allFolders().associateBy { it.id }
        val path = ArrayDeque<String>()
        var id: Long? = folderId
        var guard = 0
        while (id != null && guard++ < 64) {
            val folder = all[id] ?: break
            path.addFirst(folder.name)
            id = folder.parentId
        }
        return path.toList()
    }

    /** Finds or makes the folder at [path], one level at a time; null for an empty path. */
    suspend fun folderForPath(path: List<String>): Long? {
        var parent: Long? = null
        for (name in path) {
            val existing = folders.children(parent).firstOrNull { it.name.equals(name, ignoreCase = true) }
            parent = existing?.id ?: createFolder(name, parent)
        }
        return parent
    }

    /** Inserts a note that came back from an editable PDF, with its images and tags. */
    suspend fun restoreNote(note: NoteEntity, images: List<AttachmentEntity>, tagNames: List<String>): Long =
        db.writeTransaction {
            val id = notes.insert(note.copy(id = 0))
            images.forEach { attachments.insert(it.copy(id = 0, noteId = id)) }
            tagNames.forEach { linkTag(id, it) }
            id
        }

    /**
     * Overwrites a note's content from an editable PDF that is newer than it: the row, the page
     * images (old ones go, since the file carries the full set) and the tags.
     */
    suspend fun replaceNoteContent(note: NoteEntity, images: List<AttachmentEntity>, tagNames: List<String>) {
        val paths = db.writeTransaction {
            val old = notes.getNote(note.id) ?: return@writeTransaction emptyList()
            notes.update(note.copy(updatedAt = maxOf(note.updatedAt, old.updatedAt + 1)))
            val replaced = attachments.forNote(note.id).filter { it.type == AttachmentType.IMAGE }
            replaced.forEach { attachments.delete(it.id) }
            images.forEach { attachments.insert(it.copy(id = 0, noteId = note.id)) }
            val current = tags.namesForNote(note.id)
            tagNames.filter { name -> current.none { it.equals(name, ignoreCase = true) } }
                .forEach { linkTag(note.id, it) }
            replaced.map { it.path }
        }
        db.pruneMedia(paths)
    }

    /** Includes descendants so exporting a collection never silently omits its folders. */
    suspend fun notesInFolderTree(folderId: Long): List<NoteEntity> {
        val all = folders.allFolders()
        val ids = mutableSetOf(folderId)
        var changed: Boolean
        do {
            changed = false
            all.filter { it.parentId in ids }.forEach { if (ids.add(it.id)) changed = true }
        } while (changed)
        return notes.allNotes().filter { it.folderId in ids && it.deletedAt == null }
            .sortedWith(compareBy({ it.folderId }, { it.title.lowercase() }, { it.id }))
    }

    fun search(query: String): Flow<List<ListedNote>> = notes.search(query.trim())

    fun observeTrash(): Flow<List<ListedNote>> = notes.observeTrash()

    fun countInFolder(folderId: Long?): Flow<Int> = notes.countInFolder(folderId)

    /** Live note tally per folder, keyed by folder id; a null key is the unfiled bucket. */
    fun observeFolderCounts(): Flow<Map<Long?, Int>> =
        notes.observeFolderCounts().map { rows -> rows.associate { it.folderId to it.count } }

    /**
     * Starts a note.
     *
     * Everything past [folderId] is what the New Notebook sheet collects; left out, a note gets the
     * paper its type implies. A blank writing page needs something to write against, the way real
     * paper does — plain white gives no sense of scale or alignment — so a notebook is ruled like a
     * bought one, and the endless canvas is dotted, where nothing dictates a baseline.
     */
    suspend fun createNote(
        type: NoteType,
        folderId: Long?,
        title: String = "",
        paperStyle: PaperStyle? = null,
        paperColorArgb: Int = 0,
        lineColorArgb: Int = 0,
        lineSpacingDp: Int = 0,
        pageSpec: PageSpec = PageSpec.Default,
        pageCount: Int = 1,
        pagesExplicitlyCreated: Boolean = false,
        appearance: PageAppearance = PageAppearance.FOLLOW,
    ): Long {
        val now = System.currentTimeMillis()
        val storedPageCount = if (type == NoteType.NOTEBOOK) pageCount.coerceIn(1, MAX_NOTEBOOK_PAGES) else 1
        return notes.insert(
            NoteEntity(
                title = title.trim(),
                type = type,
                folderId = folderId,
                createdAt = now,
                updatedAt = now,
                position = now,
                checklistJson = if (type == NoteType.CHECKLIST) json.encodeToString(emptyList<ChecklistItem>()) else "",
                paperStyle = paperStyle ?: when (type) {
                    // The same paper the New notebook sheet starts from.
                    NoteType.DRAWING, NoteType.NOTEBOOK -> PaperStyle.DOTTED
                    else -> PaperStyle.PLAIN
                },
                colorArgb = paperColorArgb,
                lineColorArgb = lineColorArgb,
                lineSpacingDp = lineSpacingDp,
                pageFormat = pageSpec.encode(),
                pageCount = storedPageCount,
                pagesExplicitlyCreated = type == NoteType.NOTEBOOK && pagesExplicitlyCreated,
                appearance = appearance,
            )
        )
    }

    // Shelf actions can finish while a departing editor is encoding its last strokes.
    // A content save must never override the separately authenticated lock setting.
    suspend fun save(note: NoteEntity) = db.writeTransaction {
        val current = db.syncDao().note(note.id) ?: return@writeTransaction
        notes.update(note.copy(
            folderId = current.folderId, position = current.position, pinned = current.pinned,
            archived = current.archived, locked = current.locked, deletedAt = current.deletedAt,
            reminderAt = current.reminderAt, updatedAt = maxOf(System.currentTimeMillis(), current.updatedAt + 1),
        ))
    }

    /**
     * What the editor's autosave writes. The stored ink is neither read nor rewritten unless [ink]
     * carries a new page, and nothing is written when nothing differs, so reading a note never
     * moves it on the shelf. False when the note is gone.
     */
    suspend fun saveContent(id: Long, ink: String?, edit: (NoteContent) -> NoteContent): Boolean = db.writeTransaction {
        val current = notes.contentOf(id) ?: return@writeTransaction false
        val next = edit(current)
        if (ink != null || next != current) notes.updateContent(
            id, next.title, next.body, next.type, next.checklistJson, next.paperStyle, next.colorArgb,
            next.lineColorArgb, next.lineSpacingDp, next.pageFormat, next.pageCount,
            next.pagesExplicitlyCreated, next.appearance, System.currentTimeMillis(),
        )
        if (ink != null) notes.updateInk(id, ink)
        true
    }

    suspend fun trash(ids: List<Long>) = notes.moveToTrash(ids, System.currentTimeMillis())

    suspend fun restore(ids: List<Long>) = notes.restore(ids, System.currentTimeMillis())

    suspend fun deleteForever(ids: List<Long>) = deleteNotes { ids }

    suspend fun emptyTrash() = deleteNotes { notes.trashedIds(cutoff = null) }

    suspend fun purgeOldTrash(retentionDays: Int = 30) =
        deleteNotes { notes.trashedIds(System.currentTimeMillis() - retentionDays * 24L * 60 * 60 * 1000) }

    private suspend fun deleteNotes(select: suspend () -> List<Long>) {
        val (ids, paths) = db.writeTransaction {
            val ids = select().distinct().filter { db.syncDao().note(it) != null }
            val paths = ids.flatMap { id -> attachments.forNote(id).map { it.path } }
            db.recordUserRemoval(Kind.NOTE, ids)
            ids.chunked(900).forEach { notes.deleteForever(it) }
            ids to paths
        }
        db.pruneMedia(paths)
        if (ids.isNotEmpty()) onDeleted(ids)
    }

    suspend fun setPinned(ids: List<Long>, pinned: Boolean) =
        notes.setPinned(ids, pinned, System.currentTimeMillis())

    suspend fun setArchived(ids: List<Long>, archived: Boolean) =
        notes.setArchived(ids, archived, System.currentTimeMillis())

    suspend fun setLocked(ids: List<Long>, locked: Boolean) =
        notes.setLocked(ids, locked, System.currentTimeMillis())

    suspend fun setPageState(id: Long, pageCount: Int, explicit: Boolean = true) =
        notes.setPageState(id, pageCount.coerceIn(1, MAX_NOTEBOOK_PAGES), explicit, System.currentTimeMillis())

    suspend fun unlockAll() = notes.unlockAll(System.currentTimeMillis())

    suspend fun moveToFolder(ids: List<Long>, folderId: Long?) =
        notes.moveToFolder(ids, folderId, System.currentTimeMillis())

    suspend fun setColor(ids: List<Long>, color: Int) {
        notes.setColor(ids, color, System.currentTimeMillis())
        // A document keeps its page colour with the rest of its page setup.
        ids.filter { notes.typeOf(it) == NoteType.DOCUMENT }.forEach { id ->
            notes.getNote(id)?.let { documents.setPageColor(it, color) }
        }
    }

    suspend fun setReminder(id: Long, at: Long?) =
        notes.setReminder(id, at, System.currentTimeMillis())

    suspend fun notesWithReminders() = notes.notesWithReminders()

    /** Duplicates a note, its tag links and its attachment rows. */
    suspend fun duplicate(id: Long): Long? = db.writeTransaction {
        val src = notes.getNote(id) ?: return@writeTransaction null
        val now = System.currentTimeMillis()
        val newId = notes.insert(src.copy(id = 0, title = src.title + " (copy)", createdAt = now, updatedAt = now, position = now))
        tags.allCrossRefs().filter { it.noteId == id }.forEach { tags.link(NoteTagCrossRef(newId, it.tagId)) }
        attachments.forNote(id).forEach { attachments.insert(it.copy(id = 0, noteId = newId)) }
        newId
    }

    /**
     * Concatenates several notes into one, in the order given. With a document among them the result
     * is a document, so formatting and pictures are kept; otherwise it is a typed note.
     */
    suspend fun merge(ids: List<Long>): Long? {
        if (ids.size < 2) return null
        val source = ids.mapNotNull { notes.getNote(it) }
        if (source.isEmpty()) return null
        if (source.any { it.type == NoteType.DOCUMENT }) return mergeIntoDocument(source).also { trash(ids) }
        val now = System.currentTimeMillis()
        val body = source.joinToString("\n\n") { n ->
            buildString {
                if (n.title.isNotBlank()) appendLine(n.title)
                append(plainTextOf(n))
            }.trim()
        }
        val mergedId = notes.insert(
            NoteEntity(
                locked = source.any { it.locked },
                title = source.first().title.ifBlank { "Merged note" },
                body = body,
                folderId = source.first().folderId,
                createdAt = now,
                updatedAt = now,
                position = now,
            )
        )
        trash(ids)
        return mergedId
    }

    private suspend fun mergeIntoDocument(source: List<NoteEntity>): Long {
        val parts = source.map { note ->
            MergePart(note.title, when (note.type) {
                NoteType.DOCUMENT -> documents.read(note).also { if (it.problem != null) throw NewerDocument() }.document
                NoteType.CHECKLIST -> documentOfChecklist(checklistOf(note))
                NoteType.TEXT, NoteType.DRAWING, NoteType.NOTEBOOK -> documentOfWords(plainTextOf(note))
            })
        }
        val id = documents.create(source.first().folderId, source.first().title.ifBlank { "Merged document" }, mergeDocuments(parts))
        if (source.any { it.locked }) setLocked(listOf(id), true)
        return id
    }

    // ---- shelf order -------------------------------------------------------

    /**
     * Drops a note between two neighbours on the shelf.
     *
     * Positions are sparse, so the note usually takes the midpoint. When two neighbours have
     * been squeezed together by earlier moves, every note is renumbered with a wide step first.
     * Only `position` changes: moving a note is not editing it.
     */
    suspend fun moveNote(id: Long, beforeId: Long?, afterId: Long?) = db.writeTransaction {
        var target = NotePositions.between(positionOf(beforeId), positionOf(afterId))
        if (target == null) {
            renumberAll()
            target = NotePositions.between(positionOf(beforeId), positionOf(afterId))
                ?: positionOf(beforeId)?.plus(1) ?: positionOf(afterId)?.minus(1) ?: 0L
        }
        notes.setPosition(id, target)
    }

    /**
     * Makes the order the user is looking at the manual order.
     *
     * Switching from a live sort to manual must not shuffle the shelf under the finger, so the
     * displayed sequence is written as positions first; a drag can then move within it.
     */
    suspend fun adoptOrder(ids: List<Long>) = db.writeTransaction {
        ids.forEachIndexed { index, id -> notes.setPosition(id, index.toLong() * NotePositions.STEP) }
    }

    private suspend fun positionOf(id: Long?): Long? = id?.let { db.syncDao().note(it) }?.position

    private suspend fun renumberAll() {
        notes.idsByPosition().forEachIndexed { index, id ->
            notes.setPosition(id, index.toLong() * NotePositions.STEP)
        }
    }

    // ---- folders -----------------------------------------------------------

    fun observeFolders(): Flow<List<FolderEntity>> = folders.observeAll()

    suspend fun createFolder(name: String, parentId: Long?, colorArgb: Int = 0): Long =
        folders.insert(FolderEntity(name = name, parentId = parentId, colorArgb = colorArgb))

    suspend fun renameFolder(folder: FolderEntity, name: String) =
        folders.rename(folder.id, name, System.currentTimeMillis())

    suspend fun updateFolder(folder: FolderEntity) = db.writeTransaction {
        val current = folders.getFolder(folder.id) ?: return@writeTransaction
        folders.update(folder.copy(updatedAt = maxOf(System.currentTimeMillis(), current.updatedAt + 1)))
    }

    /** Deletes a folder and every descendant, leaving their notes in "Uncategorised". */
    suspend fun deleteFolderTree(rootId: Long) = db.writeTransaction {
        val children = folders.allFolders().groupBy { it.parentId }
        val doomed = mutableSetOf<Long>()
        val frontier = ArrayDeque(listOf(rootId))
        while (frontier.isNotEmpty()) {
            val id = frontier.removeFirst()
            if (doomed.add(id)) children[id].orEmpty().forEach { frontier.add(it.id) }
        }
        db.recordUserRemoval(Kind.FOLDER, doomed.toList())
        doomed.toList().chunked(900).forEach { ids ->
            notes.detachFromFolders(ids)
            folders.deleteAll(ids)
        }
    }

    /** Depth of a folder in the tree, used to enforce the nesting limit. */
    suspend fun folderDepth(parentId: Long?): Int {
        if (parentId == null) return 0
        val all = folders.allFolders().associateBy { it.id }
        var depth = 0
        var cursor = all[parentId]
        while (cursor != null) {
            depth++
            cursor = cursor.parentId?.let { all[it] }
        }
        return depth
    }

    // ---- tags --------------------------------------------------------------

    fun observeTags(): Flow<List<TagEntity>> = tags.observeAll()

    /** Every note-to-tag label in one shot, so list cards do not each open their own query. */
    fun observeTagLabels() = tags.observeAllLabels()

    fun observeMediaFlags() = attachments.observeMediaFlags()

    fun observeTagsForNote(noteId: Long): Flow<List<TagEntity>> = tags.observeTagsForNote(noteId)

    fun observeNotesForTag(tagId: Long): Flow<List<ListedNote>> = tags.observeNotesForTag(tagId)

    private suspend fun touch(noteId: Long) = notes.touch(noteId, System.currentTimeMillis())

    suspend fun addTagToNote(noteId: Long, name: String) = db.writeTransaction {
        linkTag(noteId, name)
        touch(noteId)
    }

    /** Without marking the note edited, so a restored note keeps its own date. */
    private suspend fun linkTag(noteId: Long, name: String) {
        val clean = name.trim().removePrefix("#")
        if (clean.isEmpty()) return
        val existing = tags.findByName(clean)
        val tagId = existing?.id ?: tags.insert(TagEntity(name = clean)).takeIf { it > 0 }
            ?: tags.findByName(clean)?.id ?: return
        tags.link(NoteTagCrossRef(noteId, tagId))
    }

    suspend fun removeTagFromNote(noteId: Long, tagId: Long) = db.writeTransaction {
        tags.unlink(noteId, tagId)
        touch(noteId)
    }

    suspend fun deleteTag(tagId: Long) = db.writeTransaction {
        tags.notesWithTag(tagId).forEach { touch(it) }
        tags.delete(tagId)
    }

    // ---- attachments -------------------------------------------------------

    fun observeAttachments(noteId: Long): Flow<List<AttachmentEntity>> = attachments.observeForNote(noteId)

    fun observeFirstPageImages(): Flow<List<AttachmentEntity>> = attachments.observeFirstPageImages()

    suspend fun addAttachment(attachment: AttachmentEntity): Long = db.writeTransaction {
        attachments.insert(attachment).also { touch(attachment.noteId) }
    }

    /** How many pages and pictures of a note have yet to come from the account. */
    suspend fun awaitedPictures(noteId: Long): Int = db.syncDao().awaitedIn(noteId)

    /** The notes on the shelf that wait for some, with how far they are. */
    fun observeWaiting(): Flow<Map<Long, Arrival>> = db.observeWaiting()

    suspend fun attachmentsForNote(noteId: Long): List<AttachmentEntity> = attachments.forNote(noteId)

    /** Commit the ink, page count and all backgrounds together, including imported PDF pages. */
    suspend fun editNotebookPages(
        noteId: Long, pageCount: Int, page: PageSpec, edit: NotebookPageEdit,
        drawingJson: String, insertedImage: AttachmentEntity?,
    ) {
        val count = edit.newCount(pageCount)
        val unused = db.writeTransaction {
            check(saveContent(noteId, drawingJson) {
                it.copy(type = NoteType.NOTEBOOK, pageCount = count, pagesExplicitlyCreated = true, pageFormat = page.encode())
            })
            val removed = mutableSetOf<String>()
            val moved = attachments.forNote(noteId).mapNotNull { old ->
                val next = edit.remap(old)
                if (next == null) {
                    attachments.delete(old.id)
                    removed += old.path
                }
                next?.takeUnless { it === old }
            }
            if (moved.isNotEmpty()) attachments.upsertAll(moved)
            if (insertedImage != null) {
                require(edit is NotebookPageEdit.Insert && insertedImage.pageIndex == edit.index)
                attachments.insert(insertedImage.copy(id = 0, noteId = noteId))
            }
            removed
        }
        db.pruneMedia(unused)
    }

    /**
     * Changes a picture that is on its note. False when it is not there any more, as after a sync
     * replaced the note's pictures: writing it anyway would bring back a second copy.
     */
    suspend fun updateAttachment(attachment: AttachmentEntity): Boolean = db.writeTransaction {
        (attachments.update(attachment) > 0).also { if (it) touch(attachment.noteId) }
    }

    /** Brings back a picture that was taken off its note, under its own id. */
    suspend fun putAttachment(attachment: AttachmentEntity) = db.writeTransaction {
        attachments.upsertAll(listOf(attachment))
        touch(attachment.noteId)
    }

    /** Takes a picture off its note but keeps the file, which an undo may still ask for. */
    suspend fun detachAttachment(attachment: AttachmentEntity) = db.writeTransaction {
        attachments.delete(attachment.id)
        touch(attachment.noteId)
    }

    /** Deletes the files no note shows any more. */
    suspend fun deleteUnusedFiles(paths: Collection<String>) = db.pruneMedia(paths)

    suspend fun deleteAttachment(attachment: AttachmentEntity) {
        db.writeTransaction {
            attachments.delete(attachment.id)
            touch(attachment.noteId)
        }
        db.pruneMedia(listOf(attachment.path))
    }

    // ---- helpers -----------------------------------------------------------

    fun checklistOf(note: NoteEntity): List<ChecklistItem> = checklistOf(note.checklistJson)

    private fun checklistOf(stored: String): List<ChecklistItem> =
        if (stored.isBlank()) emptyList()
        else runCatching { json.decodeFromString<List<ChecklistItem>>(stored) }.getOrDefault(emptyList())

    fun encodeChecklist(items: List<ChecklistItem>): String = json.encodeToString(items)

    /** Ink lives in its own encoding; see [com.example.fucknotes.data.ink.InkCodec]. */
    fun inkOf(note: NoteEntity): List<InkStroke> = InkCodec.decode(note.drawingJson)

    /** Flattens any note type to searchable / exportable plain text. */
    fun plainTextOf(note: NoteEntity): String = plainText(note.type, note.body, note.checklistJson)

    /** The first lines of a note, for the list it stands in. */
    fun previewOf(note: ListedNote): String = plainText(note.type, note.body, note.checklistJson).take(240)

    private fun plainText(type: NoteType, body: String, checklist: String): String = when (type) {
        NoteType.CHECKLIST -> checklistOf(checklist).joinToString("\n") {
            (if (it.checked) "[x] " else "[ ] ") + it.text
        }
        NoteType.TEXT, NoteType.DOCUMENT, NoteType.DRAWING, NoteType.NOTEBOOK -> body
    }
}
