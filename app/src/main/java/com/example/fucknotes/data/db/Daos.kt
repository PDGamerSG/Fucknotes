package com.example.fucknotes.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import com.example.fucknotes.data.model.NoteType
import com.example.fucknotes.data.model.PageAppearance
import com.example.fucknotes.data.model.PaperStyle
import kotlinx.coroutines.flow.Flow

// Lists never draw vector ink or lay out documents, and show only the first lines of a text. Keep
// the large columns out of SQLite's sort buffers and out of the Compose state retained by the shelf.
private const val LIST_COLUMNS = """id, title, substr(body, 1, 400) AS body, type, checklistJson, folderId,
    colorArgb, paperStyle, lineColorArgb, lineSpacingDp, pageFormat, pageCount, pagesExplicitlyCreated,
    pinned, archived, locked, deletedAt, reminderAt, createdAt, updatedAt, position, appearance"""

@Dao
interface NoteDao {

    /**
     * Live notes, newest activity first, pinned notes always on top.
     *
     * The `:folderId` filter is skipped when [filterFolder] is false so that a single query can
     * back both the "all notes" screen and a notebook screen.
     */
    @Query(
        """
        SELECT $LIST_COLUMNS
        FROM notes
        WHERE deletedAt IS NULL
          AND archived = :archived
          AND (:filterFolder = 0 OR folderId IS :folderId)
        ORDER BY pinned DESC,
          CASE WHEN :sort = 'MANUAL'       THEN position END ASC,
          CASE WHEN :sort = 'UPDATED_DESC' THEN updatedAt END DESC,
          CASE WHEN :sort = 'UPDATED_ASC'  THEN updatedAt END ASC,
          CASE WHEN :sort = 'CREATED_DESC' THEN createdAt END DESC,
          CASE WHEN :sort = 'CREATED_ASC'  THEN createdAt END ASC,
          CASE WHEN :sort = 'TITLE_ASC'    THEN title END ASC,
          CASE WHEN :sort = 'TITLE_DESC'   THEN title END DESC,
          updatedAt DESC
        """
    )
    fun observeNotes(
        archived: Boolean,
        filterFolder: Boolean,
        folderId: Long?,
        sort: String,
    ): Flow<List<ListedNote>>

    @Query("SELECT EXISTS(SELECT 1 FROM notes WHERE id = :id AND locked = 1)")
    fun observeLocked(id: Long): Flow<Boolean>

