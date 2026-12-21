package com.example.fucknotes.media

import android.content.Context
import android.graphics.pdf.PdfDocument
import android.net.Uri
import com.example.fucknotes.data.model.MAX_NOTEBOOK_PAGES
import com.example.fucknotes.data.repo.NotesRepository
import com.example.fucknotes.media.docx.DocxPackage
import com.example.fucknotes.media.docx.DocxRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.UUID

/**
 * Imports a Word document as the pages it prints on.
 *
 * The document is laid out onto PDF pages of its own size and then taken in like any other PDF:
 * its look stays, and every page can be written on.
 */
class DocxImporter(private val context: Context, private val repo: NotesRepository) {
    suspend fun import(source: Uri, folderId: Long?, onProgress: (String) -> Unit = {}): Long =
        withContext(Dispatchers.IO) {
            val title = MediaStore.displayName(context, source).replace(Regex("(?i)\\.docx$"), "").ifBlank { "Word document" }
            val work = File(context.cacheDir, "docx-${UUID.randomUUID()}").apply { mkdirs() }
            val archive = File(work, "document.docx")
            val pages = File(work, "document.pdf")
            try {
                context.contentResolver.openInputStream(source)?.use { it.copyBounded(archive, 256 * MIB) }
                    ?: error("The Word document could not be opened")
                requireWord(archive)
                onProgress("Reading Word document…")
                val job = currentCoroutineContext()
                DocxPackage(archive).use { word ->
                    val pdf = PdfDocument()
                    try {
                        DocxRenderer(word).render(pdf, MAX_NOTEBOOK_PAGES) { page, total ->
                            job.ensureActive()
                            onProgress("Laying out page $page of $total…")
                        }
                        pages.outputStream().buffered().use(pdf::writeTo)
                    } finally { pdf.close() }
                }
                PdfImporter(context, repo).import(Uri.fromFile(pages), folderId) { done, total ->
                    onProgress("Importing page $done of $total…")
                }.also { repo.rename(it, title) }
            } finally { work.deleteRecursively() }
        }

    /** A `.docx` is a zip; the old `.doc` is another format altogether. */
    private fun requireWord(file: File) {
        val head = file.inputStream().use { input -> ByteArray(2).also { input.read(it) } }
        require(head[0] != 0xD0.toByte()) { "This is an old .doc file. Save it as .docx in Word, then import it." }
        require(head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) { "This file is not a Word document" }
    }
}

private const val MIB = 1024 * 1024

private suspend fun InputStream.copyBounded(target: File, limit: Int): Int {
    val buffer = ByteArray(32 * 1024)
    var size = 0
    target.outputStream().use { output ->
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = read(buffer)
            if (count < 0) break
            size += count
            require(size <= limit) { "Word document is too large to import" }
            output.write(buffer, 0, count)
        }
    }
    return size
}
