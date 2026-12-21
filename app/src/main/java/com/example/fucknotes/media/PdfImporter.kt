package com.example.fucknotes.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.example.fucknotes.data.db.AttachmentEntity
import com.example.fucknotes.data.ink.PageSpec
import com.example.fucknotes.data.model.AttachmentType
import com.example.fucknotes.data.model.MAX_NOTEBOOK_PAGES
import com.example.fucknotes.data.model.NoteType
import com.example.fucknotes.data.model.PaperStyle
import com.example.fucknotes.ServiceLocator
import com.example.fucknotes.data.repo.NotesRepository
import com.example.fucknotes.export.EditablePdf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Imports each PDF sheet as a durable page background, with ordinary editable ink above it. */
class PdfImporter(private val context: Context, private val repo: NotesRepository) {
    suspend fun import(source: Uri, folderId: Long?, onProgress: (Int, Int) -> Unit = { _, _ -> }): Long =
        withContext(Dispatchers.IO) {
            val sourceFile = File(context.cacheDir, "import-${UUID.randomUUID()}.pdf")
            val images = mutableListOf<File>()
            var reusable: Bitmap? = null
            val job = currentCoroutineContext()
            try {
                val marked = context.contentResolver.openInputStream(source)?.use { input ->
                    sourceFile.outputStream().use { EditablePdf.copyAndProbe(input, it) { job.ensureActive() } }
                } ?: error("The PDF could not be opened")
                // A PDF this app exported carries the note inside it; bring that back whole. Probe
                // the marker as a stream first so an ordinary large PDF does not get read into a
                // second full-size byte array before PdfRenderer starts its work.
                if (marked) {
                    val parts = EditablePdf.read(sourceFile)
                    if (NoteRestorer.payloadOf(parts) != null) {
                        onProgress(1, 1)
                        return@withContext NoteRestorer(context, repo, ServiceLocator.settings(context))
                            .restore(parts, folderId).noteId
                    }
                }
                val name = MediaStore.displayName(context, source).replace(Regex("(?i)\\.pdf$"), "")
                val backgrounds = mutableListOf<AttachmentEntity>()
                var spec = PageSpec.Default
                val descriptor = ParcelFileDescriptor.open(sourceFile, ParcelFileDescriptor.MODE_READ_ONLY)
                val renderer = try { PdfRenderer(descriptor) } catch (error: Throwable) {
                    descriptor.close()
                    throw error
                }
                renderer.use { pdf ->
                    require(pdf.pageCount in 1..MAX_NOTEBOOK_PAGES) {
                        "Choose a PDF with 1–$MAX_NOTEBOOK_PAGES pages"
                    }
                    repeat(pdf.pageCount) { index ->
                        currentCoroutineContext().ensureActive()
                        pdf.openPage(index).use { page ->
                            if (index == 0) {
                                val scale = minOf(1f, 2000f / maxOf(page.width, page.height))
                                spec = PageSpec(customWidth = (page.width * scale).coerceAtLeast(72f),
                                    customHeight = (page.height * scale).coerceAtLeast(72f))
                            }
                            // White-backed pages are opaque. Keep them ready for ImageParts' JPEG fast path.
                            val (width, height) = pdfRasterSize(page.width, page.height)
                            val previous = reusable
                            val bitmap = if (previous != null && previous.width == width && previous.height == height) {
                                previous
                            } else {
                                previous?.recycle()
                                Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { reusable = it }
                            }
                            bitmap.eraseColor(Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                            job.ensureActive()
                            // Small documents can keep exact diagram colours at little cost.
                            // Bound the total PNG work, using the JPEG fast path for large books.
                            val lossless = width.toLong() * height * pdf.pageCount <= 12_000_000L
                            val format = if (lossless) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                            val file = MediaStore.newFile(context, if (lossless) "png" else "jpg").also(images::add)
                            file.outputStream().buffered(65536).use {
                                check(bitmap.compress(format, 94, it)) { "Could not save PDF page" }
                            }
                            backgrounds += pageImage(0, file, index, spec, page.width, page.height, margin = 0f)
                        }
                        onProgress(index + 1, pdf.pageCount)
                    }
                }
                repo.createImportedNotebook(name.ifBlank { "Imported PDF" }, folderId, spec, backgrounds)
            } catch (error: Throwable) {
                images.forEach { it.delete() }
                throw error
            } finally {
                reusable?.recycle()
                sourceFile.delete()
            }
        }
}

internal fun pdfRasterSize(width: Int, height: Int): Pair<Int, Int> {
    require(width > 0 && height > 0) { "Invalid PDF page dimensions" }
    val scale = minOf(3.0, ImageParts.MAX_EDGE.toDouble() / maxOf(width, height))
    return (width * scale).toInt().coerceAtLeast(1) to (height * scale).toInt().coerceAtLeast(1)
}

/** Page-local image bounds shared by PDF import, photo placement, rendering and export. */
fun pageImage(
    noteId: Long, file: File, index: Int, spec: PageSpec,
    width: Int, height: Int, margin: Float = 24f,
): AttachmentEntity {
    val scale = minOf((spec.widthDp - margin * 2) / width.coerceAtLeast(1),
        (spec.heightDp - margin * 2) / height.coerceAtLeast(1))
    val w = width * scale
    val h = height * scale
    return AttachmentEntity(noteId = noteId, path = file.absolutePath, type = AttachmentType.IMAGE,
        pageIndex = index, pageX = (spec.widthDp - w) / 2, pageY = (spec.heightDp - h) / 2,
        pageWidth = w, pageHeight = h)
}