    @Query("SELECT EXISTS(SELECT 1 FROM notes WHERE id = :id AND locked = 1)")
    suspend fun isLocked(id: Long): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM notes WHERE locked = 1)")
    suspend fun hasLockedNotes(): Boolean

    /** A picture or label changed: the note itself did not, but Drive has to see an edit. */
    @Query("UPDATE notes SET updatedAt = MAX(updatedAt + 1, :now) WHERE id = :id")
    suspend fun touch(id: Long, now: Long)

    @Query("UPDATE notes SET title = :title, updatedAt = MAX(updatedAt + 1, :now) WHERE id = :id")
    suspend fun rename(id: Long, title: String, now: Long)

    /** The document editor writes only what it edits, so nothing else on the row is ever stale. */
    @Query(
        "UPDATE notes SET title = :title, body = :body, documentJson = :documentJson, appearance = :appearance, " +
            "updatedAt = MAX(updatedAt + 1, :now) WHERE id = :id"
    )
    suspend fun saveDocument(id: Long, title: String, body: String, documentJson: String, appearance: PageAppearance, now: Long)

    /** The same for a document this build cannot read: its content stays exactly as it is. */
    @Query("UPDATE notes SET title = :title, appearance = :appearance, updatedAt = MAX(updatedAt + 1, :now) WHERE id = :id")
    suspend fun saveHeading(id: Long, title: String, appearance: PageAppearance, now: Long)

    @Query("SELECT title FROM notes WHERE id = :id AND deletedAt IS NULL")
    suspend fun tabTitle(id: Long): String?

    /** What kind of editor a note needs, before any of its content is read. */
    @Query("SELECT type FROM notes WHERE id = :id")
    suspend fun typeOf(id: Long): NoteType?

    @Query("SELECT * FROM notes WHERE id = :id")
    fun observeNote(id: Long): Flow<NoteEntity?>

    @Query("SELECT * FROM notes WHERE id = :id")
    suspend fun getNote(id: Long): NoteEntity?

    @Query(
        """
        SELECT title, body, type, checklistJson, paperStyle, colorArgb, lineColorArgb, lineSpacingDp, pageFormat,
          pageCount, pagesExplicitlyCreated, appearance
        FROM notes WHERE id = :id
        """
    )
    suspend fun contentOf(id: Long): NoteContent?

    /** Stores a [NoteContent]. SQLite leaves the pages of the stored ink alone, however many there are. */
    @Query(
        """
        UPDATE notes SET title = :title, body = :body, type = :type, checklistJson = :checklistJson,
          paperStyle = :paperStyle, colorArgb = :colorArgb,
          lineColorArgb = :lineColorArgb, lineSpacingDp = :lineSpacingDp, pageFormat = :pageFormat,
          pageCount = :pageCount, pagesExplicitlyCreated = :pagesExplicitlyCreated,
          appearance = :appearance, updatedAt = MAX(updatedAt + 1, :now)
        WHERE id = :id
        """
    )
    suspend fun updateContent(
        id: Long, title: String, body: String, type: NoteType, checklistJson: String,
        paperStyle: PaperStyle, colorArgb: Int, lineColorArgb: Int, lineSpacingDp: Int, pageFormat: String,
        pageCount: Int, pagesExplicitlyCreated: Boolean, appearance: PageAppearance, now: Long,
    )

    /**
     * Setting the id to what it is makes SQLite let go of the old drawing before it stores the new
     * one, which then takes the same pages. Without it a save writes the drawing four times, not three.
     */
    @Query("UPDATE notes SET id = :id, drawingJson = :ink WHERE id = :id")
    suspend fun updateInk(id: Long, ink: String)

    @Query(
        """
        SELECT $LIST_COLUMNS FROM notes
        WHERE deletedAt IS NULL
          AND (title LIKE '%' || :query || '%' OR (locked = 0 AND body LIKE '%' || :query || '%'))
        ORDER BY pinned DESC, updatedAt DESC
        """
    )
    fun search(query: String): Flow<List<ListedNote>>

    @Query("SELECT $LIST_COLUMNS FROM notes WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC")
    fun observeTrash(): Flow<List<ListedNote>>

    @Query("SELECT $LIST_COLUMNS FROM notes WHERE deletedAt IS NULL AND reminderAt IS NOT NULL")
    suspend fun notesWithReminders(): List<ListedNote>

    @Query("SELECT * FROM notes")
    suspend fun allNotes(): List<NoteEntity>

    @Query("SELECT COUNT(*) FROM notes WHERE deletedAt IS NULL AND archived = 0 AND folderId IS :folderId")
    fun countInFolder(folderId: Long?): Flow<Int>

    /**
     * Every folder's tally in one query.
     *
     * The rail shows a count on each row, and asking per row would open one query per folder on a
     * screen that already has a live note list running.
     */
    @Query(
        """
        SELECT folderId AS folderId, COUNT(*) AS count FROM notes
        WHERE deletedAt IS NULL AND archived = 0
        GROUP BY folderId
        """
    )
    fun observeFolderCounts(): Flow<List<FolderCount>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(note: NoteEntity): Long

    @Update
    suspend fun update(note: NoteEntity)

    @Upsert
    suspend fun upsertAll(notes: List<NoteEntity>)

    @Delete
    suspend fun delete(note: NoteEntity)

    @Query("UPDATE notes SET deletedAt = :now WHERE id IN (:ids)")
    suspend fun moveToTrash(ids: List<Long>, now: Long)

    @Query("UPDATE notes SET deletedAt = NULL, updatedAt = MAX(updatedAt + 1, :now) WHERE id IN (:ids)")
    suspend fun restore(ids: List<Long>, now: Long)

    @Query("DELETE FROM notes WHERE id IN (:ids)")
    suspend fun deleteForever(ids: List<Long>)

    @Query("SELECT id FROM notes WHERE deletedAt IS NOT NULL AND (:cutoff IS NULL OR deletedAt < :cutoff)")
    suspend fun trashedIds(cutoff: Long?): List<Long>

    @Query("UPDATE notes SET pinned = :pinned, updatedAt = MAX(updatedAt + 1, :now) WHERE id IN (:ids)")
    suspend fun setPinned(ids: List<Long>, pinned: Boolean, now: Long)

    @Query("UPDATE notes SET archived = :archived, updatedAt = MAX(updatedAt + 1, :now) WHERE id IN (:ids)")
    suspend fun setArchived(ids: List<Long>, archived: Boolean, now: Long)

    @Query("UPDATE notes SET locked = :locked, updatedAt = MAX(updatedAt + 1, :now) WHERE id IN (:ids)")
    suspend fun setLocked(ids: List<Long>, locked: Boolean, now: Long)

    /** Persists notebook sheet creation without waiting for the editor's debounced full save. */
    @Query(
        "UPDATE notes SET pageCount = :pageCount, pagesExplicitlyCreated = :explicit, " +
            "updatedAt = MAX(updatedAt + 1, :now) WHERE id = :id"
    )
    suspend fun setPageState(id: Long, pageCount: Int, explicit: Boolean, now: Long)

    @Query("UPDATE notes SET locked = 0, updatedAt = MAX(updatedAt + 1, :now) WHERE locked = 1")
    suspend fun unlockAll(now: Long)

    @Query("UPDATE notes SET folderId = :folderId, updatedAt = MAX(updatedAt + 1, :now) WHERE id IN (:ids)")
    suspend fun moveToFolder(ids: List<Long>, folderId: Long?, now: Long)

    @Query("UPDATE notes SET colorArgb = :color, updatedAt = MAX(updatedAt + 1, :now) WHERE id IN (:ids)")
    suspend fun setColor(ids: List<Long>, color: Int, now: Long)

    @Query("UPDATE notes SET reminderAt = :at, updatedAt = MAX(updatedAt + 1, :now) WHERE id = :id")
    suspend fun setReminder(id: Long, at: Long?, now: Long)

    @Query("UPDATE notes SET folderId = NULL WHERE folderId IN (:folderIds)")
    suspend fun detachFromFolders(folderIds: List<Long>)

    /** A move on the shelf is not an edit: the position changes and `updatedAt` does not. */
    @Query("UPDATE notes SET position = :position WHERE id = :id")
    suspend fun setPosition(id: Long, position: Long)

    @Query("SELECT id FROM notes ORDER BY position ASC, createdAt ASC, id ASC")
    suspend fun idsByPosition(): List<Long>
}

