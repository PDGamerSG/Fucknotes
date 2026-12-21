package com.example.fucknotes.document.formats.docx

import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.ImageWrap
import com.example.fucknotes.document.formats.StoredPicture
import com.example.fucknotes.document.formats.XmlNode
import com.example.fucknotes.document.formats.hundredths

/** What one drawing holds, as far as a document can show it. */
internal sealed interface Drawn {
    class Picture(val image: ImageBlock, val floating: Boolean) : Drawn
    /** The text of a box: an element with paragraphs in it. */
    class Text(val content: XmlNode) : Drawn
    class Lettering(val text: String) : Drawn
    class Rule(val color: Int) : Drawn
}

/** Reads DrawingML, and the older VML that Word still writes for some things. */
internal class DocxDrawings(private val context: DocxContext, private val part: DocxPart) {
    fun read(node: XmlNode): List<Drawn> = if (node.name == "w:drawing") {
        node.children.filter { it.name == "wp:inline" || it.name == "wp:anchor" }.flatMap(::drawing)
    } else {
        node.children.flatMap(::vml).also {
            if (node.name == "w:object" && it.isEmpty()) context.notes.warn("An embedded object from another program was left out.")
        }
    }

    // DrawingML

    private class Frame(val width: Float, val height: Float, val alt: String, val wrap: ImageWrap, val floating: Boolean)

    private fun drawing(holder: XmlNode): List<Drawn> {
        val extent = holder.child("wp:extent")
        val about = holder.child("wp:docPr")
        val floating = holder.name == "wp:anchor"
        val width = emu(extent?.attr("cx"))
        val frame = Frame(width, emu(extent?.attr("cy")), about?.attr("descr").orEmpty().ifBlank { "" }, if (floating) wrap(holder, width) else ImageWrap.BLOCK, floating)
        val data = holder.path("a:graphic", "a:graphicData") ?: return emptyList()
        return data.children.flatMap { graphic(it, frame, 1f, 1f) }
    }

    /** Which side the text flows on. Pictures over, under or between the text stand on their own line. */
    private fun wrap(anchor: XmlNode, width: Float): ImageWrap {
        if (anchor.children.none { it.name == "wp:wrapSquare" || it.name == "wp:wrapTight" || it.name == "wp:wrapThrough" }) return ImageWrap.BLOCK
        val position = anchor.child("wp:positionH")
        return when (position?.child("wp:align")?.text?.trim()) {
            "right", "outside" -> ImageWrap.SQUARE_END
            "left", "inside" -> ImageWrap.SQUARE_START
            "center" -> ImageWrap.BLOCK
            else -> {
                val middle = emu(position?.child("wp:posOffset")?.text?.trim()) + width / 2
                if (middle > context.contentWidth / 2) ImageWrap.SQUARE_END else ImageWrap.SQUARE_START
            }
        }
    }

    private fun graphic(node: XmlNode, frame: Frame, scaleX: Float, scaleY: Float): List<Drawn> = when (node.name) {
        "pic:pic" -> listOfNotNull(picture(node, frame, scaleX, scaleY))
        "wps:wsp" -> {
            val text = node.path("wps:txbx", "w:txbxContent")
            if (text != null) {
                context.notes.warn("Text boxes were placed in the text.")
                listOf(Drawn.Text(text))
            } else {
                if (node.path("wps:spPr", "a:blipFill") == null) context.notes.warn("Drawn shapes were left out.")
                listOfNotNull(node.path("wps:spPr", "a:blipFill")?.let { blip(it, node.child("wps:spPr"), frame, scaleX, scaleY, frame.alt) })
            }
        }
        "wpg:wgp", "wpg:grpSp", "wpc:wpc" -> {
            val shape = node.path("wpg:grpSpPr", "a:xfrm")
            val inner = shape?.child("a:chExt")
            val outer = shape?.child("a:ext")
            val sx = scaleX * ratio(emu(outer?.attr("cx")), emu(inner?.attr("cx")))
            val sy = scaleY * ratio(emu(outer?.attr("cy")), emu(inner?.attr("cy")))
            node.children.flatMap { graphic(it, frame, sx, sy) }
        }
        "c:chart" -> { context.notes.warn("A chart was left out."); emptyList() }
        "dgm:relIds" -> { context.notes.warn("A SmartArt diagram was left out."); emptyList() }
        else -> emptyList()
    }

    private fun ratio(a: Float, b: Float) = if (a > 0f && b > 0f) a / b else 1f

    private fun picture(pic: XmlNode, frame: Frame, scaleX: Float, scaleY: Float): Drawn.Picture? {
        val fill = pic.child("pic:blipFill") ?: return null
        val alt = frame.alt.ifEmpty { pic.path("pic:nvPicPr", "pic:cNvPr")?.attr("descr").orEmpty() }
        return blip(fill, pic.child("pic:spPr"), frame, scaleX, scaleY, alt)
    }

