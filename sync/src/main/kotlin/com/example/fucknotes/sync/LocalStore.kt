package com.example.fucknotes.sync

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import java.io.File

/** The remote version a local item was last level with. */
@Serializable
data class Base(val rev: String, val ancestors: List<Ancestor>, val hash: StateHash)

/**
 * One local folder or note, without its contents.
 *
 * [stamp] is any string that changes whenever the item's synced fields change; it must be cheap,
 * since every pass reads all of them. [syncedStamp] is the stamp stored with [base].
 */
data class LocalItem(
    val kind: Kind,
    val uid: String,
    /** Null once the item is gone from this device. */
    val stamp: String?,
    val base: Base?,
    val syncedStamp: String?,
    /** The user deleted it for good here. A row that is merely missing is fetched again. */
    val removedByUser: Boolean = false,
    val locked: Boolean = false,
    /** Open with unsaved changes: leave it alone until they are saved. */
    val busy: Boolean = false,
)

data class LocalDoc(val doc: Doc, val stamp: String)

/** One device's notes, as the sync engine sees them. */
interface LocalStore {
    /**
     * Every folder and note on this device, plus records of removed ones that still have a
     * [LocalItem.base]. Items seen for the first time get their permanent uid here.
     */
    suspend fun items(): List<LocalItem>

    /** The full item, or null when it is gone. Media hashes are filled in. */
    suspend fun load(kind: Kind, uid: String): LocalDoc?

    /**
     * Writes [doc] over the item (or adds it) and records [base] as synced, in one transaction.
     * Does nothing and returns false when the item's stamp is no longer [expectedStamp] (null: the
     * item must not exist) or it is busy, so an edit made meanwhile is never overwritten.
     * Every blob the doc names is already in place. A folder uid that is unknown here means none.
     * The user's `updatedAt` from the doc is kept.
     */
    suspend fun apply(doc: Doc, base: Base, expectedStamp: String?): Boolean

    /** Deletes the item because another device did. Same [expectedStamp] rule as [apply]. */
    suspend fun applyRemoval(kind: Kind, uid: String, expectedStamp: String?): Boolean

    /** The item as it was at [stamp] is now also remote version [base]. */
    suspend fun markSynced(kind: Kind, uid: String, stamp: String, base: Base)

    /** Forgets the bookkeeping of an item that is gone here and remotely. */
    suspend fun forget(kind: Kind, uid: String)

    /** The bytes behind a [MediaRef] of a loaded note, or null when this device lacks them. */
    suspend fun blob(ref: MediaRef): File?

    /** Takes over [file] (moves it) as the bytes of [ref]. */
    suspend fun addBlob(ref: MediaRef, file: File)

    /** A folder for unfinished downloads, on the same volume as the media. */
    val tempDir: File

    /** Emits after local edits; the engine debounces. */
    fun changes(): Flow<Unit>
}
