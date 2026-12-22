package com.example.fucknotes.desktop.files

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.example.fucknotes.desktop.InkPage
import com.example.fucknotes.desktop.InkRepository
import com.example.fucknotes.desktop.PageSize
import com.example.fucknotes.desktop.edit.DesktopDocumentHost
import com.example.fucknotes.desktop.edit.PICTURES
import com.example.fucknotes.desktop.edit.scaled
import com.example.fucknotes.desktop.edit.storePicture
import com.example.fucknotes.desktop.firstTitle
import com.example.fucknotes.desktop.isInk
import com.example.fucknotes.desktop.library.Library
import com.example.fucknotes.desktop.library.NoteDraft
import com.example.fucknotes.desktop.library.NoteSession
import com.example.fucknotes.desktop.ui.ExportFormat
import com.example.fucknotes.desktop.rowsOf
import com.example.fucknotes.desktop.words
import com.example.fucknotes.document.DocumentCodec
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.plainText
import com.example.fucknotes.document.ui.layOutPages
import com.example.fucknotes.sync.MediaRef
import com.example.fucknotes.sync.NoteDoc
import com.example.fucknotes.sync.stillDownloading
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.apache.pdfbox.printing.PDFPageable
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.awt.Desktop
import java.awt.print.PrinterJob
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.nameWithoutExtension
import kotlin.math.roundToInt

/** Files on their way into the library, and notes on their way out of it. */
internal class NoteFiles(private val library: Library, private val dialogs: FileDialogs, private val author: String, private val scope: CoroutineScope) {
    private val ink = InkRepository()
    val readable = DOCUMENT_FILES + "pdf" + PICTURES

    // ---- in --------------------------------------------------------------------------------------

    class Imported(val notes: List<String>, val warnings: List<String>)

    suspend fun choose(): List<Path> = dialogs.open("Import", readable)

