package com.example.fucknotes.desktop.files

import androidx.compose.ui.graphics.drawscope.DrawScope
import com.example.fucknotes.desktop.digest
import com.example.fucknotes.document.ui.PageLink
import org.apache.fontbox.ttf.TTFParser
import org.apache.pdfbox.io.RandomAccessReadBuffer
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDFont
import org.apache.pdfbox.pdmodel.font.PDType0Font
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import org.apache.pdfbox.pdmodel.interactive.annotation.PDBorderStyleDictionary
import org.apache.pdfbox.util.Matrix
import java.awt.geom.AffineTransform
import java.util.Base64
import java.util.Calendar
import javax.imageio.ImageIO

/** Makes a PDF out of pages drawn with Compose: shapes stay shapes, and words can be searched and copied. */
internal class PdfWriter(title: String, author: String = "") : AutoCloseable {
    val document = PDDocument()
    private val fonts = PdfFonts(document)
    private val pictures = HashMap<String, PDImageXObject>()
    private val opacities = HashMap<Pair<Float, Float>, PDExtendedGraphicsState>()

    init {
        document.documentInformation.apply {
            this.title = title
            if (author.isNotBlank()) this.author = author
            creator = "Fucknotes"
            creationDate = Calendar.getInstance()
        }
    }

    fun page(width: Float, height: Float, links: List<PageLink> = emptyList(), draw: DrawScope.() -> Unit) {
        // Readers stop at 200 inches; a canvas can be larger.
        val fit = minOf(1f, MAX_SIDE / maxOf(width, height))
        val page = PDPage(PDRectangle(width * fit, height * fit))
        document.addPage(page)
        PDPageContentStream(document, page).use { out ->
            // SVG counts down from the top, PDF up from the bottom.
            out.transform(Matrix(fit, 0f, 0f, -fit, 0f, height * fit))
            Painter(out).paint(svgOf(width, height, outlines = true, draw), svgOf(width, height, outlines = false, draw))
        }
        for (link in links) page.annotations.add(PDAnnotationLink().apply {
            rectangle = PDRectangle(link.left * fit, (height - link.bottom) * fit, (link.right - link.left) * fit, (link.bottom - link.top) * fit)
            action = PDActionURI().apply { uri = link.address }
            borderStyle = PDBorderStyleDictionary().apply { this.width = 0f }
        })
    }

    override fun close() = document.close()