@Dao
interface FolderDao {

    @Query("SELECT * FROM folders ORDER BY name COLLATE NOCASE ASC")
    fun observeAll(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders")
    suspend fun allFolders(): List<FolderEntity>

    @Query("SELECT * FROM folders WHERE id = :id")
    suspend fun getFolder(id: Long): FolderEntity?

    @Query("SELECT * FROM folders WHERE parentId IS :parentId ORDER BY name COLLATE NOCASE ASC")
    suspend fun children(parentId: Long?): List<FolderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(folder: FolderEntity): Long

    @Update
    suspend fun update(folder: FolderEntity)

    @Upsert
    suspend fun upsertAll(folders: List<FolderEntity>)

    @Query("UPDATE folders SET name = :name, updatedAt = MAX(updatedAt + 1, :now) WHERE id = :id")
    suspend fun rename(id: Long, name: String, now: Long)

    @Query("UPDATE folders SET parentId = NULL, updatedAt = MAX(updatedAt + 1, :now) WHERE parentId = :id")
    suspend fun detachChildren(id: Long, now: Long)

    @Query("DELETE FROM folders WHERE id IN (:ids)")
    suspend fun deleteAll(ids: List<Long>)
}

@Dao
interface TagDao {

    @Query("SELECT * FROM tags ORDER BY name COLLATE NOCASE ASC")
    fun observeAll(): Flow<List<TagEntity>>

