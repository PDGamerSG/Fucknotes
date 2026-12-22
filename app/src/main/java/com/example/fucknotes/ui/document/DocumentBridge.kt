package com.example.fucknotes.ui.document

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.ui.text.Paragraph
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import com.example.fucknotes.data.document.documentOfWords
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.formats.Docx
import com.example.fucknotes.document.formats.HtmlDocument
import com.example.fucknotes.document.formats.ImportedDocument
import com.example.fucknotes.document.formats.MarkdownDocument
import com.example.fucknotes.document.pictures
import com.example.fucknotes.document.ui.DocumentFonts
import com.example.fucknotes.document.ui.DocumentHost
import com.example.fucknotes.document.ui.DocumentPages
import com.example.fucknotes.document.ui.fonts.BundledFonts
import com.example.fucknotes.document.ui.layOutPages
import com.example.fucknotes.media.DocumentType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream

/**
 * Where the app calls the shared layout and the file formats, all in one place: the rest of the
 * app knows documents only by what these functions take and give.
 */
internal object DocumentBridge {
    /** A picture that came with a file, by its bytes. */
    class Picture(val extension: String, val bytes: ByteArray)

    class Imported(val document: RichDocument, val pictures: Collection<Picture>, val title: String?, val warnings: List<String>)

    // One of each for the whole app: both remember the font files they have opened.
    @Volatile private var fonts: DocumentFonts? = null
    @Volatile private var resolver: FontFamily.Resolver? = null

    fun fonts(context: Context): DocumentFonts = fonts ?: synchronized(this) {
        fonts ?: context.applicationContext.assets.let { assets ->
            BundledFonts(load = { path, weight, style -> Font(path, assets, weight, style, FontVariation.Settings(weight, style)) })
        }.also { fonts = it }
    }

    private fun resolver(context: Context): FontFamily.Resolver = resolver ?: synchronized(this) {
        resolver ?: createFontFamilyResolver(context.applicationContext).also { resolver = it }
    }

    suspend fun layOut(context: Context, document: RichDocument, host: DocumentHost): DocumentPages {
        val resolver = resolver(context)
        // The first text ever measured makes a piece of Compose state shared by all text. Made on the
        // layout's thread, it would be unreadable to a screen being composed at that moment.
        withContext(Dispatchers.Main) {
            Paragraph(" ", TextStyle(), Constraints(), Density(1f), resolver)
        }
        return layOutPages(document, host, resolver)
    }

    fun read(kind: DocumentType.Kind, input: InputStream): Imported = when (kind) {
        DocumentType.Kind.DOCX -> Docx.read(input)
        DocumentType.Kind.HTML -> HtmlDocument.read(input.readBytes().decodeToString())
        DocumentType.Kind.MARKDOWN -> MarkdownDocument.read(input.readBytes().decodeToString())
        DocumentType.Kind.TEXT -> return Imported(documentOfWords(input.readBytes().decodeToString()), emptyList(), null, emptyList())
        else -> error("This kind of file cannot become a document")
    }.ours()

    private fun ImportedDocument.ours() = Imported(document, media.values.map { Picture(it.extension, it.bytes) }, title, warnings)

    suspend fun writeWord(document: RichDocument, title: String, target: File, pages: Map<String, Int>, picture: suspend (String) -> File?) {
        val files = document.files(picture)
        target.outputStream().buffered().use { out ->
            Docx.write(document, title, author = "", media = { sha -> files[sha]?.let(::wordCanShow) }, out = out, pages = pages)
        }
    }

    suspend fun html(document: RichDocument, picture: suspend (String) -> File?): String {
        val files = document.files(picture)
        return HtmlDocument.write(document) { sha -> files[sha]?.readBytes() }
    }

    /** One file, so the pictures travel inside the text. */
    suspend fun markdown(document: RichDocument, picture: suspend (String) -> File?): String {
        val files = document.files(picture)
        return MarkdownDocument.write(document) { block ->
            val bytes = files[block.sha256]?.readBytes() ?: return@write ""
            "data:image/${if (block.extension == "jpg") "jpeg" else block.extension};base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
        }
    }

    private suspend fun RichDocument.files(picture: suspend (String) -> File?): Map<String, File?> =
        pictures().associate { it.sha256 to picture(it.sha256) }

    /** Older versions of Word leave a WebP picture blank. */
    private fun wordCanShow(file: File): ByteArray {
        if (!file.extension.equals("webp", ignoreCase = true)) return file.readBytes()
        val bitmap = BitmapFactory.decodeFile(file.path) ?: return file.readBytes()
        return try {
            ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        } finally { bitmap.recycle() }
    }
}