    private inner class Painter(private val out: PDPageContentStream) {
        private lateinit var clips: Map<String, SvgNode>
        private lateinit var images: Map<String, SvgNode>
        /** The text each outline stands for; empty when the two drawings do not match one to one. */
        private var words = emptyMap<SvgNode, SvgNode>()

        fun paint(shapes: SvgNode, texts: SvgNode) {
            val all = shapes.all()
            clips = all.filter { it.name == "clipPath" }.associateBy { it["id"].orEmpty() }
            images = all.filter { it.name == "image" }.associateBy { it["id"].orEmpty() }
            val drawn = all.filter { it.name in DRAWN }
            val written = texts.all().filter { (it.name in DRAWN || it.name == "text") && !(it.name == "text" && it.text.isBlank()) }
            if (drawn.size == written.size) words = drawn.zip(written).filter { it.second.name == "text" }.toMap()
            shapes.children.forEach(::node)
            // Letters drawn as shapes get their words laid invisibly over them.
            for (text in written) if (text.name == "text" && (words.isEmpty() || !fonts.exact(text))) write(text, visible = false)
        }

        private fun node(node: SvgNode) {
            if (node.name == "defs" || node.name == "clipPath") return
            val clip = node["clip-path"]?.substringAfter('#')?.trimEnd(')')?.let(clips::get)
            out.saveGraphicsState()
            if (clip != null) {
                for (shape in clip.children) trace(shape)
                if (clip.children.isEmpty()) out.addRect(0f, 0f, 0f, 0f)
                if (clip.children.any { it["clip-rule"] == "evenodd" }) out.clipEvenOdd() else out.clip()
            }
            when (node.name) {
                "g", "svg" -> node.children.forEach(::node)
                "use", "image" -> image(node)
                else -> {
                    val text = words[node]
                    if (text != null && fonts.exact(text)) write(text, visible = true) else shape(node)
                }
            }
            out.restoreGraphicsState()
        }

        private fun shape(node: SvgNode) {
            val fill = if ("fill" in node.attributes) color(node["fill"]) else 0
            val stroke = color(node["stroke"])
            if (fill == null && stroke == null) return
            node["transform"]?.let { out.transform(Matrix(AffineTransform(matrix(it)))) }
            opacity(node["fill-opacity"], node["stroke-opacity"])
            fill?.let { out.setNonStrokingColor(java.awt.Color(it)) }
            if (stroke != null) {
                out.setStrokingColor(java.awt.Color(stroke))
                out.setLineWidth(node["stroke-width"]?.toFloatOrNull() ?: 1f)
                out.setLineCapStyle(when (node["stroke-linecap"]) { "round" -> 1; "square" -> 2; else -> 0 })
                out.setLineJoinStyle(when (node["stroke-linejoin"]) { "round" -> 1; "bevel" -> 2; else -> 0 })
                node["stroke-dasharray"]?.takeIf { it != "none" }?.let { out.setLineDashPattern(numbers(it), node["stroke-dashoffset"]?.toFloatOrNull() ?: 0f) }
            }
            if (!trace(node)) return
            val odd = node["fill-rule"] == "evenodd"
            when {
                fill != null && stroke != null -> if (odd) out.fillAndStrokeEvenOdd() else out.fillAndStroke()
                fill != null -> if (odd) out.fillEvenOdd() else out.fill()
                else -> out.stroke()
            }
        }

        private fun opacity(fill: String?, stroke: String? = null) {
            val alpha = (fill?.toFloatOrNull() ?: 1f) to (stroke?.toFloatOrNull() ?: 1f)
            if (alpha != 1f to 1f) out.setGraphicsStateParameters(opacities.getOrPut(alpha) {
                PDExtendedGraphicsState().apply { nonStrokingAlphaConstant = alpha.first; strokingAlphaConstant = alpha.second }
            })
        }

        /** Adds the outline of a shape to the path being built. False when there is none. */
        private fun trace(node: SvgNode): Boolean {
            fun n(name: String) = node[name]?.toFloatOrNull() ?: 0f
            when (node.name) {
                "rect" -> { out.addRect(n("x"), n("y"), n("width"), n("height")) }
                "line" -> { out.moveTo(n("x1"), n("y1")); out.lineTo(n("x2"), n("y2")) }
                "ellipse", "circle" -> {
                    val x = n("cx"); val y = n("cy")
                    val rx = if (node.name == "circle") n("r") else n("rx")
                    val ry = if (node.name == "circle") n("r") else n("ry")
                    val kx = rx * 0.5522848f; val ky = ry * 0.5522848f
                    out.moveTo(x + rx, y)
                    out.curveTo(x + rx, y + ky, x + kx, y + ry, x, y + ry)
                    out.curveTo(x - kx, y + ry, x - rx, y + ky, x - rx, y)
                    out.curveTo(x - rx, y - ky, x - kx, y - ry, x, y - ry)
                    out.curveTo(x + kx, y - ry, x + rx, y - ky, x + rx, y)
                    out.closePath()
                }
                "polygon", "polyline" -> {
                    val points = numbers(node["points"].orEmpty())
                    if (points.size < 4) return false
                    out.moveTo(points[0], points[1])
                    for (i in 2 until points.size - 1 step 2) out.lineTo(points[i], points[i + 1])
                    if (node.name == "polygon") out.closePath()
                }
                "path" -> return path(node["d"].orEmpty())
                else -> return false
            }
            return true
        }

        private fun path(data: String): Boolean {
            var x = 0f; var y = 0f; var startX = 0f; var startY = 0f
            var any = false
            var at = 0
            while (at < data.length) {
                val command = data[at++]
                if (!command.isLetter()) continue
                val end = (at until data.length).firstOrNull { data[it].isLetter() && data[it] != 'e' && data[it] != 'E' } ?: data.length
                val n = numbers(data.substring(at, end))
                at = end
                when (command) {
                    'M' -> for (i in 0 until n.size - 1 step 2) {
                        x = n[i]; y = n[i + 1]
                        if (i == 0) { out.moveTo(x, y); startX = x; startY = y } else out.lineTo(x, y)
                        any = true
                    }
                    'L' -> for (i in 0 until n.size - 1 step 2) { x = n[i]; y = n[i + 1]; out.lineTo(x, y) }
                    'H' -> for (value in n) { x = value; out.lineTo(x, y) }
                    'V' -> for (value in n) { y = value; out.lineTo(x, y) }
                    'C' -> for (i in 0 until n.size - 5 step 6) { out.curveTo(n[i], n[i + 1], n[i + 2], n[i + 3], n[i + 4], n[i + 5]); x = n[i + 4]; y = n[i + 5] }
                    // PDF knows cubic curves only.
                    'Q' -> for (i in 0 until n.size - 3 step 4) {
                        val cx = n[i]; val cy = n[i + 1]; val toX = n[i + 2]; val toY = n[i + 3]
                        out.curveTo(x + (cx - x) * 2 / 3, y + (cy - y) * 2 / 3, toX + (cx - toX) * 2 / 3, toY + (cy - toY) * 2 / 3, toX, toY)
                        x = toX; y = toY
                    }
                    'Z', 'z' -> { out.closePath(); x = startX; y = startY }
                }
            }
            return any
        }

        private fun image(node: SvgNode) {
            val image = if (node.name == "use") images[node["href"].orEmpty().removePrefix("#")] ?: return else node
            val data = image["href"].orEmpty().substringAfter("base64,", "")
            if (data.isEmpty()) return
            val picture = pictures.getOrPut(digest(data.toByteArray())) {
                val pixels = ImageIO.read(Base64.getMimeDecoder().decode(data).inputStream()) ?: return
                // A photo kept as PNG would make the file ten times the size.
                if (!pixels.colorModel.hasAlpha() || opaque(pixels)) {
                    val lossless = if (pixels.width.toLong() * pixels.height < 60_000) LosslessFactory.createFromImage(document, pixels) else null
                    lossless ?: JPEGFactory.createFromImage(document, withoutAlpha(pixels), 0.92f)
                } else LosslessFactory.createFromImage(document, pixels)
            }
            node["transform"]?.let { out.transform(Matrix(AffineTransform(matrix(it)))) }
            opacity(node["fill-opacity"] ?: node["opacity"])
            val width = image["width"]?.toFloatOrNull() ?: picture.width.toFloat()
            val height = image["height"]?.toFloatOrNull() ?: picture.height.toFloat()
            out.transform(Matrix(1f, 0f, 0f, -1f, node["x"]?.toFloatOrNull() ?: 0f, (node["y"]?.toFloatOrNull() ?: 0f) + height))
            out.drawImage(picture, 0f, 0f, width, height)
        }

        private fun write(text: SvgNode, visible: Boolean) {
            val size = text["font-size"]?.toFloatOrNull() ?: return
            val x = numbers(text["x"].orEmpty())
            val y = numbers(text["y"].orEmpty())
            val glyphs = text.text.codePoints().toArray()
            if (x.isEmpty() || y.isEmpty()) return
            val font = (if (visible) fonts.real(text) else fonts.hidden(text)) ?: return
            out.saveGraphicsState()
            text["transform"]?.let { out.transform(Matrix(AffineTransform(matrix(it)))) }
            if (visible) {
                opacity(text["fill-opacity"])
                out.setNonStrokingColor(java.awt.Color(if ("fill" in text.attributes) color(text["fill"]) ?: 0 else 0))
            }
            out.beginText()
            out.setFont(font, size)
            if (!visible) out.setRenderingMode(RenderingMode.NEITHER)
            out.setTextMatrix(Matrix(1f, 0f, 0f, -1f, x[0], y[0]))
            if (x.size != glyphs.size) runCatching { out.showText(fonts.writable(font, text.text)) }
            else {
                // Each letter exactly where the page has it, however wide this font makes it.
                val parts = ArrayList<Any>()
                var run = StringBuilder()
                var reached = 0f
                for ((i, code) in glyphs.withIndex()) {
                    val letter = fonts.writable(font, String(Character.toChars(code)))
                    if (letter.isEmpty()) continue
                    val off = (x[i] - x[0]) - reached
                    if (kotlin.math.abs(off) > size * 0.002f) {
                        if (run.isNotEmpty()) { parts += run.toString(); run = StringBuilder() }
                        parts += -off / size * 1000
                        reached += off
                    }
                    run.append(letter)
                    reached += font.getStringWidth(letter) / 1000 * size
                }
                if (run.isNotEmpty()) parts += run.toString()
                if (parts.any { it is String }) out.showTextWithPositioning(parts.toTypedArray())
            }
            out.endText()
            out.restoreGraphicsState()
        }
    }

