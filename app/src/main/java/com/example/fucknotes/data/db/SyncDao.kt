package com.example.fucknotes.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** The uid survives both a local row going missing and the account signing out. */
@Entity(tableName = "sync_items", primaryKeys = ["kind", "localId"], indices = [Index("uid", unique = true)])
data class SyncItemEntity(
    val kind: String,
    val localId: Long,
    val uid: String,
    val baseJson: String? = null,
    val syncedStamp: String? = null,
    val removedByUser: Boolean = false,
)

@Entity(tableName = "sync_blobs", indices = [Index("sha256")])
data class SyncBlobEntity(@PrimaryKey val path: String, val sha256: String, val size: Long)

/** Only small columns are read on each sync pass, even for notes with megabytes of ink. */
data class SyncNoteStamp(
    val id: Long, val updatedAt: Long, val position: Long, val folderId: Long?,
    val pinned: Boolean, val archived: Boolean, val locked: Boolean,
    val deletedAt: Long?, val reminderAt: Long?,
) {
    fun stamp() = "$updatedAt:$position:$folderId:$pinned:$archived:$locked:$deletedAt:$reminderAt"
}

/** A note some of whose media has yet to come. */
data class NoteArrival(val noteId: Long, val total: Int, val missing: Int)

data class HeldElsewhere(val awaited: String, val held: String)

@Dao
interface SyncDao {
    @Query("SELECT id, updatedAt, position, folderId, pinned, archived, locked, deletedAt, reminderAt FROM notes")
    suspend fun notes(): List<SyncNoteStamp>

    @Query("SELECT id, updatedAt, position, folderId, pinned, archived, locked, deletedAt, reminderAt FROM notes WHERE id = :id")
    suspend fun note(id: Long): SyncNoteStamp?

    @Query("SELECT id, updatedAt, position, folderId, pinned, archived, locked, deletedAt, reminderAt FROM notes WHERE id = :id")
    fun observeNote(id: Long): Flow<SyncNoteStamp?>

    @Query("SELECT * FROM sync_items")
    suspend fun items(): List<SyncItemEntity>

    @Query("SELECT * FROM sync_items WHERE kind = :kind AND localId = :id")
    suspend fun item(kind: String, id: Long): SyncItemEntity?

    @Query("SELECT * FROM sync_items WHERE uid = :uid AND kind = :kind")
    suspend fun itemByUid(kind: String, uid: String): SyncItemEntity?

    @Upsert
    suspend fun put(item: SyncItemEntity)

    @Query("DELETE FROM sync_items WHERE kind = :kind AND localId = :id")
    suspend fun forget(kind: String, id: Long)

    @Query("UPDATE sync_items SET baseJson = :base, syncedStamp = :stamp WHERE kind = :kind AND uid = :uid")
    suspend fun markSynced(kind: String, uid: String, stamp: String, base: String)

    @Query("UPDATE sync_items SET removedByUser = 1 WHERE kind = :kind AND localId IN (:ids) AND baseJson IS NOT NULL")
    suspend fun markRemoved(kind: String, ids: List<Long>)

    @Query("DELETE FROM sync_items WHERE kind = :kind AND localId IN (:ids) AND baseJson IS NULL")
    suspend fun forgetUnpublished(kind: String, ids: List<Long>)

    @Query("UPDATE sync_items SET baseJson = NULL, syncedStamp = NULL, removedByUser = 0")
    suspend fun resetBases()

    @Query("SELECT * FROM sync_blobs WHERE path = :path")
    suspend fun blob(path: String): SyncBlobEntity?

    @Query("SELECT * FROM sync_blobs WHERE sha256 = :sha256")
    suspend fun blobs(sha256: String): List<SyncBlobEntity>

    @Upsert
    suspend fun putBlob(blob: SyncBlobEntity)

    @Query("DELETE FROM sync_blobs WHERE path = :path")
    suspend fun forgetBlob(path: String)

    // ---- media that has yet to come ----------------------------------------
    // Its record has a negative size; see AWAITED.

    /** What was worked on last comes first, and in a notebook the first pages. */
    @Query(
        """
        SELECT b.sha256 FROM sync_blobs b
        INNER JOIN attachments a ON a.path = b.path
        INNER JOIN notes n ON n.id = a.noteId
        WHERE b.size < 0
        GROUP BY b.sha256
        ORDER BY MIN(n.deletedAt IS NOT NULL), MAX(n.updatedAt) DESC, MIN(a.pageIndex)
        """
    )
    suspend fun awaitedBlobs(): List<String>

    /** Awaited media whose bytes came to this device another way: the path to give up, the path to use. */
    @Query(
        "SELECT w.path AS awaited, h.path AS held FROM sync_blobs w " +
            "INNER JOIN sync_blobs h ON h.sha256 = w.sha256 AND h.size >= 0 WHERE w.size < 0"
    )
    suspend fun awaitedButHeld(): List<HeldElsewhere>

    @Query("SELECT path FROM sync_blobs WHERE size >= 0")
    suspend fun heldPaths(): List<String>

    @Query("UPDATE sync_blobs SET size = :size WHERE path = :path")
    suspend fun setBlobSize(path: String, size: Long)

    @Query(
        """
        SELECT DISTINCT b.sha256 FROM sync_blobs b
        INNER JOIN attachments a ON a.path = b.path
        INNER JOIN sync_items i ON i.kind = 'note' AND i.localId = a.noteId
        WHERE b.size >= 0 AND i.baseJson IS NOT NULL
        """
    )
    suspend fun syncedBlobs(): List<String>

    @Query(
        """
        SELECT a.noteId AS noteId, COUNT(*) AS total, SUM(b.size < 0) AS missing FROM attachments a
        INNER JOIN sync_blobs b ON b.path = a.path
        INNER JOIN notes n ON n.id = a.noteId
        WHERE n.deletedAt IS NULL AND EXISTS (SELECT 1 FROM sync_blobs WHERE size < 0)
        GROUP BY a.noteId HAVING SUM(b.size < 0) > 0
        """
    )
    fun observeWaiting(): Flow<List<NoteArrival>>

    @Query("SELECT * FROM sync_blobs WHERE size < 0")
    suspend fun awaitedRecords(): List<SyncBlobEntity>

    @Query("SELECT path FROM sync_blobs WHERE size < 0")
    fun observeAwaitedPaths(): Flow<List<String>>

    @Query("SELECT COUNT(*) FROM attachments a INNER JOIN sync_blobs b ON b.path = a.path WHERE a.noteId = :noteId AND a.type = 'IMAGE' AND b.size < 0")
    suspend fun awaitedIn(noteId: Long): Int

    @Query("SELECT COUNT(*) FROM notes WHERE deletedAt IS NULL")
    fun observeNoteCount(): Flow<Int>
}
