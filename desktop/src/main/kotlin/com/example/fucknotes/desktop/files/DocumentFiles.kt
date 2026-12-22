package com.example.fucknotes.desktop.files

import androidx.compose.ui.geometry.Size
import com.example.fucknotes.desktop.rowsOf
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.ListItem
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.PageSetup
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.formats.Docx
import com.example.fucknotes.document.formats.HtmlDocument
import com.example.fucknotes.document.formats.ImportedDocument
import com.example.fucknotes.document.formats.MarkdownDocument
import com.example.fucknotes.sync.MediaRef
import com.example.fucknotes.sync.NoteDoc
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.nameWithoutExtension

/** Files that open as documents. */
internal val DOCUMENT_FILES = listOf("docx", "md", "markdown", "html", "htm", "txt")

internal fun readDocument(path: Path): ImportedDocument {
    // Pictures a page names are looked for beside it, and nowhere else on the disk.
    val beside = { source: String ->
        runCatching { path.toAbsolutePath().parent.resolve(java.net.URLDecoder.decode(source.removePrefix("./").replace("+", "%2B"), Charsets.UTF_8)).normalize() }.getOrNull()
            ?.takeIf { it.startsWith(path.toAbsolutePath().parent) && Files.isRegularFile(it) && Files.size(it) < 64L * 1024 * 1024 }?.let(Files::readAllBytes)
    }
    return when (path.extension.lowercase()) {
        "docx" -> Files.newInputStream(path).buffered().use(Docx::read)
        "md", "markdown" -> MarkdownDocument.read(text(path), beside)
        "html", "htm" -> HtmlDocument.read(text(path), beside)
        else -> ImportedDocument(RichDocument(blocks = text(path).trimEnd().lines().map { Paragraph(text = it) }), emptyMap(), path.nameWithoutExtension, emptyList())
    }
}

/** UTF-8 or UTF-16 if it is that, otherwise what Windows wrote before there was either. */
private fun text(path: Path): String {
    val bytes = Files.readAllBytes(path)
    val wide = bytes.size >= 2 && (bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() || bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte())
    val read = if (wide) String(bytes, Charsets.UTF_16)
    else runCatching { Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes)).toString() }
        .getOrElse { String(bytes, charset("windows-1252")) }
    return read.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
}

internal fun writeDocument(document: RichDocument, title: String, author: String, format: DocumentFormat, path: Path, pages: Map<String, Int> = emptyMap(), media: (String) -> ByteArray?) = when (format) {
    DocumentFormat.DOCX -> beside(path) { file -> Files.newOutputStream(file).buffered().use { Docx.write(document, title, author, { sha -> media(sha)?.let(::forWord) }, it, pages) } }
    DocumentFormat.HTML -> beside(path) { Files.writeString(it, HtmlDocument.write(document, media)) }
    DocumentFormat.MARKDOWN -> {
        val folder = path.resolveSibling("${path.nameWithoutExtension} pictures")
        val text = MarkdownDocument.write(document) { image: ImageBlock ->
            val name = "${image.sha256.take(12)}.${image.extension}"
            media(image.sha256)?.let { Files.createDirectories(folder); Files.write(folder.resolve(name), it) }
            "${folder.fileName}/$name".replace(" ", "%20")
        }
        beside(path) { Files.writeString(it, text) }
    }
}

internal enum class DocumentFormat { DOCX, HTML, MARKDOWN }

/** Written next to its place first: a failure halfway must not cost the file that was there. */
internal inline fun beside(path: Path, write: (Path) -> Unit) {
    val temp = Files.createTempFile(path.toAbsolutePath().parent, ".fucknotes-", ".tmp")
    try {
        write(temp)
        Files.move(temp, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    } finally { Files.deleteIfExists(temp) }
}

/** Word knows no WebP. */
private fun forWord(bytes: ByteArray): ByteArray {
    val webp = bytes.size > 12 && String(bytes, 0, 4, Charsets.ISO_8859_1) == "RIFF" && String(bytes, 8, 4, Charsets.ISO_8859_1) == "WEBP"
    if (!webp) return bytes
    return Image.makeFromEncoded(bytes).use { it.encodeToData(EncodedImageFormat.PNG)?.bytes } ?: bytes
}

/** A typed note or a checklist as a document, with the pictures attached to it at its end. [sizeOf] gives a picture's pixels, or null for one that is not here. */
internal suspend fun asDocument(note: NoteDoc, sizeOf: suspend (MediaRef) -> Size?): RichDocument {
    val setup = PageSetup()
    val text = if (note.type == "CHECKLIST") rowsOf(note.checklistJson).map { row ->
        Paragraph(text = row.text, format = ParagraphFormat(list = ListItem(ListKind.CHECK, listId = note.uid, checked = row.checked)))
    } else note.body.lines().map { Paragraph(text = it) }
    val pictures = note.media.filter { it.type == "IMAGE" }.distinctBy { it.sha256 }.mapNotNull { ref ->
        val size = sizeOf(ref) ?: return@mapNotNull null
        val fit = minOf(0.75f, setup.contentWidth / size.width, 560f / size.height)
        ImageBlock(sha256 = ref.sha256, extension = ref.extension, width = size.width * fit, height = size.height * fit)
    }
    return RichDocument(setup = setup, blocks = (text + pictures).ifEmpty { listOf(Paragraph()) })
}
