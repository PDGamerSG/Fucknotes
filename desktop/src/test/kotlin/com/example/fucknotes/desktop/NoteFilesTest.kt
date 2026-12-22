package com.example.fucknotes.desktop

import androidx.compose.ui.ImageComposeScene
import com.example.fucknotes.desktop.files.FileDialogs
import com.example.fucknotes.desktop.files.NoteFiles
import com.example.fucknotes.desktop.files.readDocument
import com.example.fucknotes.desktop.library.Library
import com.example.fucknotes.desktop.library.NoteDraft
import com.example.fucknotes.desktop.ui.ExportFormat
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.DocumentCodec
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.Span
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.plainText
import com.example.fucknotes.document.ui.fonts.BundledFonts
import com.example.fucknotes.sync.MediaRef
import com.example.fucknotes.sync.NoteDoc
import com.example.fucknotes.sync.sha256
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.apache.pdfbox.Loader
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO

/** What goes out of the app has to be readable by others, and what comes in has to look the same here. */
class NoteFilesTest {
    @get:Rule val temp = TemporaryFolder()
    private val library by lazy { Library(FileLocalStore(temp.newFolder().toPath())) }
    private val files by lazy { NoteFiles(library, FileDialogs { null }, "Alex", CoroutineScope(Dispatchers.Default)) }

    @Before
    fun startGraphics() = ImageComposeScene(1, 1).close()

    private fun notebook() = NoteDoc("n", title = "Tides", type = "NOTEBOOK", paperStyle = "GRID", colorArgb = 0xffEDF3EC.toInt(), lineColorArgb = 0xffA9C8F0.toInt(),
        drawingJson = desktopJson.encodeToString(StoredInk(strokes = tideStudy(0) + tideStudy(842))), pageCount = 2, pagesExplicitlyCreated = true)

    @Test
    fun aNotebookGoesOutAsAPdfWithOneSheetForEachPage() = runBlocking {
        val path = temp.root.toPath().resolve("tides.pdf")
        files.write(notebook(), ExportFormat.PDF, path)
        Loader.loadPDF(path.toFile()).use { pdf ->
            assertEquals(2, pdf.numberOfPages)
            assertEquals("Tides", pdf.documentInformation.title)
            assertEquals(595f, pdf.getPage(0).mediaBox.width, 1f)
            assertEquals(842f, pdf.getPage(0).mediaBox.height, 1f)
            val page = PDFRenderer(pdf).renderImage(0, 1f)
            assertEquals("The paper keeps its colour", 0xffEDF3EC.toInt(), page.getRGB(4, 4))
            // "TIDE STUDY" is written in near-black strokes there.
            val dark = (62..300).sumOf { x -> (94..126).count { y -> page.getRGB(x, y) and 0xff < 80 } }
            assertTrue("$dark dark pixels", dark > 400)
        }
        assertTrue("Ink goes out as shapes, not as pictures", Files.size(path) < 400_000)
    }

    @Test
    fun aPdfComesInAsANotebookWhosePagesArePictures() = runBlocking {
        val pdf = temp.root.toPath().resolve("Chart.pdf")
        files.write(notebook(), ExportFormat.PDF, pdf)
        val read = files.import(listOf(pdf), null, listOf("charts")) {}
        assertEquals(emptyList<String>(), read.warnings)
        val note = checkNotNull(library.read(read.notes.single()))
        assertEquals("NOTEBOOK", note.type)
        assertEquals("Chart", note.title)
        assertEquals(listOf("charts"), note.tags)
        assertEquals(2, note.pageCount)
        assertEquals(listOf(0, 1), note.media.map { it.pageIndex })
        val page = PageSize.decode(note.pageFormat)
        assertEquals(595f, page.width, 1f)
        for (ref in note.media) {
            assertEquals(page.width, ref.width, 1f)
            val file = checkNotNull(library.store.blob(ref))
            assertEquals(ref.sha256, sha256(file.readBytes()))
            assertEquals(2048, ImageIO.read(file).height)
        }
    }

    @Test
    fun picturesBecomePagesAndOneThatIsNoneIsNamed() = runBlocking {
        val folder = temp.newFolder().toPath()
        val good = listOf("a.png", "b.png").map { Files.write(folder.resolve(it), coastPicture(300 + it[0].code, 200)) }
        val bad = Files.writeString(folder.resolve("c.png"), "not a picture")
        val odd = Files.writeString(folder.resolve("d.xyz"), "?")
        val broken = Files.writeString(folder.resolve("e.pdf"), "%PDF-1.4 nothing")
        val read = files.import(good + listOf(bad, odd, broken), null, emptyList()) {}
        val note = checkNotNull(library.read(read.notes.single()))
        assertEquals(2, note.pageCount)
        assertEquals(3, read.warnings.size)
        assertTrue(read.warnings.any { "c.png" in it } && read.warnings.any { "d.xyz" in it } && read.warnings.any { "e.pdf" in it })
    }

    @Test
    fun aNotebookGoesOutAsPicturesWithoutReplacingWhatIsThere() = runBlocking {
        val folder = temp.newFolder().toPath()
        Files.writeString(folder.resolve("tides 2.png"), "mine")
        files.write(notebook(), ExportFormat.PNG, folder.resolve("tides.png"))
        assertEquals("mine", Files.readString(folder.resolve("tides 2.png")))
        val names = Files.list(folder).use { all -> all.map { it.fileName.toString() }.sorted().toList() }
        assertEquals(listOf("tides 2 (1).png", "tides 2.png", "tides.png"), names)
        assertEquals(1785, ImageIO.read(folder.resolve("tides.png").toFile()).width)
    }