    private companion object {
        const val MAX_SIDE = 14_000f
        val DRAWN = setOf("rect", "line", "ellipse", "circle", "polygon", "polyline", "path", "use")
    }
}

private fun SvgNode.all(): List<SvgNode> = buildList {
    fun visit(node: SvgNode) { add(node); node.children.forEach(::visit) }
    // What a clip is made of is not drawn.
    fun top(node: SvgNode) { for (child in node.children) if (child.name == "clipPath") add(child) else if (child.name == "g") { add(child); top(child) } else visit(child) }
    top(this@all)
}

private fun opaque(image: java.awt.image.BufferedImage): Boolean {
    val row = IntArray(image.width)
    for (y in 0 until image.height) { image.getRGB(0, y, image.width, 1, row, 0, image.width); if (row.any { it ushr 24 != 255 }) return false }
    return true
}

private fun withoutAlpha(image: java.awt.image.BufferedImage): java.awt.image.BufferedImage =
    java.awt.image.BufferedImage(image.width, image.height, java.awt.image.BufferedImage.TYPE_INT_RGB).also { it.createGraphics().run { drawImage(image, 0, 0, null); dispose() } }

/** The fonts of the app as PDF fonts, of which only the letters used go into the file. */
private class PdfFonts(private val document: PDDocument) {
    private val loaded = HashMap<String, PDFont?>()
    private val fallback by lazy { PDType1Font(Standard14Fonts.FontName.HELVETICA) }

