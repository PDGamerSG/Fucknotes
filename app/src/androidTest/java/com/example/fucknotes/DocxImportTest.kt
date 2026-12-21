package com.example.fucknotes

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fucknotes.data.db.AppDatabase
import com.example.fucknotes.data.model.NoteType
import com.example.fucknotes.data.repo.NotesRepository
import com.example.fucknotes.media.DocxImporter
import com.example.fucknotes.media.MediaStore
import com.example.fucknotes.media.DocumentImporter
import com.example.fucknotes.media.DocumentType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class DocxImportTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val repo = NotesRepository(db)
    private val dir = File(context.cacheDir, "docx-test-${UUID.randomUUID()}").apply { mkdirs() }
    private val source = File(dir, "Study guide.DOCX")
    private val notes = mutableListOf<Long>()

    @After fun cleanup() = runBlocking {
        repo.deleteForever(notes)
        dir.deleteRecursively()
        db.close()
    }

    @Test fun aDocumentComesInAsThePagesItPrintsOn(): Unit = runBlocking {
        ZipOutputStream(source.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("word/document.xml"))
            zip.write("""
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
                    xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                    xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                    <w:body>
                      <w:p><w:r><w:rPr><w:b/><w:color w:val="C00000"/><w:sz w:val="48"/></w:rPr><w:t>Heading</w:t></w:r></w:p>
                      <w:p><w:r><w:t>A &amp; B</w:t><w:tab/><w:t>test</w:t><w:br/><w:t>second line</w:t></w:r></w:p>
                      <w:tbl><w:tr>
                        <w:tc><w:tcPr><w:shd w:val="clear" w:fill="D9E2F3"/></w:tcPr><w:p><w:r><w:t>one</w:t></w:r></w:p></w:tc>
                        <w:tc><w:p><w:r><w:t>two</w:t></w:r></w:p></w:tc>
                      </w:tr></w:tbl>
                      <w:p><w:r><w:drawing><wp:inline xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"><wp:extent cx="1270000" cy="1270000"/><a:blip r:embed="rId1"/></wp:inline></w:drawing></w:r></w:p>
                      <w:p><w:r><w:br w:type="page"/><w:t>After the break</w:t></w:r></w:p>
                    </w:body>
                </w:document>
            """.trimIndent().toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("word/_rels/document.xml.rels"))
            zip.write("""
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Target="media/pic.png"/>
                  <Relationship Id="rId2" Target="media/unused.png"/>
                </Relationships>
            """.trimIndent().toByteArray())
            zip.closeEntry()
            val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF20A060.toInt()) }
            for (name in listOf("pic", "unused")) {
                zip.putNextEntry(ZipEntry("word/media/$name.png"))
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, zip)
                zip.closeEntry()
            }
            bitmap.recycle()
        }
        val uri = Uri.fromFile(source)
        val importer = DocumentImporter(context, repo)
        val kind = requireNotNull(importer.detect(uri))
        assertEquals(DocumentType.Kind.DOCX, kind)
        val folder = repo.createFolder("Classes", null)
        val id = importer.import(uri, kind, folder) {}.also(notes::add)
        val note = requireNotNull(repo.getNote(id))
        assertEquals("Word pages come in to be written on", NoteType.NOTEBOOK, note.type)
        assertEquals("Study guide", note.title)
        assertEquals(folder, note.folderId)
        assertEquals("the page break makes a second page", 2, note.pageCount)
        val pages = repo.attachmentsForNote(id).sortedBy { it.pageIndex }
        assertEquals(2, pages.size)
        val first = MediaStore.decodeImage(File(pages[0].path))
        assertEquals("the document's own page shape", 612f / 792f, first.width.toFloat() / first.height, 0.01f)
        fun count(bitmap: Bitmap, match: (Int) -> Boolean): Int {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            return pixels.count(match)
        }
        fun near(a: Int, b: Int) = kotlin.math.abs(Color.red(a) - Color.red(b)) < 24 &&
            kotlin.math.abs(Color.green(a) - Color.green(b)) < 24 && kotlin.math.abs(Color.blue(a) - Color.blue(b)) < 24
        assertTrue("the shaded table cell", count(first) { near(it, 0xFFD9E2F3.toInt()) } > 2_000)
        assertTrue("the picture", count(first) { near(it, 0xFF20A060.toInt()) } > 5_000)
        assertTrue("the coloured heading", count(first) { near(it, 0xFFC00000.toInt()) } > 100)
        val second = MediaStore.decodeImage(File(pages[1].path))
        assertTrue("text after the break", count(second) { near(it, Color.BLACK) } > 50)
        assertEquals("and nothing of the first page", 0, count(second) { near(it, 0xFF20A060.toInt()) })
    }

    @Test fun rejectsOtherZipsWithoutCreatingANote(): Unit = runBlocking {
        ZipOutputStream(source.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("unrelated.xml"))
            zip.closeEntry()
        }
        val result = runCatching { DocxImporter(context, repo).import(Uri.fromFile(source), null) }
        assertTrue(result.isFailure)
        assertTrue(db.noteDao().allNotes().isEmpty())
    }
}
