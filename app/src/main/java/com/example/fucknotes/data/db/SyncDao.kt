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
}