    private fun load(path: String): PDFont? = loaded.getOrPut(path) {
        PdfFonts::class.java.getResourceAsStream(path)?.use {
            runCatching {
                // The page has decided on the shape of every letter. PDFBox would join some of them again,
                // and into shapes that no longer say which letters they are.
                val font = TTFParser().parse(RandomAccessReadBuffer(it)).apply { setEnableGsub(false) }
                PDType0Font.load(document, font, true)
            }.getOrNull()
        }
    }

    /** The very font the page was drawn with, if the app ships it and PDF can hold that cut of it. */
    fun real(text: SvgNode): PDFont? {
        val name = text["font-family"]?.split(',')?.first()?.trim('\'', '"', ' ')?.replace(" ", "") ?: return null
        val bold = (text["font-weight"]?.let { if (it == "bold") 700 else it.toIntOrNull() } ?: 400) >= 600
        val italic = text["font-style"].let { it == "italic" || it == "oblique" }
        val folder = "/fonts/${name.lowercase()}/$name"
        load("$folder-${if (bold && italic) "BoldItalic" else if (bold) "Bold" else if (italic) "Italic" else "Regular"}.ttf")?.let { return it }
        // Of a font with a weight axis, PDF can hold only the regular weight.
        return if (bold) null else load("$folder-Variable${if (italic) "Italic" else ""}.ttf")
    }

    /** Whether [text] can be written as text and look the same: a known font, and a script that needs no shaping. */
    fun exact(text: SvgNode): Boolean {
        val codes = text.text.codePoints().toArray()
        if (codes.any { it in 0x0300..0x036F || it in 0x0590..0x1DFF || it > 0xFFFF } || numbers(text["x"].orEmpty()).size != codes.size) return false
        val font = real(text) ?: return false
        return writable(font, text.text).length == text.text.length
    }

    /** A font that only has to know the letters, for words nobody sees. */
    fun hidden(text: SvgNode): PDFont? {
        val choices = sequence { yield(real(text)); yield(load("/fonts/carlito/Carlito-Regular.ttf")); yield(load("/fonts/notosansdevanagari/NotoSansDevanagari-Variable.ttf")); yield(fallback) }
        return choices.filterNotNull().maxByOrNull { writable(it, text.text).length }?.takeIf { writable(it, text.text).isNotBlank() }
    }

    fun writable(font: PDFont, text: String): String = buildString {
        for (code in text.codePoints()) { val letter = String(Character.toChars(code)); if (runCatching { font.encode(letter) }.isSuccess) append(letter) }
    }
}
