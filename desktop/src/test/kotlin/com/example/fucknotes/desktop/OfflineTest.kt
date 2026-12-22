package com.example.fucknotes.desktop

import androidx.compose.ui.ImageComposeScene
import com.example.fucknotes.desktop.edit.DesktopDocumentHost
import com.example.fucknotes.desktop.files.FileDialogs
import com.example.fucknotes.desktop.files.NoteFiles
import com.example.fucknotes.desktop.library.NoteDraft
import com.example.fucknotes.desktop.ui.ExportFormat
import com.example.fucknotes.document.DocumentCodec
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.plainText
import com.example.fucknotes.sync.Arrival
import com.example.fucknotes.sync.DeviceInfo
import com.example.fucknotes.sync.DriveRemote
import com.example.fucknotes.sync.FakeDrive
import com.example.fucknotes.sync.MediaRef
import com.example.fucknotes.sync.NoteDoc
import com.example.fucknotes.sync.SyncEngine
import com.example.fucknotes.sync.SyncStatus
import com.example.fucknotes.sync.sha256
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.apache.pdfbox.Loader
import org.apache.pdfbox.rendering.PDFRenderer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Color
import java.awt.Font
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.SocketException
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO

/** What was synced once opens, pages, takes edits and becomes a PDF without a network, also after a start without one. */
class OfflineTest {
    @get:Rule val temp = TemporaryFolder()
    private val drive = FakeDrive()
    private val scope = CoroutineScope(Dispatchers.Default)

    @Before fun startGraphics() = ImageComposeScene(1, 1).close()
    @After fun stop() = drive.close()

    /** The app as it starts, against the Drive on this machine. */
    private suspend fun start(root: Path): DesktopSession = checkNotNull(DesktopSessions(root, null, env = {
        when (it) { "FUCKNOTES_SYNC_URL" -> drive.url; "FUCKNOTES_SYNC_TOKEN" -> "me"; else -> null }
    }).restore())

    private fun DesktopSession.files() = NoteFiles(library, FileDialogs { null }, "", scope)
    private suspend fun DesktopSession.stop() { library.shutDown() }