    @Query("SELECT * FROM tags")
    suspend fun allTags(): List<TagEntity>

    @Query("SELECT * FROM tags WHERE name = :name LIMIT 1")
    suspend fun findByName(name: String): TagEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(tag: TagEntity): Long

    @Upsert
    suspend fun upsertAll(tags: List<TagEntity>)

    @Query("SELECT noteId FROM note_tags WHERE tagId = :id")
    suspend fun notesWithTag(id: Long): List<Long>

    @Query("SELECT t.name FROM tags t INNER JOIN note_tags nt ON nt.tagId = t.id WHERE nt.noteId = :id ORDER BY t.name COLLATE NOCASE, t.name")
    suspend fun namesForNote(id: Long): List<String>

    @Query("DELETE FROM note_tags WHERE noteId = :id")
    suspend fun unlinkAll(id: Long)

    @Query("DELETE FROM tags WHERE id = :id")
    suspend fun delete(id: Long)

    @Query(
        """
        SELECT t.* FROM tags t
        INNER JOIN note_tags nt ON nt.tagId = t.id
        WHERE nt.noteId = :noteId
        ORDER BY t.name COLLATE NOCASE ASC
        """
    )
    fun observeTagsForNote(noteId: Long): Flow<List<TagEntity>>

    @Query(
        """
        SELECT $LIST_COLUMNS FROM notes
        WHERE deletedAt IS NULL AND id IN (SELECT noteId FROM note_tags WHERE tagId = :tagId)
        ORDER BY pinned DESC, updatedAt DESC
        """
    )
    fun observeNotesForTag(tagId: Long): Flow<List<ListedNote>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun link(ref: NoteTagCrossRef)

    @Query("DELETE FROM note_tags WHERE noteId = :noteId AND tagId = :tagId")
    suspend fun unlink(noteId: Long, tagId: Long)

    @Query("SELECT * FROM note_tags")
    suspend fun allCrossRefs(): List<NoteTagCrossRef>

    @Upsert
    suspend fun upsertCrossRefs(refs: List<NoteTagCrossRef>)

    @Query(
        """
        SELECT nt.noteId AS noteId, t.name AS name
        FROM note_tags nt
        INNER JOIN tags t ON t.id = nt.tagId
        ORDER BY t.name COLLATE NOCASE ASC
        """
    )
    fun observeAllLabels(): Flow<List<NoteTagLabel>>
}

/** Flat tag label attached to a note id, used to decorate list cards without an N+1 query. */
data class NoteTagLabel(val noteId: Long, val name: String)

/** Per-note attachment tally so a card can show camera / mic badges. */
data class NoteMediaFlags(val noteId: Long, val images: Int, val audio: Int)

/** How many live notes sit in one folder. A null id is the unfiled bucket. */
data class FolderCount(val folderId: Long?, val count: Int)

@Dao
interface AttachmentDao {

    @Query("SELECT * FROM attachments WHERE noteId = :noteId ORDER BY createdAt ASC, id ASC")
    fun observeForNote(noteId: Long): Flow<List<AttachmentEntity>>

    @Query("SELECT * FROM attachments WHERE noteId = :noteId ORDER BY createdAt ASC, id ASC")
    suspend fun forNote(noteId: Long): List<AttachmentEntity>