    private fun blip(fill: XmlNode, shape: XmlNode?, frame: Frame, scaleX: Float, scaleY: Float, alt: String): Drawn.Picture? {
        val blip = fill.child("a:blip")
        val stored = stored(blip?.attr("r:embed") ?: blip?.attr("r:link"), alt) ?: return null
        val transform = shape?.child("a:xfrm")
        val width = emu(transform?.path("a:ext")?.attr("cx")).takeIf { it > 0f }?.times(scaleX) ?: frame.width
        val height = emu(transform?.path("a:ext")?.attr("cy")).takeIf { it > 0f }?.times(scaleY) ?: frame.height
        val natural = stored.info.shownSize(context.contentWidth)
        val crop = fill.child("a:srcRect")
        fun side(name: String) = ((crop?.attr(name)?.removeSuffix("%")?.toFloatOrNull() ?: 0f) / 100_000f).coerceIn(0f, 0.99f)
        val line = shape?.child("a:ln")?.takeIf { it.child("a:noFill") == null }
        val lineColor = line?.child("a:solidFill")?.let(context.theme::drawingColor)
        val shownWidth = if (width > 0f) width else natural.first
        val shownHeight = if (height > 0f) height else natural.second
        val image = ImageBlock(
            sha256 = stored.sha256, extension = stored.info.extension,
            width = hundredths(shownWidth), height = hundredths(shownHeight), wrap = frame.wrap,
            rotation = (transform?.attr("rot")?.toFloatOrNull() ?: 0f).let { hundredths(Math.floorMod(it.toInt(), 360 * 60_000) / 60_000f) },
            cropLeft = side("l"), cropTop = side("t"), cropRight = 1f - side("r"), cropBottom = 1f - side("b"),
            cornerRadius = corner(shape, minOf(shownWidth, shownHeight)),
            borderColor = lineColor ?: 0, borderWidth = if (lineColor == null) 0f else emu(line.attr("w") ?: "9525"),
            alt = alt,
        )
        return Drawn.Picture(if (image.cropLeft < image.cropRight && image.cropTop < image.cropBottom) image else image.copy(cropLeft = 0f, cropTop = 0f, cropRight = 1f, cropBottom = 1f), frame.floating)
    }

    private fun corner(shape: XmlNode?, side: Float): Float {
        val geometry = shape?.child("a:prstGeom") ?: return 0f
        return when (geometry.attr("prst")) {
            "roundRect" -> {
                val share = geometry.path("a:avLst", "a:gd")?.attr("fmla")?.removePrefix("val ")?.toFloatOrNull() ?: 16_667f
                hundredths(share.coerceIn(0f, 50_000f) / 100_000f * side)
            }
            "ellipse" -> hundredths(side / 2f)
            else -> 0f
        }
    }

    private fun stored(relId: String?, alt: String): StoredPicture? {
        val rel = part.rel(relId)
        val named = if (alt.isBlank()) "A picture" else "The picture \"${alt.take(80)}\""
        if (rel == null) {
            context.notes.warn("$named is missing from the file.")
            return null
        }
        if (rel.external) {
            context.notes.warn("$named is only linked, not in the file, and was left out.")
            return null
        }
        val bytes = context.zip.bytes(rel.target)
        val stored = bytes?.let(context.notes::picture)
        if (stored == null) {
            val kind = rel.target.substringAfterLast('.', "").uppercase()
            context.notes.warn(if (bytes == null) "$named is missing from the file." else "$named has a format this app cannot show ($kind) and was left out.")
        }
        return stored
    }

    // VML

    private fun vml(node: XmlNode): List<Drawn> = when (node.name) {
        "v:group" -> node.children.flatMap(::vml)
        "v:shape", "v:rect", "v:roundrect", "v:oval", "v:line", "v:polyline" -> {
            val text = node.path("v:textbox", "w:txbxContent")
            val picture = node.child("v:imagedata")
            val letters = node.child("v:textpath")?.attr("string")
            when {
                node.attr("o:hr").let { it == "t" || it == "true" } -> listOf(Drawn.Rule(parseHex(node.attr("fillcolor")) ?: RULE_COLOR))
                text != null -> { context.notes.warn("Text boxes were placed in the text."); listOf(Drawn.Text(text)) }
                picture != null -> listOfNotNull(vmlPicture(node, picture))
                !letters.isNullOrBlank() -> listOf(Drawn.Lettering(letters))
                else -> { context.notes.warn("Drawn shapes were left out."); emptyList() }
            }
        }
        else -> emptyList()
    }

    private fun vmlPicture(shape: XmlNode, data: XmlNode): Drawn.Picture? {
        val alt = shape.attr("alt").orEmpty()
        val stored = stored(data.attr("r:id") ?: data.attr("r:pict") ?: data.attr("o:relid"), alt) ?: return null
        val style = shape.attr("style").orEmpty().split(';').associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':', "").trim() }
        val natural = stored.info.shownSize(context.contentWidth)
        fun crop(name: String): Float {
            val value = data.attr(name) ?: return 0f
            // Either a fraction, or 65536ths with an f behind.
            return (if (value.endsWith("f")) value.dropLast(1).toFloatOrNull()?.div(65536f) else value.toFloatOrNull())?.coerceIn(0f, 0.49f) ?: 0f
        }
        val floating = style["position"] == "absolute"
        return Drawn.Picture(
            ImageBlock(
                sha256 = stored.sha256, extension = stored.info.extension,
                width = length(style["width"]) ?: natural.first, height = length(style["height"]) ?: natural.second,
                rotation = style["rotation"]?.toFloatOrNull()?.let { ((it % 360f) + 360f) % 360f } ?: 0f,
                cropLeft = crop("cropleft"), cropTop = crop("croptop"), cropRight = 1f - crop("cropright"), cropBottom = 1f - crop("cropbottom"),
                alt = alt,
            ),
            floating,
        )
    }

    private fun length(text: String?): Float? {
        val value = text ?: return null
        val points = twips(value) ?: if (value.endsWith("px")) value.dropLast(2).toFloatOrNull()?.times(0.75f) else null
        return points?.takeIf { it > 0f }?.let(::hundredths)
    }

    companion object {
        private val RULE_COLOR = 0xFFB8BDC7.toInt()

        /** English Metric Units: 12700 to the point. */
        fun emu(text: String?): Float = (text?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0).div(12700.0).toFloat().coerceIn(-20_000f, 20_000f).let(::hundredths)
    }
}