    /** Each document and PDF becomes a note; pictures brought in together become the pages of one notebook. */
    suspend fun import(paths: List<Path>, folderUid: String?, tags: List<String>, progress: (String) -> Unit): Imported = withContext(Dispatchers.IO) {
        val notes = ArrayList<String>()
        val warnings = ArrayList<String>()
        val pictures = paths.filter { it.extension.lowercase() in PICTURES }
        for (path in paths - pictures.toSet()) {
            ensureActive()
            val name = path.fileName.toString()
            progress("Importing $name")
            try {
                when (path.extension.lowercase()) {
                    in DOCUMENT_FILES -> notes += document(path, folderUid, tags, warnings)
                    "pdf" -> notes += pdf(path, folderUid, tags, progress)
                    else -> warnings += "“$name” is not a kind of file this app can open."
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // A damaged file can fail in any way. The others still come in.
                warnings += "“$name” could not be read" + (error.message?.takeIf { error is IOException && it.isNotBlank() }?.let { ": $it" } ?: ".")
            }
        }
        if (pictures.isNotEmpty()) pictures(pictures, folderUid, tags, warnings, progress)?.let(notes::add)
        Imported(notes, warnings)
    }

    private suspend fun document(path: Path, folderUid: String?, tags: List<String>, warnings: MutableList<String>): String {
        val read = readDocument(path)
        warnings += read.warnings
        val media = read.media.map { (sha, file) ->
            check(library.store.addMedia(file.bytes) == sha) { "The pictures of this file do not match" }
            MediaRef(sha, file.extension, "IMAGE", createdAt = System.currentTimeMillis())
        }
        return library.create(NoteDraft(
            "DOCUMENT", read.title?.takeIf { it.isNotBlank() } ?: path.nameWithoutExtension, folderUid, tags = tags,
            body = read.document.plainText(), documentJson = DocumentCodec.encode(read.document), media = media,
        ))
    }

    private suspend fun pdf(path: Path, folderUid: String?, tags: List<String>, progress: (String) -> Unit): String {
        val media = ArrayList<MediaRef>()
        var count = 1
        var page = PageSize(0f, 0f)
        val format = readPdf(path, { count = it }) { picture ->
            currentCoroutineContext().ensureActive()
            if (picture.index == 0) page = PageSize.decode(pdfFormat(picture.width, picture.height))
            media += onPage(library.store.addMedia(picture.bytes), picture.extension, picture.index, page, picture.width, picture.height, margin = 0f)
            if (count > 3) progress("Importing ${path.fileName}, page ${picture.index + 1} of $count")
        }
        return library.create(NoteDraft("NOTEBOOK", path.nameWithoutExtension, folderUid, paperStyle = "PLAIN", paperColor = -1, pageFormat = format, pageCount = count, media = media, tags = tags))
    }

    private suspend fun pictures(paths: List<Path>, folderUid: String?, tags: List<String>, warnings: MutableList<String>, progress: (String) -> Unit): String? {
        val page = PageSize.decode("A4")
        val media = ArrayList<MediaRef>()
        for (path in paths.take(Library.MAX_PAGES)) {
            progress("Importing ${path.fileName}")
            val stored = storePicture(library.store, Files.readAllBytes(path))
            if (stored == null) { warnings += "“${path.fileName}” is not a picture this app can show."; continue }
            media += onPage(stored.sha256, stored.extension, media.size, page, stored.pixelWidth.toFloat(), stored.pixelHeight.toFloat(), margin = 48f)
        }
        if (media.isEmpty()) return null
        return library.create(NoteDraft("NOTEBOOK", paths.first().nameWithoutExtension, folderUid, paperStyle = "PLAIN", paperColor = -1, pageCount = media.size, media = media, tags = tags))
    }

    /** Fitted into the page and centred, as the tablet does it. */
    private fun onPage(sha: String, extension: String, index: Int, page: PageSize, width: Float, height: Float, margin: Float): MediaRef {
        val scale = minOf((page.width - margin * 2) / width.coerceAtLeast(1f), (page.height - margin * 2) / height.coerceAtLeast(1f))
        return MediaRef(sha, extension, "IMAGE", createdAt = System.currentTimeMillis(), pageIndex = index,
            x = (page.width - width * scale) / 2, y = (page.height - height * scale) / 2, width = width * scale, height = height * scale)
    }

    suspend fun attachPictures(session: NoteSession) = attach(session, dialogs.open("Add pictures", PICTURES))

    suspend fun attach(session: NoteSession, paths: List<Path>) {
        for (path in paths) {
            val stored = storePicture(library.store, withContext(Dispatchers.IO) { Files.readAllBytes(path) }) ?: throw IOException("“${path.fileName}” is not a picture this app can show.")
            val ref = MediaRef(stored.sha256, stored.extension, "IMAGE", createdAt = System.currentTimeMillis())
            session.edit { it.copy(media = it.media + ref) }
        }
    }

    // ---- out -------------------------------------------------------------------------------------

    /** Asks where to, writes, and names the file. Null when the user thought better of it. */
    suspend fun export(uid: String, format: ExportFormat, headingPages: Map<String, Int> = emptyMap(), progress: (String) -> Unit): Path? {
        val note = library.read(uid) ?: return null
        if (format != ExportFormat.TEXT) checkWhole(note)
        val path = dialogs.save(if (format == ExportFormat.PDF) "Save as PDF" else "Export", note.firstTitle, format.extension) ?: return null
        progress("Exporting ${path.fileName}")
        write(note, format, path, headingPages)
        return path
    }

    /** Says so before the user is asked where to, when something of the note has yet to come. */
    private suspend fun checkWhole(note: NoteDoc) {
        val missing = note.media.filter { it.type == "IMAGE" }.distinctBy { it.sha256 }.count { library.store.blob(it) == null }
        stillDownloading(missing, "computer")?.let { throw IOException(it) }
    }

    suspend fun write(note: NoteDoc, format: ExportFormat, path: Path, headingPages: Map<String, Int> = emptyMap()) = withContext(Dispatchers.Default) {
        when (format) {
            ExportFormat.PDF -> pdf(note).use { writer -> beside(path) { writer.document.save(it.toFile()) } }
            ExportFormat.PNG -> pictures(note, path)
            ExportFormat.TEXT -> beside(path) { file ->
                Files.writeString(file, if (note.type == "CHECKLIST") rowsOf(note.checklistJson).joinToString("\n") { "[${if (it.checked) "x" else " "}] ${it.text}" } else note.words())
            }
            ExportFormat.DOCX -> document(note, DocumentFormat.DOCX, path, headingPages)
            ExportFormat.HTML -> document(note, DocumentFormat.HTML, path)
            ExportFormat.MARKDOWN -> document(note, DocumentFormat.MARKDOWN, path)
        }
    }

    private suspend fun document(note: NoteDoc, format: DocumentFormat, path: Path, headingPages: Map<String, Int> = emptyMap()) {
        val document = documentOf(note)
        val media = note.media.associate { it.sha256 to library.store.blob(it) }
        withContext(Dispatchers.IO) { writeDocument(document, note.firstTitle, author, format, path, headingPages) { sha -> media[sha]?.readBytes() } }
    }

    private suspend fun documentOf(note: NoteDoc): RichDocument = if (note.type == "DOCUMENT") DocumentCodec.decode(note.documentJson) else withContext(Dispatchers.IO) {
        asDocument(note) { ref -> library.store.blob(ref)?.let { file -> runCatching { Image.makeFromEncoded(file.readBytes()).use { Size(it.width.toFloat(), it.height.toFloat()) } }.getOrNull() } }
    }

    suspend fun pdf(note: NoteDoc): PdfWriter {
        val writer = PdfWriter(note.firstTitle, author)
        try {
            if (note.isInk) {
                val page = ink.page(note)
                val images = pictures(note)
                for (view in views(page)) {
                    currentCoroutineContext().ensureActive()
                    writer.page(view.width, view.height) { sheet(page, view, images) }
                }
            } else {
                val host = DesktopDocumentHost(library.store, scope, dialogs, note.firstTitle, author, {})
                val document = documentOf(note)
                val pages = layOutPages(document, host, createFontFamilyResolver())
                val size = document.setup
                for (index in 0 until pages.count) {
                    currentCoroutineContext().ensureActive()
                    writer.page(size.width, size.height, pages.links(index)) { with(pages) { drawPage(index) } }
                }
            }
            return writer
        } catch (error: Throwable) {
            writer.close()
            throw error
        }
    }

    /** A notebook page by page; a canvas whole. */
    private fun views(page: InkPage): List<Rect> =
        if (page.notebook) List(page.pageCount) { Rect(Offset(0f, it * page.page.height), Size(page.page.width, page.page.height)) } else listOf(page.bounds)

    /** On paper a note is always light. */
    private fun DrawScope.sheet(page: InkPage, view: Rect, images: Map<String, ImageBitmap>) =
        withTransform({ translate(-view.left, -view.top) }) { with(page) { paint(view, 1f, false, images) } }

    suspend fun pictures(note: NoteDoc, maxPixels: Int = 4096): Map<String, ImageBitmap> = withContext(Dispatchers.IO) {
        note.media.filter { it.type == "IMAGE" }.distinctBy { it.sha256 }.mapNotNull { ref ->
            val file = library.store.blob(ref) ?: return@mapNotNull null
            runCatching { ref.sha256 to Image.makeFromEncoded(file.readBytes()).use { scaled(it, maxPixels) } }.getOrNull()
        }.toMap()
    }

    private suspend fun pictures(note: NoteDoc, path: Path) {
        val page = ink.page(note)
        val images = pictures(note)
        val views = views(page)
        for ((index, view) in views.withIndex()) {
            // Large enough to print, and no larger than a picture viewer can open.
            val scale = minOf(PNG_SCALE, 8192f / maxOf(view.width, view.height))
            val bitmap = ImageBitmap((view.width * scale).roundToInt().coerceAtLeast(1), (view.height * scale).roundToInt().coerceAtLeast(1))
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap), Size(bitmap.width.toFloat(), bitmap.height.toFloat())) {
                withTransform({ scale(scale, scale, Offset.Zero); translate(-view.left, -view.top) }) { with(page) { paint(view, scale, false, images) } }
            }
            val png = checkNotNull(Image.makeFromBitmap(bitmap.asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)).bytes
            beside(if (index == 0) path else free(path, index + 1)) { Files.write(it, png) }
        }
    }

    /** The user agreed to one name; the pages after it must not replace anything. */
    private fun free(path: Path, page: Int): Path =
        generateSequence(0) { it + 1 }.map { path.resolveSibling("${path.nameWithoutExtension} $page${if (it == 0) "" else " ($it)"}.png") }.first { !Files.exists(it) }

    /** Shows the system's print dialog. */
    suspend fun print(uid: String, progress: (String) -> Unit) {
        val note = library.read(uid) ?: return
        checkWhole(note)
        progress("Preparing ${note.firstTitle}")
        withContext(Dispatchers.Default) { pdf(note) }.use { writer ->
            val job = PrinterJob.getPrinterJob()
            job.jobName = note.firstTitle
            job.setPageable(PDFPageable(writer.document))
            if (withContext(Dispatchers.Main) { job.printDialog() }) withContext(Dispatchers.IO) { progress("Printing ${note.firstTitle}"); job.print() }
        }
    }

    /** Recordings play in the system's own player, from a copy it can do with what it likes. */
    suspend fun play(ref: MediaRef) = withContext(Dispatchers.IO) {
        val file = library.store.blob(ref) ?: throw IOException("This recording has not arrived on this computer yet.")
        val copy = Files.createTempDirectory("fucknotes-").resolve("Recording.${ref.extension}")
        Files.copy(file.toPath(), copy)
        copy.toFile().deleteOnExit(); copy.parent.toFile().deleteOnExit()
        Desktop.getDesktop().open(copy.toFile())
    }

    private companion object { const val PNG_SCALE = 3f }
}