    /** First-page images are used as the shelf preview for imported PDFs and placed page images. */
    @Query("SELECT * FROM attachments WHERE type = 'IMAGE' AND pageIndex = 0 ORDER BY createdAt ASC")
    fun observeFirstPageImages(): Flow<List<AttachmentEntity>>

    @Query("SELECT * FROM attachments")
    suspend fun allAttachments(): List<AttachmentEntity>

    @Query(
        """
        SELECT noteId AS noteId,
               SUM(CASE WHEN type = 'IMAGE' THEN 1 ELSE 0 END) AS images,
               SUM(CASE WHEN type = 'AUDIO' THEN 1 ELSE 0 END) AS audio
        FROM attachments
        GROUP BY noteId
        """
    )
    fun observeMediaFlags(): Flow<List<NoteMediaFlags>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(attachment: AttachmentEntity): Long

    @Update
    suspend fun update(attachment: AttachmentEntity): Int

    @Upsert
    suspend fun upsertAll(attachments: List<AttachmentEntity>)

    @Query("SELECT DISTINCT path FROM attachments WHERE path NOT IN (SELECT path FROM sync_blobs)")
    suspend fun unhashedPaths(): List<String>

    /** The notes this shows on the first page of, whose cover it is part of. */
    @Query("SELECT DISTINCT noteId FROM attachments WHERE path = :path AND (pageIndex = 0 OR pageIndex IS NULL)")
    suspend fun coversWith(path: String): List<Long>

    @Query("UPDATE attachments SET path = :to WHERE path = :from")
    suspend fun movePath(from: String, to: String)

    @Query("SELECT EXISTS(SELECT 1 FROM attachments WHERE path = :path)")
    suspend fun referencesPath(path: String): Boolean

    @Query("DELETE FROM attachments WHERE id = :id")
    suspend fun delete(id: Long)

    @Transaction
    @Query("DELETE FROM attachments WHERE noteId = :noteId")
    suspend fun deleteForNote(noteId: Long)
}


/** Avoid loading all of the shelf's ink on every background sync. */
data class DriveNoteSummary(
    val id: Long, val title: String, val updatedAt: Long, val folderId: Long?,
    val archived: Boolean, val deletedAt: Long?, val locked: Boolean,
)

/** Drive sync bookkeeping. Rows exist only while an account is connected. */
@Dao
interface DriveDao {
    @Query("SELECT id, title, updatedAt, folderId, archived, deletedAt, locked FROM notes")
    suspend fun summaries(): List<DriveNoteSummary>

    @Query("SELECT * FROM drive_files")
    suspend fun allFiles(): List<DriveFileEntity>

    @Query("SELECT * FROM drive_files WHERE noteId = :noteId")
    suspend fun file(noteId: Long): DriveFileEntity?

    @Query("SELECT * FROM drive_files WHERE fileId = :fileId")
    suspend fun fileByDriveId(fileId: String): DriveFileEntity?

    @Upsert
    suspend fun upsertFile(file: DriveFileEntity)

    @Query("DELETE FROM drive_files WHERE noteId = :noteId")
    suspend fun deleteFile(noteId: Long)

    @Query("SELECT * FROM drive_folders")
    suspend fun allFolders(): List<DriveFolderEntity>

    @Upsert
    suspend fun upsertFolder(folder: DriveFolderEntity)

    @Query("DELETE FROM drive_folders WHERE folderKey = :folderKey")
    suspend fun deleteFolder(folderKey: String)

    @Query("DELETE FROM drive_files")
    suspend fun clearFiles()

    @Query("DELETE FROM drive_folders")
    suspend fun clearFolders()

    /** Changes on every note write, trash or delete; the sync engine debounces on it. */
    @Query("SELECT COUNT(*) || ':' || COALESCE(MAX(updatedAt), 0) || ':' || COALESCE(SUM(CASE WHEN deletedAt IS NULL THEN 0 ELSE 1 END), 0) FROM notes")
    fun observeNoteStamp(): Flow<String>
}
