package com.example.fucknotes.desktop.files

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import org.jetbrains.skia.OutputWStream
import org.jetbrains.skia.Rect
import org.jetbrains.skia.svg.SVGCanvas
import java.io.ByteArrayOutputStream
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants
import javax.xml.stream.XMLStreamReader

// Skiko draws to no PDF, but it does draw to SVG, and what it writes there is a small and regular
// language. A page is drawn into it and read back as this tree, which PdfWriter turns into PDF.

/** An element as Skia wrote it. */
internal class SvgNode(val name: String, val attributes: Map<String, String>, val children: List<SvgNode>, val text: String) {
    operator fun get(name: String): String? = attributes[name]
}

/** Draws a page of [width] by [height] points. With [outlines] the letters come as shapes, otherwise as text with the place of each. */
internal fun svgOf(width: Float, height: Float, outlines: Boolean, draw: DrawScope.() -> Unit): SvgNode {
    val out = ByteArrayOutputStream()
    val stream = OutputWStream(out)
    val canvas = SVGCanvas.make(Rect.makeWH(width, height), stream, outlines, false)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, canvas.asComposeCanvas(), Size(width, height), draw)
    canvas.close()
    stream.close()
    val reader = XMLInputFactory.newDefaultFactory().apply {
        setProperty(XMLInputFactory.SUPPORT_DTD, false)
        setProperty(XMLInputFactory.IS_COALESCING, true)
    }.createXMLStreamReader(out.toByteArray().inputStream())
    while (reader.next() != XMLStreamConstants.START_ELEMENT) { /* the declaration */ }
    return node(reader)
}

private fun node(reader: XMLStreamReader): SvgNode {
    val name = reader.localName
    val attributes = (0 until reader.attributeCount).associate { reader.getAttributeLocalName(it) to reader.getAttributeValue(it) }
    val children = ArrayList<SvgNode>()
    val text = StringBuilder()
    while (true) when (reader.next()) {
        XMLStreamConstants.START_ELEMENT -> children += node(reader)
        XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA, XMLStreamConstants.SPACE -> text.append(reader.text)
        XMLStreamConstants.END_ELEMENT -> return SvgNode(name, attributes, children, text.toString())
    }
}

/** Numbers however they are separated. */
internal fun numbers(text: String): FloatArray {
    val found = ArrayList<Float>()
    var at = 0
    while (at < text.length) {
        if (text[at].let { it.isDigit() || it == '-' || it == '+' || it == '.' }) {
            val from = at++
            while (at < text.length && text[at].let { it.isDigit() || it == '.' || it == 'e' || it == 'E' || ((it == '-' || it == '+') && text[at - 1].lowercaseChar() == 'e') }) at++
            text.substring(from, at).toFloatOrNull()?.let(found::add)
        } else at++
    }
    return found.toFloatArray()
}

/** "matrix(…)", "translate(…)", "scale(…)", "rotate(…)" in a row, as one matrix a b c d e f. */
internal fun matrix(text: String?): FloatArray {
    var all = floatArrayOf(1f, 0f, 0f, 1f, 0f, 0f)
    if (text == null) return all
    for (part in Regex("(\\w+)\\(([^)]*)\\)").findAll(text)) {
        val n = numbers(part.groupValues[2])
        val next = when (part.groupValues[1]) {
            "matrix" -> n.takeIf { it.size == 6 } ?: continue
            "translate" -> floatArrayOf(1f, 0f, 0f, 1f, n.getOrElse(0) { 0f }, n.getOrElse(1) { 0f })
            "scale" -> floatArrayOf(n[0], 0f, 0f, n.getOrElse(1) { n[0] }, 0f, 0f)
            "rotate" -> Math.toRadians(n[0].toDouble()).let { a -> floatArrayOf(kotlin.math.cos(a).toFloat(), kotlin.math.sin(a).toFloat(), -kotlin.math.sin(a).toFloat(), kotlin.math.cos(a).toFloat(), 0f, 0f) }
            else -> continue
        }
        all = floatArrayOf(
            all[0] * next[0] + all[2] * next[1], all[1] * next[0] + all[3] * next[1],
            all[0] * next[2] + all[2] * next[3], all[1] * next[2] + all[3] * next[3],
            all[0] * next[4] + all[2] * next[5] + all[4], all[1] * next[4] + all[3] * next[5] + all[5],
        )
    }
    return all
}

private val names = mapOf(
    "black" to 0x000000, "silver" to 0xC0C0C0, "gray" to 0x808080, "white" to 0xFFFFFF, "maroon" to 0x800000, "red" to 0xFF0000,
    "purple" to 0x800080, "fuchsia" to 0xFF00FF, "green" to 0x008000, "lime" to 0x00FF00, "olive" to 0x808000, "yellow" to 0xFFFF00,
    "navy" to 0x000080, "blue" to 0x0000FF, "teal" to 0x008080, "aqua" to 0x00FFFF,
)

/** Null for "none". */
internal fun color(text: String?): Int? = when {
    text == null || text == "none" -> null
    text.startsWith("#") && text.length == 4 -> text.drop(1).map { "$it$it" }.joinToString("").toInt(16)
    text.startsWith("#") -> text.drop(1).take(6).toInt(16)
    else -> names[text] ?: 0
}
