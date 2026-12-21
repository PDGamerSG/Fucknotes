package com.example.fucknotes.document.formats

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.ext.DefaultHandler2
import java.io.IOException
import java.io.InputStream
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory

/**
 * One element. Names carry the prefix Word itself uses ("w:p"), whatever prefix or edition of the
 * standard the file has, so readers compare plain strings.
 */
internal class XmlNode(val name: String, private val attributes: Array<String>) {
    var children: MutableList<XmlNode> = NONE
        private set
    /** Only of elements without children: these formats have no mixed content. */
    var text: String = ""

    fun attr(name: String): String? {
        for (i in attributes.indices step 2) if (attributes[i] == name) return attributes[i + 1]
        return null
    }

    fun child(name: String): XmlNode? {
        for (i in children.indices) if (children[i].name == name) return children[i]
        return null
    }

    fun path(vararg names: String): XmlNode? = names.fold(this as XmlNode?) { node, name -> node?.child(name) }

    inline fun each(name: String, action: (XmlNode) -> Unit) {
        for (i in children.indices) if (children[i].name == name) action(children[i])
    }

    /** Everything below this element, in reading order. */
    fun descendants(): Sequence<XmlNode> = sequence {
        for (child in children) {
            yield(child)
            yieldAll(child.descendants())
        }
    }

    fun find(name: String): XmlNode? = descendants().firstOrNull { it.name == name }

    internal fun add(child: XmlNode) {
        if (children === NONE) children = ArrayList(4)
        children.add(child)
    }

    companion object {
        private val NONE: MutableList<XmlNode> = java.util.Collections.emptyList()
    }
}

/** The tree, and whether the file broke off before its end. */
internal class XmlResult(val root: XmlNode, val damaged: Boolean)

internal object Xml {
    const val DAMAGED = "This file is damaged and cannot be opened."
    private const val MAX_DEPTH = 256
    private const val MAX_NODES = 6_000_000

    private class Refused(message: String) : SAXException(message)