    private fun page(number: Int): ByteArray {
        val image = BufferedImage(298, 421, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply {
            color = tint(number); fillRect(0, 0, 298, 421)
            color = Color.BLACK; font = Font(Font.SANS_SERIF, Font.PLAIN, 28); drawString("PDF page ${number + 1}", 40, 210)
        }
        return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    }
    private fun tint(number: Int) = Color(120 + number * 5, 250 - number * 6, 200)

    @Test
    fun aSyncedLibraryNeedsNoNetwork() = runBlocking {
        val origin = FileLocalStore(temp.newFolder("origin").toPath())
        val pages = List(PAGES, ::page)
        val media = pages.mapIndexed { i, it -> MediaRef(origin.addMedia(it), "png", "IMAGE", pageIndex = i, width = 595f, height = 842f, createdAt = i + 1L) }
        val figure = origin.addMedia(coastPicture(400, 250))
        val recording = origin.addMedia("a recording".toByteArray())
        val report = RichDocument(blocks = listOf(Paragraph(text = "Before"), ImageBlock(sha256 = figure, extension = "png", width = 300f, height = 190f), Paragraph(text = "After")))
        for (note in listOf(
            NoteDoc("pdf", "Reader", "NOTEBOOK", paperStyle = "PLAIN", colorArgb = -1, pageCount = PAGES, media = media, createdAt = 1, updatedAt = 5),
            NoteDoc("doc", "Report", "DOCUMENT", body = report.plainText(), documentJson = DocumentCodec.encode(report), media = listOf(MediaRef(figure, "png", "IMAGE")), createdAt = 1, updatedAt = 2),
            NoteDoc("talk", "Talk", body = "Recorded", media = listOf(MediaRef(recording, "m4a", "AUDIO", durationMs = 9)), createdAt = 1, updatedAt = 1),
        )) assertNotNull(origin.save(note, create = true))
        SyncEngine(origin, DriveRemote({ "me" }, drive.url), DeviceInfo("origin", "Origin", "macos")).syncOnce()

        // The network goes after eleven pages, and the app is closed.
        val root = temp.newFolder("app").toPath()
        drive.downloadsLeft = 11
        val first = start(root)
        assertThrows(IOException::class.java) { runBlocking { checkNotNull(first.engine).syncOnce() } }
        first.stop()

        val half = start(root)
        val here = withTimeout(5_000) { half.store.arriving.first { "pdf" in it.notes } }.notes.getValue("pdf")
        assertTrue("$here", here.total == PAGES && here.here in 7..11)
        assertThrows(SocketException::class.java) { runBlocking { checkNotNull(half.engine).syncOnce() } }
        assertEquals(SyncStatus.Phase.OFFLINE, checkNotNull(half.engine).status.value.phase)
        val refusal = assertThrows(IOException::class.java) { runBlocking { half.files().export("pdf", ExportFormat.PDF) {} } }
        assertEquals("${here.missing} pages or pictures are still downloading. Try again when everything is on this computer.", refusal.message)
        half.library.rename("pdf", "Renamed while offline")

        // A document that is open meanwhile gets its picture as soon as it comes, however long that takes.
        val shown = async(Dispatchers.Default) { DesktopDocumentHost(half.store, scope, FileDialogs { null }, "", "", {}).loadImage(figure, "png", 400) }
        delay(300)
        assertFalse(shown.isCompleted)
        drive.unreachable = false
        drive.downloadsLeft = Int.MAX_VALUE
        checkNotNull(half.engine).syncOnce()
        assertNotNull(withTimeout(5_000) { shown.await() })
        assertEquals(emptyMap<String, Arrival>(), withTimeout(5_000) { half.store.arriving.first { it.notes.isEmpty() } }.notes)
        half.stop()

        // From here on there is no network at all.
        drive.unreachable = true
        val cold = start(root)
        assertThrows(SocketException::class.java) { runBlocking { checkNotNull(cold.engine).syncOnce() } }
        val pdf = checkNotNull(cold.library.read("pdf"))
        assertEquals("Renamed while offline", pdf.title)
        assertEquals("No page was taken away", media, pdf.media)
        for ((i, ref) in pdf.media.withIndex()) assertArrayEquals(pages[i], checkNotNull(cold.store.blob(ref)).readBytes())
        assertEquals("a recording", checkNotNull(cold.store.blob(checkNotNull(cold.library.read("talk")).media.single())).readText())
        cold.library.change(listOf("pdf")) { it.copy(drawingJson = desktopJson.encodeToString(StoredInk(strokes = tideStudy(0)))) }
        val file = temp.root.toPath().resolve("reader.pdf")
        cold.files().write(checkNotNull(cold.library.read("pdf")), ExportFormat.PDF, file)
        Loader.loadPDF(file.toFile()).use { read ->
            assertEquals(PAGES, read.numberOfPages)
            for (i in 0 until PAGES) {
                val got = Color(PDFRenderer(read).renderImage(i, 0.5f).getRGB(290, 415))
                val want = tint(i)
                assertTrue("page $i: $got", listOf(got.red - want.red, got.green - want.green, got.blue - want.blue).all { it in -6..6 })
            }
        }
        cold.files().write(checkNotNull(cold.library.read("doc")), ExportFormat.PDF, temp.root.toPath().resolve("report.pdf"))
        cold.stop()

        // What was done without a network goes up later, and still names every page.
        drive.unreachable = false
        val back = start(root)
        checkNotNull(back.engine).syncOnce()
        assertEquals(0, back.store.pending.value)
        assertEquals(media, checkNotNull(back.library.read("pdf")).media)
        back.stop()
    }

    @Test
    fun aStartWithoutInternetOpensTheAccountsNotesAndKeepsTheSignIn() = runBlocking {
        val root = temp.newFolder().toPath()
        val owner = "owner@example.test"
        Files.writeString(root.resolve("account.json"), desktopJson.encodeToString(SavedAccount(owner, "Owner", inKeyring = false)))
        val credential = Files.createDirectory(root.resolve("credentials")).resolve("refresh-" + sha256(root.toAbsolutePath().normalize().toString() + "\n" + owner))
        Files.writeString(credential, "grant")
        val client = GoogleClient("id", "secret")
        // Nobody listens there, as with no network.
        val nowhere = java.net.ServerSocket(0).use { it.localPort }
        val oauth = GoogleOAuth(client, java.net.URI("http://127.0.0.1:$nowhere/token")) { fail("No browser may open") }
        val session = checkNotNull(DesktopSessions(root, client, oauth, env = { null }).restore())
        val uid = session.library.create(NoteDraft("TEXT", "Written on a train"))
        val engine = checkNotNull(session.engine)
        repeat(2) {
            assertThrows(SocketException::class.java) { runBlocking { engine.syncOnce() } }
            assertEquals("Not a reason to ask for a new sign-in", SyncStatus.Phase.OFFLINE, engine.status.value.phase)
        }
        assertEquals("grant", Files.readString(credential))
        assertEquals("Written on a train", session.library.read(uid)?.title)
        session.stop()
    }

    /** Every kind of note, for the eye and for other readers: `FUCKNOTES_PDFS` names a folder that keeps the files. */
    @Test
    fun everyKindOfNoteBecomesAWholePdf() = runBlocking {
        val folder = System.getenv("FUCKNOTES_PDFS")?.let { Files.createDirectories(Path.of(it)) } ?: temp.newFolder().toPath()
        val session = DesktopSessions(temp.newFolder("alone").toPath(), null, env = { null }).openLocal()
        val store = session.store
        val coast = MediaRef(store.addMedia(coastPicture(400, 250)), "png", "IMAGE")
        val ink = desktopJson.encodeToString(StoredInk(strokes = tideStudy(0) + tideStudy(842)))
        val report = sampleReport().let { it.copy(blocks = it.blocks + ImageBlock(sha256 = coast.sha256, extension = "png", width = 320f, height = 200f)) }
        val made = mapOf(
            "notebook" to NoteDoc("a", "PDF notebook", "NOTEBOOK", paperStyle = "PLAIN", colorArgb = -1, pageCount = 3, drawingJson = ink,
                media = List(3) { MediaRef(store.addMedia(page(it)), "png", "IMAGE", pageIndex = it, width = 595f, height = 842f) }),
            "canvas" to NoteDoc("b", "Canvas", "DRAWING", drawingJson = ink, media = listOf(coast.copy(pageIndex = 0, x = 700f, y = 100f, width = 400f, height = 250f))),
            "text" to NoteDoc("c", "Text", "TEXT", body = (1..140).joinToString("\n") { "Line $it of a long note" }, media = listOf(coast)),
            "checklist" to NoteDoc("d", "Checklist", "CHECKLIST", checklistJson = (1..70).joinToString(",", "[", "]") { """{"text":"Thing number $it","checked":${it % 2 == 0}}""" }),
            "document" to NoteDoc("e", "Document", "DOCUMENT", documentJson = DocumentCodec.encode(report), media = listOf(coast)),
        )
        val pages = made.mapValues { (name, note) ->
            val file = folder.resolve("$name.pdf")
            session.files().write(note, ExportFormat.PDF, file)
            Loader.loadPDF(file.toFile()).use { read ->
                val pictures = read.pages.sumOf { page -> page.resources.xObjectNames.count { page.resources.isImageXObject(it) } }
                assertTrue("$name has $pictures pictures", pictures >= if (name == "checklist") 0 else if (name == "notebook") 3 else 1)
                read.numberOfPages
            }
        }
        assertEquals(3, pages["notebook"])
        assertEquals(1, pages["canvas"])
        assertTrue("$pages", listOf("text", "checklist").all { pages.getValue(it) > 1 })
        session.stop()
    }

    private companion object { const val PAGES = 20 }
}
