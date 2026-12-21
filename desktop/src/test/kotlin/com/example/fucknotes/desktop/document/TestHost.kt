package com.example.fucknotes.desktop.document

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import com.example.fucknotes.document.ui.ClipboardContent
import com.example.fucknotes.document.ui.DocumentCommand
import com.example.fucknotes.document.ui.DocumentFonts
import com.example.fucknotes.document.ui.DocumentHost
import java.awt.Color as AwtColor
import java.awt.GradientPaint
import java.awt.image.BufferedImage
import java.io.File
import org.junit.Test

/** An app around the document editor with nothing behind it: a clipboard in memory and drawn pictures. */
internal class TestHost(override val isMac: Boolean = true, override val title: String = "Tide study") : DocumentHost {
    var clipboard: ClipboardContent? = null
    val opened = ArrayList<String>()

    override suspend fun loadImage(sha256: String, extension: String, maxPixels: Int): ImageBitmap = landscape(sha256.hashCode()).toComposeImageBitmap()
    override fun pickImages(onPicked: (DocumentCommand.InsertImage) -> Unit) = onPicked(DocumentCommand.InsertImage("coast", "png", 1200, 800))
    override val takePhoto: ((onTaken: (DocumentCommand.InsertImage) -> Unit) -> Unit)? = null
    override fun openLink(address: String) { opened += address }
    override suspend fun readClipboard() = clipboard
    override suspend fun writeClipboard(content: ClipboardContent) { clipboard = content }
    override val fonts: DocumentFonts = FolderFonts
    override val author = "Test"

    private fun landscape(seed: Int): BufferedImage = BufferedImage(1200, 800, BufferedImage.TYPE_INT_ARGB).also { image ->
        val g = image.createGraphics()
        g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
        g.paint = GradientPaint(0f, 0f, AwtColor(0x9CC9E8), 0f, 800f, AwtColor(0xF6E3C5)); g.fillRect(0, 0, 1200, 800)
        g.color = AwtColor(0xF7F3D8); g.fillOval(820, 140, 130, 130)
        g.color = AwtColor(0x5E7F9B); g.fillPolygon(intArrayOf(0, 260, 520, 760, 1200, 1200, 0), intArrayOf(520, 260, 470, 310, 520, 800, 800), 7)
        g.color = AwtColor(0x2F6B66 + (seed and 0x1F)); g.fillRect(0, 560, 1200, 240)
        g.dispose()
    }
}

/**
 * The bundled fonts as files, from `document-ui/fonts` or from where `DOCUMENT_FONTS` says. Without them
 * the tests still run, with the system's fonts.
 */
internal object FolderFonts : DocumentFonts {
    private val folder = (System.getenv("DOCUMENT_FONTS")?.let(::File) ?: listOf("../document-ui/fonts/fonts", "document-ui/fonts/fonts").map(::File).firstOrNull { it.isDirectory })
    private val twins = mapOf("calibri" to "carlito", "arial" to "arimo", "timesnewroman" to "tinos", "couriernew" to "cousine", "cambria" to "caladea")
    private val known = HashMap<String, FontFamily>()
    override val families: List<String> = listOf("Carlito", "Tinos", "Arimo", "Cousine", "Caveat")

    override fun family(name: String): FontFamily = synchronized(known) {
        known.getOrPut(name) {
            val key = name.lowercase().filter { it.isLetterOrDigit() }.let { twins[it] ?: it }
            val files = folder?.resolve(key)?.listFiles { f -> f.extension == "ttf" }.orEmpty()
            if (files.isEmpty()) return@getOrPut if (key in setOf("tinos", "caladea")) FontFamily.Serif else if (key == "cousine") FontFamily.Monospace else FontFamily.SansSerif
            FontFamily(files.flatMap { file ->
                val style = if ("Italic" in file.name) FontStyle.Italic else FontStyle.Normal
                if ("Variable" in file.name) listOf(FontWeight.Normal, FontWeight.Bold).map { Font(file, it, style, FontVariation.Settings(it, style)) }
                else listOf(Font(file, if ("Bold" in file.name) FontWeight.Bold else FontWeight.Normal, style))
            })
        }
    }
}
