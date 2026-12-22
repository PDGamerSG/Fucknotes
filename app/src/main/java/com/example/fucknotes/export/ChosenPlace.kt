package com.example.fucknotes.export

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File

/** Fills the document at [target], which Android's picker made or the user agreed to replace. */
internal fun Context.copyToDocument(file: File, target: Uri) {
    contentResolver.openOutputStream(target, "wt")?.use { output ->
        file.inputStream().use { it.copyTo(output, 65536) }
    } ?: error("Cannot write to this location")
}

/**
 * The picker makes an empty document before anything is written. When [write] fails, that one is taken
 * away again. A file that was already there and that nothing was written to stays as it was.
 */
internal suspend fun Context.writingTo(target: Uri, write: suspend () -> Unit) {
    val before = lengthOf(target)
    try {
        write()
    } catch (error: Throwable) {
        if (before == 0L || lengthOf(target) != before) runCatching { DocumentsContract.deleteDocument(contentResolver, target) }
        throw error
    }
}

private fun Context.lengthOf(target: Uri): Long? =
    runCatching { contentResolver.openFileDescriptor(target, "r")?.use { it.statSize } }.getOrNull()