    @Test
    fun aDocumentGoesOutInEveryFormatAndComesBackWithItsWordsTableAndPicture() = runBlocking {
        val sea = library.store.addMedia(coastPicture())
        val report = sampleReport().let { it.copy(blocks = it.blocks + ImageBlock(sha256 = sea, extension = "png", width = 320f, height = 200f)) }
        val picture = MediaRef(sea, "png", "IMAGE")
        val made = library.create(NoteDraft("DOCUMENT", "Report", body = report.plainText(), documentJson = DocumentCodec.encode(report), media = listOf(picture)))
        val note = checkNotNull(library.read(made))
        val folder = temp.newFolder().toPath()

        val pdf = folder.resolve("Report.pdf")
        files.write(note, ExportFormat.PDF, pdf)
        Loader.loadPDF(pdf.toFile()).use { read ->
            fun plain(text: String) = text.replace(Regex("\\s+"), "")
            val words = plain(PDFTextStripper().getText(read))
            for (block in report.blocks.filterIsInstance<Paragraph>()) assertTrue("“${block.text}” can be found and copied in the PDF", plain(block.text) in words)
            assertTrue(read.pages.any { page -> page.resources.xObjectNames.any { page.resources.isImageXObject(it) } })
        }

        for (format in listOf(ExportFormat.DOCX, ExportFormat.HTML, ExportFormat.MARKDOWN)) {
            val path = folder.resolve("Report.${format.extension}")
            files.write(note, format, path)
            val back = checkNotNull(library.read(files.import(listOf(path), null, emptyList()) {}.notes.single()))
            val document = DocumentCodec.decode(back.documentJson)
            val table = document.blocks.filterIsInstance<TableBlock>().single()
            assertEquals("$format", report.blocks.filterIsInstance<Paragraph>().map { it.text }.filter { it.isNotBlank() }, document.blocks.filterIsInstance<Paragraph>().map { it.text }.filter { it.isNotBlank() })
            assertEquals("$format", report.blocks.filterIsInstance<TableBlock>().single().rows.size, table.rows.size)
            assertEquals("$format", listOf(sea), back.media.map { it.sha256 })
        }
    }

    @Test
    fun everyLetterOfEveryFontCanBeFoundInThePdf() = runBlocking {
        // Pairs that many fonts draw as one shape.
        val words = "Fifty jetty officers often fled the affluent tide, waffles aflame, at fjord 1/2 --> free offline"
        val document = RichDocument(blocks = BundledFonts.bundled.filter { "Devanagari" !in it.name && "Math" !in it.name }.flatMap { family ->
            listOf(CharFormat(font = family.name, size = 12f), CharFormat(font = family.name, size = 12f, bold = true, italic = true)).map { Paragraph(text = "${family.name}: $words", spans = listOf(Span(0, family.name.length + 2 + words.length, it))) }
        })
        val pdf = temp.newFolder().toPath().resolve("Fonts.pdf")
        files.write(NoteDoc("f", title = "Fonts", type = "DOCUMENT", documentJson = DocumentCodec.encode(document)), ExportFormat.PDF, pdf)
        fun plain(text: String) = text.replace(Regex("\\s+"), "").lowercase()
        val found = Loader.loadPDF(pdf.toFile()).use { plain(PDFTextStripper().getText(it)) }
        val lost = document.blocks.map { (it as Paragraph).text }.filter { plain(it) !in found }
        assertEquals(emptyList<String>(), lost.distinct())
    }

    @Test
    fun typedNotesGoOutAsPlainText() = runBlocking {
        val path = temp.root.toPath().resolve("list.txt")
        files.write(NoteDoc("c", type = "CHECKLIST", checklistJson = """[{"text":"Rope","checked":true},{"text":"Chart"}]"""), ExportFormat.TEXT, path)
        assertEquals("[x] Rope\n[ ] Chart", Files.readString(path))
    }

    @Test
    fun textFilesComeInWhateverWroteThem() {
        fun read(name: String, bytes: ByteArray) = readDocument(Files.write(temp.newFolder().toPath().resolve(name), bytes)).document.blocks.map { (it as com.example.fucknotes.document.Paragraph).text }
        assertEquals(listOf("Grüße", "zwei"), read("a.txt", "\uFEFFGrüße\r\nzwei\r\n".toByteArray()))
        assertEquals(listOf("Grüße"), read("b.txt", "Grüße".toByteArray(charset("windows-1252"))))
        assertEquals(listOf("Grüße"), read("c.txt", "Grüße".toByteArray(Charsets.UTF_16)))
    }

    @Test
    fun aPictureAddedToANoteIsKeptOnceAndMarkedAsUsed() = runBlocking {
        val path: Path = Files.write(temp.root.toPath().resolve("sea.png"), coastPicture(400, 250))
        val uid = library.create(NoteDraft("TEXT", "Sea"))
        val session = checkNotNull(library.open(uid))
        files.attach(session, listOf(path))
        files.attach(session, listOf(path))
        library.close(uid)
        val note = checkNotNull(library.read(uid))
        assertEquals(2, note.media.size)
        assertEquals(1, note.media.map { it.sha256 }.toSet().size)
        assertNotNull(library.store.blob(note.media[0]))
    }
}
