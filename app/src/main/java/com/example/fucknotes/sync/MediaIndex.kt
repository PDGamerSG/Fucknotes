package com.example.fucknotes.sync

import android.content.Context
import com.example.fucknotes.data.db.AppDatabase
import com.example.fucknotes.data.db.SyncBlobEntity
import com.example.fucknotes.media.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** The size on the record of a file that a note names and that has yet to come to this device. */
internal const val AWAITED = -1L

/** The file holding the media with this hash, whichever note it came in with; null when it is not on this device. */
internal suspend fun AppDatabase.mediaFile(sha256: String): File? {
    syncDao().blobs(sha256).firstOrNull { File(it.path).isFile }?.let { return File(it.path) }
    // Existing media on an upgraded device is indexed lazily, only when it is needed.
    for (path in attachmentDao().unhashedPaths()) {
        if (mediaHash(path)?.sha256 == sha256) return File(path)
    }
    return null
}

/** Where the media with this hash is, or will be once it has come; null when nothing here names it. */
internal suspend fun AppDatabase.mediaPlace(sha256: String): File? =
    mediaFile(sha256) ?: syncDao().blobs(sha256).firstOrNull()?.let { File(it.path) }

/** The same, with a place kept for media that nothing here has named before. */
internal suspend fun AppDatabase.keepMediaPlace(context: Context, sha256: String, extension: String): File =
    mediaPlace(sha256) ?: MediaStore.newFile(context, extension.takeIf { it.matches(Regex("[a-zA-Z0-9]{1,12}")) } ?: "bin")
        .also { syncDao().putBlob(SyncBlobEntity(it.path, sha256, AWAITED)) }

/**
 * The hash and size of a media file, worked out once and remembered; null when the file is gone and
 * was never hashed. One that has yet to come is known by its hash all the same, so a note that
 * names it goes on naming it.
 */
internal suspend fun AppDatabase.mediaHash(path: String): SyncBlobEntity? {
    syncDao().blob(path)?.let { return it }
    val file = File(path).takeIf { it.isFile } ?: return null
    return withContext(Dispatchers.IO) {
        SyncBlobEntity(path, fileHash(file), file.length())
    }.also { syncDao().putBlob(it) }
}

/** The notes on the shelf that wait for pictures or recordings, by their id. */
internal fun AppDatabase.observeWaiting(): Flow<Map<Long, Arrival>> = syncDao().observeWaiting().distinctUntilChanged()
    .map { rows -> rows.associate { it.noteId to Arrival(it.missing, it.total) } }

internal fun fileHash(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
