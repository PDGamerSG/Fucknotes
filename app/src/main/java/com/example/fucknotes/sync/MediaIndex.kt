package com.example.fucknotes.sync

import com.example.fucknotes.data.db.AppDatabase
import com.example.fucknotes.data.db.SyncBlobEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** The file holding the media with this hash, whichever note it came in with; null when it is not on this device. */
internal suspend fun AppDatabase.mediaFile(sha256: String): File? {
    syncDao().blobs(sha256).firstOrNull { File(it.path).isFile }?.let { return File(it.path) }
    // Existing media on an upgraded device is indexed lazily, only when it is needed.
    for (path in attachmentDao().unhashedPaths()) {
        if (mediaHash(path)?.sha256 == sha256) return File(path)
    }
    return null
}

/** The hash and size of a media file, worked out once and remembered; null when the file is gone. */
internal suspend fun AppDatabase.mediaHash(path: String): SyncBlobEntity? {
    syncDao().blob(path)?.let { return it }
    val file = File(path).takeIf { it.isFile } ?: return null
    return withContext(Dispatchers.IO) {
        SyncBlobEntity(path, fileHash(file), file.length())
    }.also { syncDao().putBlob(it) }
}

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
