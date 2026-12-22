package com.example.fucknotes.media

import android.content.Context
import android.net.Uri
import com.example.fucknotes.data.repo.NotesRepository
import com.example.fucknotes.media.DocumentType.Kind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** File picker and VIEW/SEND intents use the same type detection, conversion and progress reporting. */
class DocumentImporter(private val context: Context, private val repo: NotesRepository) {
    suspend fun detect(uri: Uri, declaredType: String? = null): Kind? = withContext(Dispatchers.IO) {
        DocumentType.kindOf(declaredType, MediaStore.displayName(context, uri))
            ?: DocumentType.kindOf(runCatching { context.contentResolver.getType(uri) }.getOrNull(), uri.path)
    }

    /** [asDocument] matters for a Word file only: as pages to write on, or as text to edit. */
    suspend fun import(uri: Uri, kind: Kind, folderId: Long?, asDocument: Boolean = false, onProgress: (String) -> Unit): Long {
        onProgress("Opening ${kind.label}…")
        return when (kind) {
            Kind.DOCX -> if (asDocument) DocumentFileImporter(context).import(uri, kind, folderId, onProgress)
                else DocxImporter(context, repo).import(uri, folderId, onProgress)
            Kind.MARKDOWN, Kind.HTML, Kind.TEXT -> DocumentFileImporter(context).import(uri, kind, folderId, onProgress)
            Kind.SLIDES -> PptxImporter(context, repo).import(uri, folderId, onProgress)
            Kind.PDF -> PdfImporter(context, repo).import(uri, folderId) { done, total ->
                onProgress("Importing PDF page $done of $total…")
            }
        }
    }
}
