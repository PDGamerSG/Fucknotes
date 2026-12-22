package com.example.fucknotes.document.formats.docx

import com.example.fucknotes.document.formats.UnreadableFile
import com.example.fucknotes.document.formats.Xml
import com.example.fucknotes.document.formats.XmlNode
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipFile

/** One part of a Word file with the parts and addresses it refers to. */
internal class DocxPart(val path: String, val xml: XmlNode, private val rels: Map<String, Rel>) {
    class Rel(val type: String, val target: String, val external: Boolean)

    fun rel(id: String?): Rel? = rels[id]
    fun relOfType(name: String): Rel? = rels.values.firstOrNull { it.type == name && !it.external }
}

/**
 * The parts of a `.docx`. The file is untrusted: sizes are counted while unpacking (a zip's own
 * numbers can lie), and part names are only ever looked up in the zip, never on the disk.
 */
internal class DocxPackage private constructor(private val file: File) : Closeable {
    private val zip: ZipFile = try {
        ZipFile(file)
    } catch (e: IOException) {
        file.delete()
        throw UnreadableFile("This is not a Word document (.docx).", e)
    }
    private var unpacked = 0L
    /** Set when any part broke off before its end. */
    var damaged = false
        private set

    /** Part names compare without regard to case, as the standard asks. */
    private val names: Map<String, String>

    init {
        if (zip.size() > MAX_ENTRIES) { close(); throw UnreadableFile(TOO_LARGE) }
        names = buildMap { for (entry in zip.entries()) put(entry.name.replace('\\', '/').trimStart('/').lowercase(), entry.name) }
    }

    val main: DocxPart by lazy {
        val named = rels("")?.values?.firstOrNull { it.type == "officeDocument" && !it.external }?.target
        part(named ?: "word/document.xml") ?: part("word/document.xml") ?: throw UnreadableFile("This is not a Word document (.docx).")
    }

    private val parts = HashMap<String, DocxPart?>()

    fun part(path: String): DocxPart? = parts.getOrPut(path) { xml(path)?.let { DocxPart(path, it, rels(path).orEmpty()) } }

    /** A part the main document names by the kind of relationship. */
    fun related(kind: String): DocxPart? = main.relOfType(kind)?.let { part(it.target) }

    fun xml(path: String): XmlNode? = open(path, MAX_XML)?.use { input ->
        val result = Xml.parse(input)
        if (result.damaged) damaged = true
        result.root
    }

    /** Null when it is missing, broken or larger than [limit]. */
    fun bytes(path: String, limit: Long = MAX_PICTURE): ByteArray? = try {
        open(path, limit)?.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        }
    } catch (_: IOException) {
        null
    }

    private fun open(path: String, limit: Long): InputStream? {
        val entry = zip.getEntry(names[path.lowercase()] ?: return null) ?: return null
        return Counted(zip.getInputStream(entry), limit)
    }

    private inner class Counted(input: InputStream, private val limit: Long) : FilterInputStream(input) {
        private var read = 0L

        private fun count(n: Int): Int {
            if (n > 0) {
                read += n
                unpacked += n
                if (read > limit || unpacked > MAX_UNPACKED) throw UnreadableFile(TOO_LARGE)
            }
            return n
        }

        override fun read(): Int = super.read().also { if (it >= 0) count(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = count(super.read(b, off, len))
    }

    private fun rels(path: String): Map<String, DocxPart.Rel>? {
        val folder = path.substringBeforeLast('/', "")
        val sheet = if (path.isEmpty()) "_rels/.rels" else "${if (folder.isEmpty()) "" else "$folder/"}_rels/${path.substringAfterLast('/')}.rels"
        val xml = xml(sheet) ?: return null
        return buildMap {
            xml.each("rel:Relationship") { node ->
                val id = node.attr("Id") ?: return@each
                val target = node.attr("Target") ?: return@each
                val external = node.attr("TargetMode") == "External"
                put(id, DocxPart.Rel(node.attr("Type").orEmpty().substringAfterLast('/'), if (external) target else resolve(folder, target), external))
            }
        }
    }

    override fun close() {
        zip.close()
        file.delete()
    }

    companion object {
        private const val MAX_ENTRIES = 20_000
        private const val MAX_FILE = 300L * 1024 * 1024
        private const val MAX_XML = 64L * 1024 * 1024
        private const val MAX_PICTURE = 64L * 1024 * 1024
        private const val MAX_UNPACKED = 512L * 1024 * 1024
        private const val TOO_LARGE = "This document is too large to open."

        /** Through a temporary file: zips are read from their end, and it keeps large ones out of memory. */
        fun open(input: InputStream): DocxPackage {
            val file = File.createTempFile("document", ".docx")
            try {
                file.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        if (total == 0L && n >= 4 && buffer[0] == 0xD0.toByte() && buffer[1] == 0xCF.toByte()) {
                            throw UnreadableFile("This is an older Word file (.doc) or one with a password. Save it as .docx without a password first.")
                        }
                        total += n
                        if (total > MAX_FILE) throw UnreadableFile(TOO_LARGE)
                        out.write(buffer, 0, n)
                    }
                }
                return DocxPackage(file)
            } catch (e: Throwable) {
                file.delete()
                throw e
            }
        }

        /** A target as written in one part's relationships, as a path from the root of the zip. */
        fun resolve(folder: String, target: String): String {
            val path = if (target.startsWith("/")) target else "$folder/$target"
            val out = ArrayList<String>()
            for (step in path.split('/')) {
                when (step) {
                    "", "." -> Unit
                    ".." -> if (out.isNotEmpty()) out.removeAt(out.lastIndex)
                    else -> out += step
                }
            }
            return out.joinToString("/")
        }
    }
}
