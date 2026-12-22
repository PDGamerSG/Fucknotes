package com.example.fucknotes.media

import android.content.Context
import android.net.Uri
import com.example.fucknotes.ServiceLocator
import com.example.fucknotes.ui.document.DocumentBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Takes a Word, Markdown, web or text file in as a document note that can be edited like any other. */
class DocumentFileImporter(private val context: Context) {
    suspend fun import(source: Uri, kind: DocumentType.Kind, folderId: Long?, onProgress: (String) -> Unit): Long =
        withContext(Dispatchers.IO) {
            onProgress("Reading ${kind.label}…")
            val name = MediaStore.displayName(context, source).substringBeforeLast('.').trim()
            val read = context.contentResolver.openInputStream(source)?.buffered()?.use { DocumentBridge.read(kind, it) }
                ?: error("The file could not be opened")
            val files = ArrayList<Pair<File, String>>()
            try {
                read.pictures.forEach { picture ->
                    val file = MediaStore.newFile(context, picture.extension)
                    files += file to picture.extension
                    file.writeBytes(picture.bytes)
                }
                onProgress("Saving document…")
                val id = ServiceLocator.documents(context)
                    .create(folderId, name.ifBlank { read.title.orEmpty() }.ifBlank { "Imported document" }, read.document, files)
                ImportRemarks.keep(id, read.warnings)
                id
            } catch (error: Throwable) {
                files.forEach { it.first.delete() }
                throw error
            }
        }
}

/** What an import could not keep, told once: when the new note opens. */
object ImportRemarks {
    private var latest: Pair<Long, String>? = null

    @Synchronized fun keep(noteId: Long, warnings: List<String>) {
        if (warnings.isEmpty()) return
        val shown = warnings.take(3).joinToString(" ")
        latest = noteId to if (warnings.size > 3) "$shown (and ${warnings.size - 3} more)" else shown
    }

    @Synchronized fun take(noteId: Long): String? = latest?.takeIf { it.first == noteId }?.second?.also { latest = null }
}
