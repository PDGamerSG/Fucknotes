package com.example.fucknotes.desktop.files

import com.example.fucknotes.desktop.library.Library
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException
import org.apache.pdfbox.rendering.ImageType
import org.apache.pdfbox.rendering.PDFRenderer
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Path
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

/** A page of a PDF as a picture, in the size and quality the tablet makes of it too. */
internal class PdfPagePicture(val index: Int, val bytes: ByteArray, val extension: String, val width: Float, val height: Float)

/** Reads a PDF page by page. [onPage] gets each picture as it is ready; returns the page format of the notebook. */
internal inline fun readPdf(path: Path, onCount: (Int) -> Unit, onPage: (PdfPagePicture) -> Unit): String {
    val document = try { Loader.loadPDF(path.toFile()) } catch (_: InvalidPasswordException) { throw IOException("This PDF is protected with a password.") }
    document.use { pdf ->
        if (pdf.numberOfPages !in 1..Library.MAX_PAGES) throw IOException("Choose a PDF with 1 to ${Library.MAX_PAGES} pages.")
        onCount(pdf.numberOfPages)
        val renderer = PDFRenderer(pdf).apply { isSubsamplingAllowed = true }
        var format = ""
        for (index in 0 until pdf.numberOfPages) {
            val page = pdf.getPage(index)
            val turned = page.rotation % 180 != 0
            val width = if (turned) page.cropBox.height else page.cropBox.width
            val height = if (turned) page.cropBox.width else page.cropBox.height
            if (index == 0) format = pdfFormat(width, height)
            val scale = minOf(3f, MAX_EDGE / maxOf(width, height))
            val picture = renderer.renderImage(index, scale, ImageType.RGB)
            // Small documents keep exact colours at little cost; large books would grow too big.
            val lossless = picture.width.toLong() * picture.height * pdf.numberOfPages <= 12_000_000L
            onPage(PdfPagePicture(index, encode(picture, lossless), if (lossless) "png" else "jpg", width, height))
        }
        return format
    }
}

@PublishedApi internal const val MAX_EDGE = 2048f

/** The first page decides the size of all, as on the tablet. */
@PublishedApi internal fun pdfFormat(width: Float, height: Float): String {
    val scale = minOf(1f, 2000f / maxOf(width, height))
    return "PDF_${(width * scale).coerceAtLeast(72f)}_${(height * scale).coerceAtLeast(72f)}"
}

@PublishedApi internal fun encode(picture: BufferedImage, lossless: Boolean): ByteArray {
    val out = ByteArrayOutputStream()
    if (lossless) { ImageIO.write(picture, "png", out); return out.toByteArray() }
    val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
    ImageIO.createImageOutputStream(out).use { stream ->
        writer.output = stream
        writer.write(null, IIOImage(picture, null, null), writer.defaultWriteParam.apply { compressionMode = ImageWriteParam.MODE_EXPLICIT; compressionQuality = 0.94f })
    }
    writer.dispose()
    return out.toByteArray()
}
