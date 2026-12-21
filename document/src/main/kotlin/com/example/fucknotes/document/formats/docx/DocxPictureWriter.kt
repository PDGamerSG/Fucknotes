package com.example.fucknotes.document.formats.docx

import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.ImageWrap
import com.example.fucknotes.document.formats.PictureInfo
import com.example.fucknotes.document.formats.escape
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pictures go into the zip as the text mentions them, one at a time: a document may hold far more of
 * them than fit in memory together.
 */
internal class DocxPictureWriter(
    private val zip: ZipOutputStream, private val media: (String) -> ByteArray?,
    private val relations: DocxRelations, private val writing: DocxWriting,
) {
    /** Relationship of each picture written; null for those without bytes. */
    private val written = HashMap<String, String?>()

    /** The run with the picture, or null when its bytes are not at hand. */
    fun run(image: ImageBlock): String? {
        val relation = written.getOrPut(image.sha256) {
            val bytes = media(image.sha256) ?: return@getOrPut null
            // What the bytes are counts, not what the document calls them.
            val extension = PictureInfo.of(bytes)?.extension ?: return@getOrPut null
            val name = "media/image${written.size + 1}.$extension"
            zip.putNextEntry(ZipEntry("word/$name").apply { time = DocxWriter.ZIP_TIME })
            zip.write(bytes)
            zip.closeEntry()
            relations.add("image", name)
        } ?: return null
        val id = writing.nextId()
        val cx = emu(image.width.coerceAtLeast(1f))
        val cy = emu(image.height.coerceAtLeast(1f))
        // A turned picture sticks out of its frame; Word keeps that room free around it.
        val angle = Math.toRadians(image.rotation.toDouble())
        val wide = (abs(cx * cos(angle)) + abs(cy * sin(angle)) - cx).coerceAtLeast(0.0).toLong() / 2
        val high = (abs(cx * sin(angle)) + abs(cy * cos(angle)) - cy).coerceAtLeast(0.0).toLong() / 2
        val size = "<wp:extent cx=\"$cx\" cy=\"$cy\"/><wp:effectExtent l=\"$wide\" t=\"$high\" r=\"$wide\" b=\"$high\"/>"
        val about = "<wp:docPr id=\"$id\" name=\"Picture $id\" descr=\"${escape(image.alt)}\"/><wp:cNvGraphicFramePr><a:graphicFrameLocks noChangeAspect=\"1\"/></wp:cNvGraphicFramePr>"
        val graphic = "<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">${picture(image, relation, id, cx, cy)}</a:graphicData></a:graphic>"
        val drawing = if (image.wrap == ImageWrap.BLOCK) {
            "<wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\">$size$about$graphic</wp:inline>"
        } else {
            val side = if (image.wrap == ImageWrap.SQUARE_START) "left" else "right"
            "<wp:anchor distT=\"0\" distB=\"0\" distL=\"114300\" distR=\"114300\" simplePos=\"0\" relativeHeight=\"${251658240L + id}\" behindDoc=\"0\" locked=\"0\" layoutInCell=\"1\" allowOverlap=\"0\">" +
                "<wp:simplePos x=\"0\" y=\"0\"/><wp:positionH relativeFrom=\"column\"><wp:align>$side</wp:align></wp:positionH>" +
                "<wp:positionV relativeFrom=\"paragraph\"><wp:posOffset>0</wp:posOffset></wp:positionV>$size<wp:wrapSquare wrapText=\"bothSides\"/>$about$graphic</wp:anchor>"
        }
        return "<w:r><w:drawing>$drawing</w:drawing></w:r>"
    }

    private fun picture(image: ImageBlock, relation: String, id: Int, cx: Long, cy: Long): String = buildString {
        append("<pic:pic><pic:nvPicPr><pic:cNvPr id=\"$id\" name=\"Picture $id\" descr=\"${escape(image.alt)}\"/><pic:cNvPicPr/></pic:nvPicPr>")
        append("<pic:blipFill><a:blip r:embed=\"$relation\"/>")
        fun share(value: Float) = Math.round(value.coerceIn(0f, 1f) * 100_000f)
        val left = share(image.cropLeft); val top = share(image.cropTop)
        val right = share(1f - image.cropRight); val bottom = share(1f - image.cropBottom)
        if (left + top + right + bottom > 0) append("<a:srcRect l=\"$left\" t=\"$top\" r=\"$right\" b=\"$bottom\"/>")
        append("<a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr><a:xfrm")
        val turn = Math.round(((image.rotation % 360f) + 360f) % 360f * 60_000f)
        if (turn != 0) append(" rot=\"$turn\"")
        append("><a:off x=\"0\" y=\"0\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm>")
        val side = minOf(image.width, image.height)
        if (image.cornerRadius > 0f && side > 0f) {
            val share = Math.round((image.cornerRadius / side).coerceIn(0f, 0.5f) * 100_000f)
            append("<a:prstGeom prst=\"roundRect\"><a:avLst><a:gd name=\"adj\" fmla=\"val $share\"/></a:avLst></a:prstGeom>")
        } else {
            append("<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom>")
        }
        if (image.borderWidth > 0f && image.borderColor != 0) {
            append("<a:ln w=\"${emu(image.borderWidth)}\"><a:solidFill><a:srgbClr val=\"${hex(image.borderColor)}\"/></a:solidFill></a:ln>")
        }
        append("</pic:spPr></pic:pic>")
    }

    private fun emu(points: Float): Long = Math.round(points.toDouble() * 12700.0)
}
