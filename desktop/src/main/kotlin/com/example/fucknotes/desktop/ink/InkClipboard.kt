package com.example.fucknotes.desktop.ink

import com.example.fucknotes.desktop.desktopJson
import com.example.fucknotes.sync.MediaRef
import kotlinx.serialization.Serializable
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO

/** Ink and pictures on their way from one note to another, placed as they lay on their page. */
@Serializable
internal data class InkClip(val strokes: List<String>, val pictures: List<MediaRef>, val pageHeight: Float)

/** What the clipboard has for a page. */
internal sealed interface Pasted {
    class Ink(val clip: InkClip) : Pasted
    class Pictures(val files: List<ByteArray>) : Pasted
}

/**
 * The system's clipboard. Between notes the ink itself travels, so it stays ink; other apps get a
 * picture of it. Pictures and picture files copied elsewhere can be pasted onto a page.
 */
internal class InkClipboard(private val board: Clipboard = systemBoard) {
    fun put(clip: InkClip, picture: () -> BufferedImage?): Boolean = runCatching {
        board.setContents(Content(desktopJson.encodeToString(clip), lazy(picture)), null)
    }.isSuccess

    /** Reads the clipboard; another app may be holding it, in which case there is nothing. */
    fun take(): Pasted? = runCatching { board.getContents(null)?.let(::read) }.getOrNull()

    fun read(content: Transferable): Pasted? {
        if (content.isDataFlavorSupported(InkFlavor)) {
            val clip = runCatching { desktopJson.decodeFromString<InkClip>(content.getTransferData(InkFlavor) as String) }.getOrNull()
            if (clip != null) return Pasted.Ink(clip)
        }
        if (content.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
            val files = (content.getTransferData(DataFlavor.javaFileListFlavor) as List<*>).filterIsInstance<File>()
            pictures(files).takeIf { it.isNotEmpty() }?.let { return Pasted.Pictures(it) }
        }
        if (content.isDataFlavorSupported(DataFlavor.imageFlavor)) {
            val image = content.getTransferData(DataFlavor.imageFlavor) as? java.awt.Image ?: return null
            return Pasted.Pictures(listOf(png(image)))
        }
        return null
    }

    private class Content(private val ink: String, private val picture: Lazy<BufferedImage?>) : Transferable {
        override fun getTransferDataFlavors() = arrayOf(InkFlavor, DataFlavor.imageFlavor)
        override fun isDataFlavorSupported(flavor: DataFlavor) = flavor in transferDataFlavors
        override fun getTransferData(flavor: DataFlavor): Any = when (flavor) {
            InkFlavor -> ink
            DataFlavor.imageFlavor -> picture.value ?: throw UnsupportedFlavorException(flavor)
            else -> throw UnsupportedFlavorException(flavor)
        }
    }

    companion object {
        private val InkFlavor = DataFlavor("application/x-fucknotes-ink; class=java.lang.String", "Fucknotes ink")

        /** Without a screen, as in tests, there is no system clipboard; one of our own does the same. */
        private val systemBoard: Clipboard by lazy {
            if (GraphicsEnvironment.isHeadless()) Clipboard("ink") else Toolkit.getDefaultToolkit().systemClipboard
        }

        /** The bytes of those of [files] that are pictures. */
        fun pictures(files: List<File>): List<ByteArray> = files
            .filter { it.isFile && it.extension.lowercase() in PictureFiles.Extensions && it.length() < MOST_BYTES }
            .mapNotNull { runCatching { it.readBytes() }.getOrNull() }

        private const val MOST_BYTES = 100L * 1024 * 1024

        private fun png(image: java.awt.Image): ByteArray {
            val pixels = image as? BufferedImage ?: BufferedImage(image.getWidth(null), image.getHeight(null), BufferedImage.TYPE_INT_ARGB).also {
                val graphics = it.createGraphics()
                graphics.drawImage(image, 0, 0, null)
                graphics.dispose()
            }
            return ByteArrayOutputStream().also { ImageIO.write(pixels, "png", it) }.toByteArray()
        }
    }
}
