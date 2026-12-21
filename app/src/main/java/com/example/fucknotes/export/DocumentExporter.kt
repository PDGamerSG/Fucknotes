package com.example.fucknotes.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Picture
import android.graphics.pdf.PdfDocument
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.example.fucknotes.ServiceLocator
import com.example.fucknotes.data.db.NoteEntity
import com.example.fucknotes.document.ContentsBlock
import com.example.fucknotes.document.PageSetup
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.ui.DocumentPages
import com.example.fucknotes.ui.document.DocumentBridge
import com.example.fucknotes.ui.document.StillDocumentHost
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Files made from a document. Its pages come from the same layout as the editor's, so they break in the same places. */
internal class DocumentExporter(private val context: Context) {
    private val documents = ServiceLocator.documents(context)

    /** A document with its pages worked out. */
    class Laid(val document: RichDocument, val pages: DocumentPages) {
        val setup: PageSetup get() = document.setup
    }

    private suspend fun lay(document: RichDocument, title: String) =
        Laid(document, DocumentBridge.layOut(context, document, StillDocumentHost(context, title)))

    /** Appends the document's pages, with their words as text that can be selected; returns the next page number. */
    suspend fun drawPdf(
        target: PdfDocument, note: NoteEntity, dark: Boolean, firstNumber: Int,
        links: MutableMap<Int, List<EditablePdf.Link>>, onPage: (Int, Int) -> Unit,
    ): Int {
        val laid = lay(documents.read(note).document, note.title)
        var number = firstNumber
        repeat(laid.pages.count) { index ->
            onPage(index + 1, laid.pages.count)
            val info = PdfDocument.PageInfo.Builder(ceil(laid.setup.width).toInt(), ceil(laid.setup.height).toInt(), number).create()
            val page = target.startPage(info)
            try { laid.draw(page.canvas, index, dark) } finally { target.finishPage(page) }
            links[number - 1] = laid.pages.links(index).filter { it.address.isWebAddress() }.map {
                EditablePdf.Link(it.left, it.top, it.right, it.bottom, info.pageHeight.toFloat(), it.address)
            }
            number++
        }
        return number
    }

    suspend fun firstPage(note: NoteEntity, dark: Boolean, width: Int): Bitmap =
        firstPage(documents.read(note).document, note.title, dark, width)

    /** The first page for the shelf. No page holds this many blocks, so a book costs no more than a letter. */
    suspend fun cover(note: NoteEntity, dark: Boolean, width: Int): Bitmap {
        val document = documents.read(note).document
        return firstPage(document.copy(blocks = document.blocks.take(80)), note.title, dark, width)
    }

    /** The first page as a picture, [width] pixels across. */
    suspend fun firstPage(document: RichDocument, title: String, dark: Boolean, width: Int): Bitmap {
        val laid = lay(document, title)
        val scale = width / laid.setup.width
        val record = Picture()
        laid.draw(record.beginRecording(ceil(laid.setup.width).toInt(), ceil(laid.setup.height).toInt()), 0, dark)
        record.endRecording()
        val bitmap = Bitmap.createBitmap(width, (laid.setup.height * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply { scale(scale, scale) }.drawPicture(record)
        return bitmap
    }

    suspend fun writeWord(note: NoteEntity, target: File) {
        val document = readable(note)
        // Laying a long document out takes a moment, and only a table of contents has a use for it.
        val pages = if (document.blocks.any { it is ContentsBlock }) lay(document, note.title).pages.headingPages else emptyMap()
        DocumentBridge.writeWord(document, note.title, target, pages) { sha -> documents.pictureFile(sha) }
    }

    suspend fun writeHtml(note: NoteEntity, target: File) =
        target.writeText(DocumentBridge.html(readable(note)) { sha -> documents.pictureFile(sha) })

    suspend fun markdown(note: NoteEntity): String =
        DocumentBridge.markdown(readable(note)) { sha -> documents.pictureFile(sha) }

    /** An export is a copy to keep, so it may not quietly hold only the bare words. */
    private suspend fun readable(note: NoteEntity): RichDocument =
        documents.read(note).also { check(it.problem == null) { it.problem.orEmpty() } }.document
}

/**
 * Draws a page on a canvas that only records, such as a PDF page's; it is measured in points.
 *
 * Always on the main thread: Compose sends all text of the process through one shared canvas object,
 * so text drawn elsewhere ends up on the screen, or the screen's text on this page.
 */
internal suspend fun DocumentExporter.Laid.draw(canvas: Canvas, index: Int, dark: Boolean) = withContext(Dispatchers.Main) {
    CanvasDrawScope().draw(
        Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(canvas), Size(setup.width, setup.height),
    ) { with(pages) { drawPage(index, dark) } }
}

internal fun String.isWebAddress(): Boolean =
    listOf("http://", "https://", "mailto:", "tel:").any { startsWith(it, ignoreCase = true) }
