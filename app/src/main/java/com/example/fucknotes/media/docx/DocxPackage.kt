package com.example.fucknotes.media.docx

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.fucknotes.media.pptx.PptxDeck
import com.example.fucknotes.media.pptx.XmlNode
import java.io.Closeable
import java.io.File
import java.util.zip.ZipFile

/** The parts of a `.docx` the page layout reads: body, styles, numbering, theme fonts and pictures. */
class DocxPackage(file: File) : Closeable {
    class Part(val path: String, val xml: XmlNode, val rels: Map<String, String>)

    /** One list level: how its marker is written and where its text sits. */
    class Level(val format: String, val text: String, val start: Int, val node: XmlNode)

    private val zip = ZipFile(file)
    private val images = HashMap<String, Bitmap?>()

    val document: Part = part("word/document.xml") ?: error("This file is not a Word document")
    val body: XmlNode = document.xml.child("w:body") ?: error("This Word document has no content")
    val footnotes: Part? = part("word/footnotes.xml")
    private val styles: Map<String, XmlNode>
    val defaultParagraphStyle: String?
    val defaultTableStyle: String?
    val defaultRun: XmlNode?
    val defaultParagraph: XmlNode?
    private val majorFont: String?
    private val minorFont: String?
    private val numbering = HashMap<Int, Pair<Int, Map<Int, Level>>>()

    init {
        val sheet = part("word/styles.xml")?.xml
        val all = sheet?.childrenNamed("w:style").orEmpty()
        styles = all.mapNotNull { node -> node.attr("w:styleId")?.let { it to node } }.toMap()
        fun default(type: String) = all.firstOrNull { it.attr("w:type") == type && it.attr("w:default") in TRUE }?.attr("w:styleId")
        defaultParagraphStyle = default("paragraph")
        defaultTableStyle = default("table")
        defaultRun = sheet?.child("w:docDefaults")?.path("w:rPrDefault", "w:rPr")
        defaultParagraph = sheet?.child("w:docDefaults")?.path("w:pPrDefault", "w:pPr")

        val fonts = part("word/theme/theme1.xml")?.xml?.descendants("a:fontScheme")?.firstOrNull()
        majorFont = fonts?.path("a:majorFont", "a:latin")?.attr("typeface")
        minorFont = fonts?.path("a:minorFont", "a:latin")?.attr("typeface")

        part("word/numbering.xml")?.xml?.let { root ->
            fun levels(node: XmlNode) = node.childrenNamed("w:lvl").associate { lvl ->
                (lvl.attr("w:ilvl")?.toIntOrNull() ?: 0) to Level(
                    lvl.child("w:numFmt")?.attr("w:val") ?: "decimal",
                    lvl.child("w:lvlText")?.attr("w:val").orEmpty(),
                    lvl.child("w:start")?.attr("w:val")?.toIntOrNull() ?: 1, lvl,
                )
            }
            val abstracts = root.childrenNamed("w:abstractNum").associate { it.attr("w:abstractNumId")?.toIntOrNull() to levels(it) }
            root.childrenNamed("w:num").forEach { num ->
                val id = num.attr("w:numId")?.toIntOrNull() ?: return@forEach
                val base = abstracts[num.child("w:abstractNumId")?.attr("w:val")?.toIntOrNull()] ?: return@forEach
                val merged = base.toMutableMap()
                var restarts = false
                num.childrenNamed("w:lvlOverride").forEach { over ->
                    val index = over.attr("w:ilvl")?.toIntOrNull() ?: return@forEach
                    levels(over)[index]?.let { merged[index] = it }
                    over.child("w:startOverride")?.attr("w:val")?.toIntOrNull()?.let { start ->
                        restarts = true
                        merged[index]?.let { merged[index] = Level(it.format, it.text, start, it.node) }
                    }
                }
                // Lists that share a definition keep counting together unless one says otherwise.
                val counter = if (restarts) -id - 1 else num.child("w:abstractNumId")?.attr("w:val")?.toIntOrNull() ?: id
                numbering[id] = counter to merged
            }
        }
    }

    fun list(numId: Int): Pair<Int, Map<Int, Level>>? = numbering[numId]

    /** A style and everything it is based on, the most general first. */
    fun styleChain(id: String?): List<XmlNode> {
        val chain = ArrayDeque<XmlNode>()
        var next = id
        while (next != null && chain.size < 20) {
            val style = styles[next] ?: break
            chain.addFirst(style)
            next = style.child("w:basedOn")?.attr("w:val")
        }
        return chain
    }

    fun themeFont(name: String): String? = if (name.startsWith("major")) majorFont else minorFont

    fun part(path: String): Part? {
        val xml = read(path) ?: return null
        val dir = path.substringBeforeLast('/', "")
        val rels = HashMap<String, String>()
        read("$dir/_rels/${path.substringAfterLast('/')}.rels")?.childrenNamed("Relationship")?.forEach { r ->
            if (r.attr("TargetMode") != "External") {
                rels[r.attr("Id") ?: return@forEach] = PptxDeck.resolve(dir, r.attr("Target") ?: return@forEach)
            }
        }
        return Part(path, xml, rels)
    }

    private fun read(path: String): XmlNode? {
        val entry = zip.getEntry(path) ?: return null
        require(entry.size in 0..MAX_XML) { "This Word document is too large to import" }
        return zip.getInputStream(entry).use { XmlNode.parse(it) }
    }

    /** The picture behind a relationship, decoded near the size it is printed at. */
    fun image(part: Part, relId: String?, widthPt: Float, heightPt: Float): Bitmap? {
        val path = part.rels[relId ?: return null] ?: return null
        val edge = (maxOf(widthPt, heightPt) * PIXELS_PER_POINT).toInt().coerceIn(64, 2048)
        return images.getOrPut("$path@$edge") {
            val entry = zip.getEntry(path)?.takeIf { it.size in 1..MAX_IMAGE } ?: return@getOrPut null
            val bytes = zip.getInputStream(entry).use { it.readBytes() }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= edge) sample *= 2
            runCatching {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            }.getOrNull()
        }
    }

    override fun close() {
        images.values.forEach { it?.recycle() }
        zip.close()
    }

    companion object {
        private const val MAX_XML = 48L * 1024 * 1024
        private const val MAX_IMAGE = 64L * 1024 * 1024
        private const val PIXELS_PER_POINT = 3f
        internal val TRUE = setOf("1", "true", "on")
    }
}
