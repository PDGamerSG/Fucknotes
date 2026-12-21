package com.example.fucknotes.desktop.edit

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.example.fucknotes.desktop.FileLocalStore
import com.example.fucknotes.desktop.files.FileDialogs
import com.example.fucknotes.desktop.platform
import com.example.fucknotes.document.DocumentCodec
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.formats.HtmlDocument
import com.example.fucknotes.document.pictures
import com.example.fucknotes.document.ui.ClipboardContent
import com.example.fucknotes.document.ui.DocumentCommand
import com.example.fucknotes.document.ui.DocumentFonts
import com.example.fucknotes.document.ui.DocumentHost
import com.example.fucknotes.sync.MediaRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicReference
import javax.imageio.ImageIO
import kotlin.math.roundToInt

/** Pictures the apps can draw. */
internal val PICTURES = listOf("png", "jpg", "jpeg", "webp", "gif", "bmp")

/** What the document editor needs from this computer. */
internal class DesktopDocumentHost(
    private val store: FileLocalStore,
    private val scope: CoroutineScope,
    private val dialogs: FileDialogs,
    override val title: String,
    override val author: String,
    private val onProblem: (String) -> Unit,
    private val clipboard: () -> Clipboard = { Toolkit.getDefaultToolkit().systemClipboard },
) : DocumentHost {
    override val fonts: DocumentFonts get() = desktopFonts
    override val isMac: Boolean = platform == "macos"
    /** A desktop has no camera worth asking for. */
    override val takePhoto: ((onTaken: (DocumentCommand.InsertImage) -> Unit) -> Unit)? = null

    override suspend fun loadImage(sha256: String, extension: String, maxPixels: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val ref = MediaRef(sha256, extension, "IMAGE")
        val file = store.blob(ref) ?: withTimeoutOrNull(ARRIVAL_MS) {
            // The words of a new note come first, its pictures a moment later.
            store.blobGeneration.first { store.blob(ref) != null }
            store.blob(ref)
        } ?: return@withContext null
        try {
            Image.makeFromEncoded(Files.readAllBytes(file.toPath())).use { scaled(it, maxPixels) }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }

    override fun pickImages(onPicked: (DocumentCommand.InsertImage) -> Unit) {
        scope.launch {
            for (path in dialogs.open("Insert pictures", PICTURES)) keep(withContext(Dispatchers.IO) { Files.readAllBytes(path) }, path.fileName.toString())?.let(onPicked)
        }
    }

    /** Stores a picture and says how to insert it; null, with a word to the user, when it is none. */
    suspend fun keep(bytes: ByteArray, name: String): DocumentCommand.InsertImage? = withContext(Dispatchers.Default) {
        val stored = storePicture(store, bytes)
        if (stored == null) onProblem("“$name” is not a picture this app can show.")
        stored
    }

    override fun openLink(address: String) {
        val link = runCatching { URI(address.trim()) }.getOrNull()
        if (link?.scheme?.lowercase() !in listOf("http", "https", "mailto", "tel")) return onProblem("This link does not lead to a web page.")
        scope.launch(Dispatchers.IO) { runCatching { Desktop.getDesktop().browse(link) }.onFailure { onProblem("The link could not be opened.") } }
    }

    override suspend fun readClipboard(): ClipboardContent? = withContext(Dispatchers.IO) {
        val content = clipboard().getContents(null) ?: return@withContext null
        fun <T> read(flavor: DataFlavor, type: Class<T>): T? =
            if (content.isDataFlavorSupported(flavor)) runCatching { type.cast(content.getTransferData(flavor)) }.getOrNull() else null
        val document = read(DOCUMENT, String::class.java)
        val html = read(DataFlavor.fragmentHtmlFlavor, String::class.java) ?: read(DataFlavor.allHtmlFlavor, String::class.java)
        val text = read(DataFlavor.stringFlavor, String::class.java)
        // Office programs put a picture of the text beside the text. The words are what is wanted then.
        val picture = if (document != null || !text.isNullOrBlank()) null else
            read(DataFlavor.javaFileListFlavor, List::class.java)?.firstNotNullOfOrNull { file ->
                (file as? File)?.takeIf { it.extension.lowercase() in PICTURES }?.let { storePicture(store, it.readBytes()) }
            } ?: read(DataFlavor.imageFlavor, java.awt.Image::class.java)?.let { storePicture(store, png(it)) }
        if (document == null && html == null && text == null && picture == null) null
        else ClipboardContent(text.orEmpty(), html, document, picture)
    }

    /** What was copied on a web page or in Word, with the pictures that came along in it kept as our own. */
    suspend fun fromPage(html: String): RichDocument {
        val read = HtmlDocument.read(html) { null }
        for ((sha, file) in read.media) check(store.addMedia(file.bytes) == sha)
        return read.document
    }

    /** For other programs, with the pictures inside, as they cannot look into our library. */
    private suspend fun toPage(document: String): String? = runCatching {
        val copied = DocumentCodec.decode(document)
        val pictures = copied.pictures().associate { it.sha256 to store.blob(MediaRef(it.sha256, it.extension, "IMAGE")) }
        HtmlDocument.write(copied) { sha -> pictures[sha]?.readBytes() }
    }.getOrNull()

    override suspend fun writeClipboard(content: ClipboardContent) = withContext(Dispatchers.IO) {
        val picture = content.image?.let { image -> store.blob(MediaRef(image.sha256, image.extension, "IMAGE"))?.let { runCatching { ImageIO.read(it) }.getOrNull() } }
        val html = content.document?.let { toPage(it) } ?: content.html
        runCatching { clipboard().setContents(Copied(content.copy(html = html), picture), null) }.onFailure { onProblem("The clipboard is busy. Try again.") }
        Unit
    }

    private class Copied(private val content: ClipboardContent, private val picture: BufferedImage?) : Transferable {
        private val forms: Map<DataFlavor, Any> = buildMap {
            content.document?.let { put(DOCUMENT, it) }
            content.html?.let { html -> put(DataFlavor.fragmentHtmlFlavor, html); put(DataFlavor.allHtmlFlavor, html) }
            picture?.let { put(DataFlavor.imageFlavor, it) }
            if (content.text.isNotEmpty() || picture == null) put(DataFlavor.stringFlavor, content.text)
        }
        override fun getTransferDataFlavors(): Array<DataFlavor> = forms.keys.toTypedArray()
        override fun isDataFlavorSupported(flavor: DataFlavor) = flavor in forms
        override fun getTransferData(flavor: DataFlavor): Any = forms[flavor] ?: throw UnsupportedFlavorException(flavor)
    }

    companion object {
        /** Our own blocks, so that nothing is lost between two documents. */
        val DOCUMENT = DataFlavor("application/x-fucknotes-document; class=java.lang.String", "Fucknotes document")
        private const val ARRIVAL_MS = 60_000L
    }
}

/** Keeps a picture's bytes, turned into PNG first when only this computer can read them. Null when they are no picture. */
internal suspend fun storePicture(store: FileLocalStore, source: ByteArray): DocumentCommand.InsertImage? {
    var bytes = source
    if (extensionOf(bytes) == null) bytes = runCatching { ImageIO.read(source.inputStream()) }.getOrNull()?.let(::png) ?: return null
    val size = AtomicReference<Pair<Int, Int>>()
    runCatching { Image.makeFromEncoded(bytes).use { size.set(it.width to it.height) } }
    val (width, height) = size.get() ?: return null
    return DocumentCommand.InsertImage(store.addMedia(bytes), checkNotNull(extensionOf(bytes)), width, height)
}

/** By what the file is, not by what it is called. Only kinds that Android draws as well. */
internal fun extensionOf(b: ByteArray): String? {
    fun has(at: Int, text: String) = b.size >= at + text.length && text.indices.all { b[at + it] == text[it].code.toByte() }
    return when {
        b.size > 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() -> "jpg"
        has(1, "PNG") -> "png"
        has(0, "GIF8") -> "gif"
        has(0, "RIFF") && has(8, "WEBP") -> "webp"
        else -> null
    }
}

private fun png(image: java.awt.Image): ByteArray {
    val picture = image as? BufferedImage ?: BufferedImage(image.getWidth(null).coerceAtLeast(1), image.getHeight(null).coerceAtLeast(1), BufferedImage.TYPE_INT_ARGB)
        .also { copy -> copy.createGraphics().run { drawImage(image, 0, 0, null); dispose() } }
    return ByteArrayOutputStream().also { ImageIO.write(picture, "png", it) }.toByteArray()
}

/** A photo from a phone is far larger than any page shows it. */
internal fun scaled(image: Image, maxPixels: Int): ImageBitmap {
    val scale = maxPixels / maxOf(image.width, image.height).toFloat()
    if (scale >= 1f) return image.toComposeImageBitmap()
    val width = (image.width * scale).roundToInt().coerceAtLeast(1)
    val height = (image.height * scale).roundToInt().coerceAtLeast(1)
    return Surface.makeRasterN32Premul(width, height).use { surface ->
        surface.canvas.drawImageRect(image, Rect.makeWH(image.width.toFloat(), image.height.toFloat()), Rect.makeWH(width.toFloat(), height.toFloat()), SamplingMode.MITCHELL, null, true)
        surface.makeImageSnapshot().use { it.toComposeImageBitmap() }
    }
}
