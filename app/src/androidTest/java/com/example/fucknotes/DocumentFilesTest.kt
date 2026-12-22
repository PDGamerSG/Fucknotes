package com.example.fucknotes

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fucknotes.data.model.PageAppearance
import com.example.fucknotes.document.Align
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ContentsBlock
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.PageBreakBlock
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.Span
import com.example.fucknotes.document.pictures
import com.example.fucknotes.export.ExportFormat
import com.example.fucknotes.export.NoteExporter
import com.example.fucknotes.media.DocumentFileImporter
import com.example.fucknotes.media.DocumentImporter
import com.example.fucknotes.media.DocumentType
import com.example.fucknotes.media.MediaStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipFile

/** Documents as files: out in every format, and in again. */
@RunWith(AndroidJUnit4::class)
class DocumentFilesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val repo = ServiceLocator.notes(context)
    private val documents = ServiceLocator.documents(context)
    private val exporter = NoteExporter(context, repo)
    private val notes = ArrayList<Long>()

    @After fun clean() = runBlocking { repo.deleteForever(notes) }

    @Test fun everyEditableFormatComesBackWithItsWordsLooksAndPicture() = runBlocking {
        val id = sample()
        for ((format, kind) in listOf(
            ExportFormat.DOCX to DocumentType.Kind.DOCX, ExportFormat.HTML to DocumentType.Kind.HTML,
            ExportFormat.MARKDOWN to DocumentType.Kind.MARKDOWN,
        )) {
            val file = exporter.export(repo.getNote(id)!!, format)
            val back = DocumentFileImporter(context).import(Uri.fromFile(file), kind, null) {}.also(notes::add)
            val document = documents.read(repo.getNote(back)!!).document
            val texts = document.blocks.filterIsInstance<Paragraph>()
            assertTrue("$format: ${texts.map { it.text }}", texts.any { it.text == "Heat and work" && it.format.style == "Heading 1" })
            val bold = texts.single { it.text == "A bold claim and a link" }
            assertTrue("$format", bold.spans.any { it.format.bold == true && bold.text.substring(it.start, it.end) == "bold" })
            assertTrue("$format", bold.spans.any { it.format.link == "https://example.com/heat" })
            val sha = document.pictures().single().sha256
            assertEquals("$format", Color.RED, BitmapFactory.decodeFile(documents.pictureFile(sha)!!.path).getPixel(5, 5))
            file.delete()
        }
    }

    @Test fun thePdfHasEveryPageItsTextAndItsLinks() = runBlocking {
        val id = sample()
        val file = exporter.export(repo.getNote(id)!!, ExportFormat.PDF, editable = true)
        PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
            assertEquals(2, pdf.pageCount)
            pdf.openPage(0).use { page ->
                assertEquals(596, page.width)
                assumeTrue(Build.VERSION.SDK_INT >= 35)
                val text = page.textContents.joinToString(" ") { it.text }
                assertTrue(text, "A bold claim and a link" in text)
                assertEquals("https://example.com/heat", page.linkContents.single().uri.toString())
            }
        }
        // The file is also the note: opened on another device it is a document again.
        notes += DocumentImporter(context, repo).import(Uri.fromFile(file), DocumentType.Kind.PDF, null) {}
        file.delete()
        Unit
    }

    @Test fun wordsInThePdfCanBeFoundLetterByLetter() = runBlocking {
        assumeTrue(Build.VERSION.SDK_INT >= 35)
        // Letters that many fonts join into one shape, for which a PDF file has no letters.
        val words = "Written fifty offices"
        notes += ServiceLocator.documents(context).create(null, "Letters", RichDocument(blocks = listOf(Paragraph(text = words))))
        val file = exporter.export(repo.getNote(notes.last())!!, ExportFormat.PDF)
        PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
            pdf.openPage(0).use { page -> assertEquals(words, page.textContents.joinToString(" ") { it.text }.trim()) }
        }
        file.delete()
        Unit
    }

    @Test fun plainTextAndTheFirstPageAreExportedToo() = runBlocking {
        val id = sample()
        val text = exporter.export(repo.getNote(id)!!, ExportFormat.TEXT)
        assertTrue(text.readText().startsWith("Heat and work"))
        val image = exporter.export(repo.getNote(id)!!, ExportFormat.IMAGE, darkStyle = false)
        val page = BitmapFactory.decodeFile(image.path)
        val colors = HashSet<Int>()
        for (y in 0 until page.height step 4) for (x in 0 until page.width step 4) colors += page.getPixel(x, y)
        assertTrue("The page shows its picture", Color.RED in colors)
        assertTrue("and its words", colors.any { Color.luminance(it) < 0.05f })
        text.delete(); image.delete()
        Unit
    }

    @Test fun aWordFileCanStillBecomePagesToWriteOn() = runBlocking {
        val file = exporter.export(repo.getNote(sample())!!, ExportFormat.DOCX)
        val pages = DocumentImporter(context, repo).import(Uri.fromFile(file), DocumentType.Kind.DOCX, null) {}.also(notes::add)
        val document = DocumentImporter(context, repo).import(Uri.fromFile(file), DocumentType.Kind.DOCX, null, asDocument = true) {}.also(notes::add)
        assertEquals("NOTEBOOK", repo.getNote(pages)!!.type.name)
        assertEquals("DOCUMENT", repo.getNote(document)!!.type.name)
        file.delete()
        Unit
    }

    @Test fun aTextFileKeepsItsLines() = runBlocking {
        val file = File(context.cacheDir, "shopping.txt").apply { writeText("one\r\ntwo\n\nthree\n") }
        val id = DocumentFileImporter(context).import(Uri.fromFile(file), DocumentType.Kind.TEXT, null) {}.also(notes::add)
        assertEquals("shopping", repo.getNote(id)!!.title)
        assertEquals(listOf("one", "two", "", "three"), documents.read(repo.getNote(id)!!).document.blocks.map { (it as Paragraph).text })
        file.delete()
        Unit
    }

    @Test fun aWordFilesTableOfContentsKnowsItsPages() = runBlocking {
        val document = RichDocument(blocks = listOf(
            ContentsBlock(), Paragraph(text = "First", format = ParagraphFormat(style = "Heading 1")), PageBreakBlock(),
            Paragraph(text = "Second", format = ParagraphFormat(style = "Heading 1")), Paragraph(text = "end"),
        ))
        val file = exporter.export(repo.getNote(documents.create(null, "Contents", document).also(notes::add))!!, ExportFormat.DOCX)
        val xml = ZipFile(file).use { zip -> zip.getInputStream(zip.getEntry("word/document.xml")).readBytes().decodeToString() }
        val contents = xml.substring(0, xml.lastIndexOf("Second")).replace(Regex("<w:instrText[^>]*>[^<]*</w:instrText>"), "")
        val numbers = Regex("<w:t[^>]*>(\\d+)</w:t>").findAll(contents).map { it.groupValues[1] }.toList()
        assertEquals(contents, listOf("1", "2"), numbers)
        file.delete()
        Unit
    }

    private suspend fun sample(): Long {
        val id = documents.create(null, "Heat", RichDocument()).also(notes::add)
        val file = MediaStore.newFile(context, "png")
        file.outputStream().use { Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val sha = documents.addPicture(id, file, "png")
        assertNotNull(documents.pictureFile(sha))
        val document = RichDocument(blocks = listOf(
            Paragraph(text = "Heat and work", format = ParagraphFormat(style = "Heading 1")),
            Paragraph(text = "A bold claim and a link", spans = listOf(
                Span(2, 6, CharFormat(bold = true)), Span(19, 23, CharFormat(link = "https://example.com/heat")),
            )),
            ImageBlock(sha256 = sha, extension = "png", width = 200f, height = 100f, align = Align.CENTER),
            PageBreakBlock(),
            Paragraph(text = "On the second page"),
        ))
        documents.save(id, "Heat", PageAppearance.LIGHT, documents.encode(document), document.pictures())
        return id
    }
}
