package com.example.fucknotes.sync

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import java.io.File

/** The remote version a local item was last level with. */
@Serializable
data class Base(val rev: String, val ancestors: List<Ancestor>, val hash: StateHash) {
    /**
     * Whether [note] is all of this version. Up to 1.3.0 a page whose file was not to be found was
     * taken out of the note as it was stored, beside the hash of the whole version.
     */
    fun isWhole(note: NoteDoc) = note.hash().content == hash.content

    companion object {
        /**
         * For a note that is not whole. It must never pass for the version it came from, or the next
         * edit would take the page from every device. With a base that nobody has, the engine reads
         * the version again, and an edit made before that is kept beside it.
         */
        val UNREAD = Base("", emptyList(), StateHash("", ""))
    }
}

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

/** What was downloaded is not what its name says. */
class WrongBytes(sha256: String) : IllegalStateException("The download of $sha256 failed its checksum")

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
     * A blob the doc names may still be missing here. The item keeps the reference all the same, and
     * [missingBlobs] lists it until it has come. A folder uid that is unknown here means none.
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

    /**
     * The SHA-256 of every blob that a note here names and this device lacks, in the order they are
     * wanted. That includes one that was here and got lost.
     */
    suspend fun missingBlobs(): List<String>

    /** The SHA-256 of every blob that is here and that a note the account knows names. */
    suspend fun syncedBlobs(): Set<String>

    /**
     * Takes over [file] (moves it) as the bytes of blob [sha256]. Throws [WrongBytes] when they are
     * not, and drops the file when no note names the blob any more.
     */
    suspend fun addBlob(sha256: String, file: File)

    /** A folder for unfinished downloads, on the same volume as the media. */
    val tempDir: File

    /** Emits after local edits; the engine debounces. */
    fun changes(): Flow<Unit>
}
