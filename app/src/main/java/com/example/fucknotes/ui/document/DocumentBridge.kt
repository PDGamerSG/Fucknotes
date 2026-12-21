package com.example.fucknotes.ui.document

import android.content.Context
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontVariation
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.ui.DocumentFonts
import com.example.fucknotes.document.ui.DocumentHost
import com.example.fucknotes.document.ui.DocumentPages
import com.example.fucknotes.document.ui.fonts.BundledFonts
import com.example.fucknotes.media.DocumentType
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

    // One for the whole app: it remembers the font files it has opened.
    @Volatile private var fonts: DocumentFonts? = null

    fun fonts(context: Context): DocumentFonts = fonts ?: synchronized(this) {
        fonts ?: context.applicationContext.assets.let { assets ->
            BundledFonts(load = { path, weight, style -> Font(path, assets, weight, style, FontVariation.Settings(weight, style)) })
        }.also { fonts = it }
    }

    suspend fun layOut(context: Context, document: RichDocument, host: DocumentHost): DocumentPages = missing()

    fun read(kind: DocumentType.Kind, input: InputStream): Imported = missing()

    fun readHtml(html: String): Imported = missing()

    suspend fun writeWord(document: RichDocument, title: String, target: File, picture: suspend (String) -> File?): Unit = missing()

    suspend fun html(document: RichDocument, title: String, picture: suspend (String) -> File?): String = missing()

    suspend fun markdown(document: RichDocument, picture: suspend (String) -> File?): String = missing()

    private fun missing(): Nothing = error("Documents are not built into this version")
}
