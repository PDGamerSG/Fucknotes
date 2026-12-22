package com.example.fucknotes

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fucknotes.data.db.AppDatabase
import com.example.fucknotes.data.db.AttachmentEntity
import com.example.fucknotes.data.db.SyncBlobEntity
import com.example.fucknotes.data.ink.InkCodec
import com.example.fucknotes.data.ink.InkStroke
import com.example.fucknotes.data.model.InkTool
import com.example.fucknotes.data.ink.NotebookLayout
import com.example.fucknotes.data.ink.PageSpec
import com.example.fucknotes.data.model.AttachmentType
import com.example.fucknotes.data.model.ChecklistItem
import com.example.fucknotes.data.model.NoteType
import com.example.fucknotes.data.model.PageAppearance
import com.example.fucknotes.data.model.PaperStyle
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.PageBreakBlock
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.pictures
import com.example.fucknotes.export.NoteExporter
import com.example.fucknotes.media.MediaStore
import com.example.fucknotes.sync.AWAITED
import com.example.fucknotes.sync.sha256
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import kotlin.math.sin

/**
 * Every kind of note saved as a PDF, with all its pages, pictures and handwriting. The files stay in
 * the app's external folder until the next run, so that they can be pulled and opened in another reader.
 */
@RunWith(AndroidJUnit4::class)
class SaveAsPdfTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val repo = ServiceLocator.notes(context)
    private val exporter = NoteExporter(context, repo)
    private val folder = File(context.getExternalFilesDir(null), "saved").apply { mkdirs() }
    private val notes = ArrayList<Long>()

    @After fun clean() = runBlocking { repo.deleteForever(notes) }

    @Test fun aPdfNotebookWithInk() = runBlocking {
        val id = repo.createNote(NoteType.NOTEBOOK, null, "Notebook", paperStyle = PaperStyle.PLAIN, paperColorArgb = -1,
            pageCount = 3, pagesExplicitlyCreated = true).also(notes::add)
        val spec = PageSpec.decode(repo.getNote(id)!!.pageFormat)
        repeat(3) { page ->
            repo.addAttachment(AttachmentEntity(noteId = id, path = picture("PDF page ${page + 1}", Color.YELLOW), type = AttachmentType.IMAGE,
                pageIndex = page, pageX = 40f, pageY = 40f, pageWidth = spec.widthDp - 80, pageHeight = 300f))
        }
        val ink = List(3) { wave(NotebookLayout.topOf(it, spec) + 420f, Color.BLUE) }
        repo.save(repo.getNote(id)!!.copy(drawingJson = InkCodec.encode(ink)))
        val pages = save(id, "notebook")
        assertEquals(3, pages.size)
        pages.forEach { assertTrue("picture", it.has(Color.YELLOW)); assertTrue("ink", it.has(Color.BLUE)) }
    }

    @Test fun aCanvas() = runBlocking {
        val id = repo.createNote(NoteType.DRAWING, null, "Canvas").also(notes::add)
        repo.addAttachment(AttachmentEntity(noteId = id, path = picture("On a canvas", Color.YELLOW), type = AttachmentType.IMAGE,
            pageIndex = 0, pageX = -200f, pageY = -500f, pageWidth = 300f, pageHeight = 200f))
        repo.save(repo.getNote(id)!!.copy(drawingJson = InkCodec.encode(listOf(wave(0f, Color.BLUE), wave(1500f, Color.RED)))))
        val pages = save(id, "canvas")
        for (color in listOf(Color.YELLOW, Color.BLUE, Color.RED)) assertTrue(Integer.toHexString(color), pages.any { it.has(color) })
    }

    @Test fun aLongTextNoteWithAPicture() = runBlocking {
        val id = repo.createNote(NoteType.TEXT, null, "Text").also(notes::add)
        repo.save(repo.getNote(id)!!.copy(body = (1..140).joinToString("\n") { "Line $it of a long note" }))
        repo.addAttachment(AttachmentEntity(noteId = id, path = picture("In a text note", Color.YELLOW), type = AttachmentType.IMAGE))
        val pages = save(id, "text")
        assertTrue("${pages.size}", pages.size > 1)
        assertTrue("picture", pages.any { it.has(Color.YELLOW) })
    }

    @Test fun aLongChecklist() = runBlocking {
        val id = repo.createNote(NoteType.CHECKLIST, null, "Checklist").also(notes::add)
        repo.save(repo.getNote(id)!!.copy(checklistJson = repo.encodeChecklist(List(90) { ChecklistItem("$it", "Thing number ${it + 1}", it % 2 == 0) })))
        assertTrue(save(id, "checklist").size > 1)
    }

    @Test fun aDocumentWithAPicture() = runBlocking {
        val documents = ServiceLocator.documents(context)
        val id = documents.create(null, "Document", RichDocument()).also(notes::add)
        val hash = documents.addPicture(id, File(picture("In a document", Color.YELLOW)), "png")
        val document = RichDocument(blocks = listOf(
            Paragraph(text = "First page"), ImageBlock(sha256 = hash, extension = "png", width = 300f, height = 150f), PageBreakBlock(), Paragraph(text = "Second page"),
        ))
        documents.save(id, "Document", PageAppearance.LIGHT, documents.encode(document), document.pictures())
        val pages = save(id, "document")
        assertEquals(2, pages.size)
        assertTrue("picture", pages.first().has(Color.YELLOW))
    }

    @Test fun aPageThatHasYetToComeIsSaidBeforeAnythingIsWritten() = runBlocking {
        val id = repo.createNote(NoteType.NOTEBOOK, null, "Half here").also(notes::add)
        val path = picture("late", Color.YELLOW)
        val hash = sha256(File(path).readBytes())
        repo.addAttachment(AttachmentEntity(noteId = id, path = path, type = AttachmentType.IMAGE, pageIndex = 0, pageWidth = 100f, pageHeight = 100f))
        assertNull(exporter.stillDownloading(listOf(id)))
        AppDatabase.get(context).syncDao().putBlob(SyncBlobEntity(path, hash, AWAITED))
        assertEquals("One page or picture is still downloading. Try again when everything is on this device.", exporter.stillDownloading(listOf(id)))
        val target = File(folder, "never.pdf")
        try {
            exporter.savePdf(repo.getNote(id)!!, Uri.fromFile(target), darkStyle = false, editable = true) {}
            fail("A PDF with a hole was written")
        } catch (_: IOException) { }
        assertFalse(target.exists())
    }

    private suspend fun save(id: Long, name: String): List<Bitmap> {
        val file = File(folder, "$name.pdf")
        exporter.savePdf(repo.getNote(id)!!, Uri.fromFile(file), darkStyle = false, editable = true) {}
        return PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
            List(pdf.pageCount) { index ->
                pdf.openPage(index).use { page ->
                    Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888).also {
                        it.eraseColor(Color.WHITE)
                        page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    }
                }
            }
        }
    }

    private fun picture(words: String, color: Int): String {
        val bitmap = Bitmap.createBitmap(600, 300, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply { drawColor(color); drawText(words, 40f, 160f, Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 60f }) }
        return MediaStore.newFile(context, "png").also { file -> file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }.path
    }

    private fun wave(top: Float, color: Int): InkStroke {
        val inputs = MutableStrokeInputBatch()
        for (i in 0..60) inputs.add(InputToolType.STYLUS, 60f + i * 6, top + 40f * sin(i / 5f), i * 8L)
        return InkStroke(Stroke(InkCodec.brushFor(InkTool.PEN, color, 8f, 1f), inputs), InkTool.PEN)
    }

    private fun Bitmap.has(color: Int): Boolean {
        for (y in 0 until height) for (x in 0 until width) {
            val at = getPixel(x, y)
            if (listOf(Color.red(at) - Color.red(color), Color.green(at) - Color.green(color), Color.blue(at) - Color.blue(color)).all { it in -40..40 }) return true
        }
        return false
    }
}