    /**
     * Reads what there is, even of a file cut short. Document types are refused outright: no Office
     * file has one, and they are the way in for outside entities and entity bombs.
     */
    fun parse(input: InputStream): XmlResult {
        val handler = Handler()
        val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = true }
        // Not every platform's parser knows these switches; the handler below refuses on its own.
        for ((feature, on) in FEATURES) runCatching { factory.setFeature(feature, on) }
        val damaged = try {
            val reader = factory.newSAXParser().xmlReader
            reader.contentHandler = handler
            reader.errorHandler = handler
            reader.entityResolver = handler
            runCatching { reader.setProperty("http://xml.org/sax/properties/lexical-handler", handler) }
            reader.parse(InputSource(input))
            false
        } catch (e: Refused) {
            throw UnreadableFile(e.message.orEmpty(), e)
        } catch (e: SAXException) {
            // With the switch above the parser itself refuses the document type, before any element.
            if (handler.root == null) throw UnreadableFile(DAMAGED, e)
            true
        } catch (e: UnreadableFile) {
            throw e
        } catch (e: IOException) {
            // Bytes that are not in the encoding the file claims, or packed data that breaks off.
            if (handler.root == null) throw UnreadableFile(DAMAGED, e)
            true
        }
        return XmlResult(handler.root ?: throw UnreadableFile(DAMAGED), damaged)
    }

    private val FEATURES = listOf(
        "http://apache.org/xml/features/disallow-doctype-decl" to true,
        "http://xml.org/sax/features/external-general-entities" to false,
        "http://xml.org/sax/features/external-parameter-entities" to false,
        "http://apache.org/xml/features/nonvalidating/load-external-dtd" to false,
    )

    private class Handler : DefaultHandler2() {
        var root: XmlNode? = null
        private val open = ArrayList<XmlNode>()
        private val characters = StringBuilder()
        private val names = HashMap<String, HashMap<String, String>>()
        private var nodes = 0

        override fun startDTD(name: String?, publicId: String?, systemId: String?) =
            throw Refused("This file has parts a document must not have, and was not opened.")

        override fun resolveEntity(name: String?, publicId: String?, baseURI: String?, systemId: String?) = InputSource(StringReader(""))
        override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader(""))
        override fun fatalError(e: org.xml.sax.SAXParseException) = throw e

        private fun name(uri: String, local: String): String = names.getOrPut(uri) { HashMap() }.getOrPut(local) {
            if (uri.isEmpty()) local else (PREFIXES[uri] ?: "?") + ":" + local
        }

        override fun startElement(uri: String, localName: String, qName: String, attrs: Attributes) {
            if (open.size >= MAX_DEPTH || ++nodes > MAX_NODES) throw Refused("This file is too complex to open.")
            characters.setLength(0)
            val attributes = Array(attrs.length * 2) { i ->
                if (i % 2 == 0) name(attrs.getURI(i / 2).orEmpty(), attrs.getLocalName(i / 2)) else attrs.getValue(i / 2)
            }
            val node = XmlNode(name(uri, localName), attributes)
            if (open.isEmpty()) { if (root == null) root = node } else open[open.lastIndex].add(node)
            open += node
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            characters.append(ch, start, length)
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            val node = open.removeAt(open.lastIndex)
            if (node.children.isEmpty() && characters.length > 0) node.text = characters.toString()
            characters.setLength(0)
        }
    }

    private const val OPEN = "http://schemas.openxmlformats.org/"
    private const val STRICT = "http://purl.oclc.org/ooxml/"
    private const val MICROSOFT = "http://schemas.microsoft.com/office/word/"

    private val PREFIXES: Map<String, String> = buildMap {
        fun both(path: String, strict: String, prefix: String) { put(OPEN + path, prefix); put(STRICT + strict, prefix) }
        both("wordprocessingml/2006/main", "wordprocessingml/main", "w")
        both("officeDocument/2006/relationships", "officeDocument/relationships", "r")
        both("officeDocument/2006/math", "officeDocument/math", "m")
        both("drawingml/2006/main", "drawingml/main", "a")
        both("drawingml/2006/picture", "drawingml/picture", "pic")
        both("drawingml/2006/wordprocessingDrawing", "drawingml/wordprocessingDrawing", "wp")
        both("drawingml/2006/chart", "drawingml/chart", "c")
        both("drawingml/2006/diagram", "drawingml/diagram", "dgm")
        // These two parts use one namespace for everything in them, so they go without a prefix.
        put(OPEN + "package/2006/relationships", "rel")
        put(OPEN + "package/2006/content-types", "ct")
        put(OPEN + "package/2006/metadata/core-properties", "cp")
        put(OPEN + "markup-compatibility/2006", "mc")
        put("http://purl.org/dc/elements/1.1/", "dc")
        put(MICROSOFT + "2010/wordml", "w14")
        put(MICROSOFT + "2012/wordml", "w15")
        put(MICROSOFT + "2010/wordprocessingShape", "wps")
        put(MICROSOFT + "2010/wordprocessingGroup", "wpg")
        put(MICROSOFT + "2010/wordprocessingCanvas", "wpc")
        put("urn:schemas-microsoft-com:vml", "v")
        put("urn:schemas-microsoft-com:office:office", "o")
        put("urn:schemas-microsoft-com:office:word", "w10")
    }
}

/** Text for an XML or HTML file, without the control characters neither may contain. */
internal fun StringBuilder.escaped(text: CharSequence): StringBuilder {
    var i = 0
    while (i < text.length) {
        val c = text[i]
        when {
            c == '&' -> append("&amp;")
            c == '<' -> append("&lt;")
            c == '>' -> append("&gt;")
            c == '"' -> append("&quot;")
            c == '\t' || c == '\n' || c == '\r' -> append("&#").append(c.code).append(';')
            c < ' ' || c == '\uFFFE' || c == '\uFFFF' -> Unit
            c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate() -> { append(c).append(text[i + 1]); i++ }
            // Half a character: no encoding can hold it.
            c.isSurrogate() -> append('\uFFFD')
            else -> append(c)
        }
        i++
    }
    return this
}

internal fun escape(text: CharSequence): String = StringBuilder(text.length + 16).escaped(text).toString()
