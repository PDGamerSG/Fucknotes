package com.example.fucknotes.export

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Puts files inside a PDF, and takes them out again.
 *
 * The parts are attached the way the PDF standard describes — as embedded files named in the
 * catalog's `/EmbeddedFiles` tree — by appending an incremental update: the original bytes are
 * untouched, a rewritten catalog and the new objects follow, then a second cross-reference table
 * whose trailer points back at the first. Every reader shows the pages as before; a reader with
 * an attachments panel also lists the parts. Only classic cross-reference tables are handled,
 * which is what Android's `PdfDocument` writes; anything else is declined so a document is never
 * damaged.
 *
 * Reading does not walk the structure. Each part's stream carries a `/FucknotesPart` key, and
 * that marker is what is searched for, so a file still reads after being copied anywhere, and
 * one rewritten by another tool simply yields nothing.
 */
object EditablePdf {
    const val PART_NOTE = "note.json"
    private const val MARKER = "/FucknotesPart"
    private val MARKER_BYTES = MARKER.toByteArray(Charsets.ISO_8859_1)

    // File-backed JPEGs are loaded only when their stream is written, one page at a time.
    class Part(val name: String, private val load: () -> ByteArray) {
        constructor(name: String, bytes: ByteArray) : this(name, { bytes })
        val bytes: ByteArray get() = load()
    }

    class UnsupportedPdfException(message: String) : IllegalStateException(message)

    fun embed(file: File, parts: List<Part>) {
        val length = file.length()
        val structure = Structure.of(file)
        try {
            java.io.FileOutputStream(file, true).buffered(65536).use { writeUpdate(structure, length, parts, it) }
        } catch (error: Throwable) {
            if (file.length() != length) java.io.RandomAccessFile(file, "rw").use { it.setLength(length) }
            throw error
        }
    }

    /** A JPEG to lie under a page; the place is in points from the page's top left. */
    class Underlay(
        val pixelWidth: Int, val pixelHeight: Int, val x: Float, val y: Float, val width: Float, val height: Float,
        val pageHeight: Float, val load: () -> ByteArray,
    )

    /** A place on a page that opens [address]; in points from the page's top left. */
    class Link(val left: Float, val top: Float, val right: Float, val bottom: Float, val pageHeight: Float, val address: String)

    /**
     * Makes places on the given pages (counted from zero) lead to a web address, which Android's own
     * writer has no way to do. The same rules as [underlay]: the page's drawing stays as it is, and
     * the file is untouched if it is not as expected.
     */
    fun link(file: File, pages: Map<Int, List<Link>>) = revise(file, pages.filterValues { it.isNotEmpty() }) { page, links, objects ->
        if ("/Annots" in page) throw UnsupportedPdfException("Page has annotations already")
        val numbers = links.map { link ->
            val box = String.format(java.util.Locale.ROOT, "%.2f %.2f %.2f %.2f", link.left, link.pageHeight - link.bottom, link.right, link.pageHeight - link.top)
            objects.add { "<< /Type /Annot /Subtype /Link /Rect [$box] /Border [0 0 0] /A << /S /URI /URI (${literal(link.address)}) >> >>".toByteArray(Charsets.ISO_8859_1) }
        }
        val close = page.lastIndexOf(">>")
        page.substring(0, close).trimEnd() + " /Annots [${numbers.joinToString(" ") { "$it 0 R" }}] >>"
    }

    /** An address as a PDF string: plain ASCII, with everything else as the percent codes a URL uses. */
    private fun literal(address: String): String = buildString {
        for (byte in address.toByteArray(Charsets.UTF_8)) when (val c = byte.toInt() and 0xFF) {
            '('.code, ')'.code, '\\'.code -> append('\\').append(c.toChar())
            in 33..126 -> append(c.toChar())
            else -> append(String.format(java.util.Locale.ROOT, "%%%02X", c))
        }
    }

    /** New objects of a revision: each gets its number at once and its bytes only when it is written. */
    private class NewObjects(var next: Int) {
        val all = ArrayList<Pair<Int, () -> ByteArray>>()
        fun add(body: () -> ByteArray): Int = next++.also { all += it to body }
    }

    /**
     * Puts a JPEG under each of the given pages (counted from zero) as it is, byte for byte.
     *
     * Android can only draw a decoded picture into a PDF, and then compresses every pixel of it
     * again, losslessly: slow, and several times the size. Here the page's own drawing is left
     * alone and the picture is placed beneath it. The table at the end is written out whole, so
     * [embed] can still add its parts afterwards. The file is untouched if it is not as expected.
     */
    fun underlay(file: File, pages: Map<Int, Underlay>) = revise(file, pages) { page, under, objects ->
        val image = objects.add {
            val jpeg = under.load()
            val out = ByteArrayOutputStream(jpeg.size + 256)
            out.write(("<< /Type /XObject /Subtype /Image /Width ${under.pixelWidth} /Height ${under.pixelHeight}" +
                " /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${jpeg.size} >>\nstream\n").toByteArray(Charsets.ISO_8859_1))
            out.write(jpeg)
            out.write("\nendstream".toByteArray(Charsets.ISO_8859_1))
            out.toByteArray()
        }
        val place = with(under) { String.format(java.util.Locale.ROOT, "q %.3f 0 0 %.3f %.3f %.3f cm /FnUnder Do Q\n", width, height, x, pageHeight - y - height) }
        val content = objects.add { "<< /Length ${place.length} >>\nstream\n${place}endstream".toByteArray(Charsets.ISO_8859_1) }
        val contents = Regex("""/Contents\s+(\d+\s+0\s+R|\[[^]]*])""").find(page) ?: throw UnsupportedPdfException("Page has no contents")
        val text = page.replaceRange(contents.range, "/Contents [$content 0 R ${contents.groupValues[1].trim('[', ']')}]")
        val resources = Regex("""/Resources\s*<<""").find(text) ?: throw UnsupportedPdfException("Page has no resources of its own")
        val open = resources.range.last - 1
        val close = matchDict(text.toByteArray(Charsets.ISO_8859_1), open) ?: throw UnsupportedPdfException("Bad resources")
        val pictures = Regex("""/XObject\s*<<""").find(text.substring(open, close))
        if (pictures != null) StringBuilder(text).insert(open + pictures.range.last + 1, "/FnUnder $image 0 R ").toString()
        else StringBuilder(text).insert(open + 2, "/XObject <</FnUnder $image 0 R>> ").toString()
    }

    /**
     * Appends a new version of some pages. [rewrite] gets a page's dictionary and what is asked for
     * it, and returns the new dictionary, with any object it needs added on the side.
     */
    private fun <T> revise(file: File, pages: Map<Int, T>, rewrite: (String, T, NewObjects) -> String) {
        if (pages.isEmpty()) return
        val length = file.length()
        val structure = Structure.of(file)
        val offsets = java.util.TreeMap(structure.offsets)
        val dicts = java.io.RandomAccessFile(file, "r").use { input ->
            fun dict(number: Int): String {
                val at = offsets[number] ?: throw UnsupportedPdfException("Object $number is missing")
                input.seek(at)
                val bytes = ByteArray(minOf(length - at, 256 * 1024L).toInt()).also { input.readFully(it) }
                val start = bytes.indexOf("<<".toByteArray(), 0)
                val end = matchDict(bytes, start) ?: throw UnsupportedPdfException("Object $number is not a dictionary")
                return String(bytes, start, end - start, Charsets.ISO_8859_1)
            }
            val leaves = ArrayList<Pair<Int, String>>()
            fun walk(number: Int, depth: Int) {
                if (depth > 32) throw UnsupportedPdfException("Page tree is too deep")
                val node = dict(number)
                val kids = Regex("""/Kids\s*\[(.*?)]""", RegexOption.DOT_MATCHES_ALL).find(node)
                if (kids == null) leaves += number to node
                else REFERENCE.findAll(kids.groupValues[1]).forEach { walk(it.groupValues[1].toInt(), depth + 1) }
            }
            val tree = Regex("""/Pages\s+(\d+)\s+0\s+R""").find(structure.catalogDict) ?: throw UnsupportedPdfException("No page tree")
            walk(tree.groupValues[1].toInt(), 0)
            leaves
        }
        require(pages.keys.all { it in dicts.indices }) { "No such page" }
        // Every page is worked out before a byte is written.
        val objects = NewObjects(structure.size)
        val rewritten = pages.toSortedMap().map { (index, wanted) ->
            val before = objects.all.size
            val dict = rewrite(dicts[index].second, wanted, objects)
            Rewritten(dicts[index].first, dict, objects.all.subList(before, objects.all.size).toList())
        }
        try {
            java.io.FileOutputStream(file, true).buffered(65536).use { output ->
                var position = length
                fun write(bytes: ByteArray) { output.write(bytes); position += bytes.size }
                fun ascii(text: String) = write(text.toByteArray(Charsets.ISO_8859_1))
                fun put(number: Int, body: ByteArray) {
                    offsets[number] = position
                    ascii("$number 0 obj\n")
                    write(body)
                    ascii("\nendobj\n")
                }
                ascii("\n")
                rewritten.forEach { page ->
                    page.objects.forEach { (number, body) -> put(number, body()) }
                    put(page.number, page.dict.toByteArray(Charsets.ISO_8859_1))
                }
                val table = position
                ascii("xref\n0 ${objects.next}\n0000000000 65535 f \n")
                for (number in 1 until objects.next) {
                    val at = offsets[number]
                    ascii(if (at == null) "0000000000 65535 f \n" else String.format(java.util.Locale.ROOT, "%010d 00000 n \n", at))
                }
                val extras = buildString {
                    structure.info?.let { append(" /Info ").append(it) }
                    structure.id?.let { append(" /ID ").append(it) }
                }
                ascii("trailer\n<< /Size ${objects.next} /Root ${structure.rootNumber} 0 R$extras >>\nstartxref\n$table\n%%EOF\n")
            }
        } catch (error: Throwable) {
            java.io.RandomAccessFile(file, "rw").use { it.setLength(length) }
            throw error
        }
    }

    private class Rewritten(val number: Int, val dict: String, val objects: List<Pair<Int, () -> ByteArray>>)
    private val REFERENCE = Regex("""(\d+)\s+0\s+R""")

    fun hasPartMarker(file: File): Boolean = file.isFile && FileInputStream(file).use { copyAndProbe(it, null) }

    /** Retain just the possible marker prefix across short reads. A probe without a copy can stop early. */
    internal fun copyAndProbe(input: java.io.InputStream, output: java.io.OutputStream?, checkActive: () -> Unit = {}): Boolean {
        val overlap = MARKER_BYTES.size - 1
        val buffer = ByteArray(65536 + overlap)
        var kept = 0
        var found = false
        while (true) {
            checkActive()
            val count = input.read(buffer, kept, 65536)
            if (count < 0) return found
            output?.write(buffer, kept, count)
            if (found) continue
            val end = kept + count
            found = buffer.indexOfBytes(MARKER_BYTES, end) >= 0
            if (found && output == null) return true
            kept = minOf(overlap, end)
            buffer.copyInto(buffer, 0, end - kept, end)
        }
    }

    fun embed(original: ByteArray, parts: List<Part>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(original)
        writeUpdate(Structure.of(original), original.size.toLong(), parts, out)
        return out.toByteArray()
    }

    private fun writeUpdate(structure: Structure, originalSize: Long, parts: List<Part>, output: java.io.OutputStream) {
        require(parts.isNotEmpty()) { "Nothing to embed" }
        require(parts.map { it.name }.toSet().size == parts.size) { "Part names must be unique" }
        parts.forEach { require(it.name.all { c -> c.code in 33..126 && c != '(' && c != ')' && c != '\\' }) { "Part name must be plain ASCII: ${it.name}" } }

        val catalogText = structure.catalogDict
        if (catalogText.contains("/Names")) throw UnsupportedPdfException("The PDF already carries a name tree")

        val sorted = parts.sortedBy { it.name }
        var next = structure.size
        var position = originalSize
        val offsets = sortedMapOf<Int, Long>()
        fun offsetNow() = position
        fun write(bytes: ByteArray) {
            output.write(bytes)
            position += bytes.size
        }
        fun writeAscii(text: String) = write(text.toByteArray(Charsets.ISO_8859_1))

        // Names and their filespec objects, numbered before anything is written so the catalog
        // can refer to them.
        val streamNumbers = sorted.map { next++ }
        val specNumbers = sorted.map { next++ }
        val names = sorted.indices.joinToString(" ") { i -> "(${sorted[i].name}) ${specNumbers[i]} 0 R" }

        writeAscii("\n")
        offsets[structure.rootNumber] = offsetNow()
        val catalogBody = catalogText.substring(0, catalogText.length - 2).trimEnd()
        writeAscii("${structure.rootNumber} 0 obj\n$catalogBody /Names << /EmbeddedFiles << /Names [ $names ] >> >> >>\nendobj\n")

        sorted.forEachIndexed { i, part ->
            val bytes = part.bytes
            val deflated = if (part.name.endsWith(".jpg") || part.name.endsWith(".png")) null else deflate(bytes)
            val stored = if (deflated != null && deflated.size < bytes.size) deflated else bytes
            val filter = if (stored === deflated) " /Filter /FlateDecode" else ""
            offsets[streamNumbers[i]] = offsetNow()
            writeAscii(
                "${streamNumbers[i]} 0 obj\n<< /Type /EmbeddedFile /Subtype /application#2Foctet-stream" +
                    " /Length ${stored.size}$filter /Params << /Size ${bytes.size} >> $MARKER (${part.name}) >>\nstream\n"
            )
            write(stored)
            writeAscii("\nendstream\nendobj\n")
            offsets[specNumbers[i]] = offsetNow()
            writeAscii(
                "${specNumbers[i]} 0 obj\n<< /Type /Filespec /F (${part.name}) /UF (${part.name})" +
                    " /Desc (Fucknotes editable note data) /EF << /F ${streamNumbers[i]} 0 R /UF ${streamNumbers[i]} 0 R >> >>\nendobj\n"
            )
        }

        val xrefAt = offsetNow()
        writeAscii("xref\n")
        // Contiguous runs of object numbers become one subsection each.
        val numbers = offsets.keys.toList()
        var i = 0
        while (i < numbers.size) {
            var j = i
            while (j + 1 < numbers.size && numbers[j + 1] == numbers[j] + 1) j++
            writeAscii("${numbers[i]} ${j - i + 1}\n")
            for (k in i..j) writeAscii(String.format(java.util.Locale.ROOT, "%010d %05d n \n", offsets.getValue(numbers[k]), 0))
            i = j + 1
        }
        val extras = buildString {
            structure.info?.let { append(" /Info ").append(it) }
            structure.id?.let { append(" /ID ").append(it) }
        }
        writeAscii("trailer\n<< /Size $next /Root ${structure.rootNumber} 0 R /Prev ${structure.xrefOffset}$extras >>\nstartxref\n$xrefAt\n%%EOF\n")

    }

    fun read(file: File): List<Part> = read(file.readBytes())

    /** Every part found, by name; empty when the file carries none or was rewritten past recognition. */
    fun read(bytes: ByteArray): List<Part> {
        val marker = MARKER.toByteArray(Charsets.ISO_8859_1)
        val found = linkedMapOf<String, Part>()
        var from = 0
        while (true) {
            val at = bytes.indexOf(marker, from)
            if (at < 0) break
            from = at + marker.size
            runCatching { partAt(bytes, at) }.getOrNull()?.let { found[it.name] = it }
        }
        return found.values.toList()
    }

    private fun partAt(bytes: ByteArray, markerAt: Int): Part? {
        // The marker sits in the stream's own dictionary, which holds a nested /Params dictionary
        // before it; start from the object header so the outer dictionary is the one matched.
        val objectAt = bytes.lastIndexOf(" 0 obj".toByteArray(), markerAt)
        if (objectAt < 0) return null
        val dictStart = bytes.indexOf("<<".toByteArray(), objectAt)
        if (dictStart < 0 || dictStart > markerAt) return null
        val dictEnd = matchDict(bytes, dictStart) ?: return null
        val dict = String(bytes, dictStart, dictEnd - dictStart, Charsets.ISO_8859_1)
        if (!dict.contains("/EmbeddedFile")) return null
        val name = Regex("""/FucknotesPart\s*\(([^)]*)\)""").find(dict)?.groupValues?.get(1) ?: return null
        val length = Regex("""/Length\s+(\d+)""").find(dict)?.groupValues?.get(1)?.toInt() ?: return null
        val streamAt = bytes.indexOf("stream".toByteArray(), dictEnd)
        if (streamAt < 0) return null
        var dataStart = streamAt + "stream".length
        if (bytes.getOrNull(dataStart) == '\r'.code.toByte()) dataStart++
        if (bytes.getOrNull(dataStart) == '\n'.code.toByte()) dataStart++
        if (length > bytes.size - dataStart) return null
        val raw = bytes.copyOfRange(dataStart, dataStart + length)
        val data = if (dict.contains("/FlateDecode")) inflate(raw) else raw
        return Part(name, data)
    }

    // ---- structure of the original file --------------------------------------------------------

    private class Structure(
        val xrefOffset: Long,
        val size: Int,
        val rootNumber: Int,
        val catalogDict: String,
        val info: String?,
        val id: String?,
        val offsets: Map<Int, Long> = emptyMap(),
    ) {
        companion object {
            // PdfDocument writes a classic table at the end. Seek straight to it and the
            // catalog so a large raster document never needs to be copied into the Java heap.
            fun of(file: File): Structure = java.io.RandomAccessFile(file, "r").use { input ->
                val length = input.length()
                fun window(offset: Long, limit: Int): ByteArray {
                    if (offset !in 0..length) throw UnsupportedPdfException("Invalid PDF offset")
                    input.seek(offset)
                    return ByteArray(minOf(length - offset, limit.toLong()).toInt()).also { input.readFully(it) }
                }
                if (!window(0, 5).startsWith("%PDF-".toByteArray())) throw UnsupportedPdfException("Not a PDF")
                val tail = window((length - 65536).coerceAtLeast(0), 65536)
                val offset = xrefOffset(tail, length)
                parse(window(offset, 8 * 1024 * 1024), offset, 0) { at -> window(at.toLong(), 65536) }
            }

            fun of(bytes: ByteArray): Structure {
                if (!bytes.startsWith("%PDF-".toByteArray())) throw UnsupportedPdfException("Not a PDF")
                val offset = xrefOffset(bytes, bytes.size.toLong())
                return parse(bytes, offset, offset.toInt(), null)
            }

            private fun xrefOffset(bytes: ByteArray, length: Long): Long {
                val startxref = bytes.lastIndexOf("startxref".toByteArray(), bytes.size - 1)
                if (startxref < 0) throw UnsupportedPdfException("No startxref")
                val xrefOffset = readInt(bytes, startxref + "startxref".length)?.toLong()
                    ?: throw UnsupportedPdfException("Unreadable startxref")
                if (xrefOffset <= 0 || xrefOffset >= length) throw UnsupportedPdfException("startxref out of range")
                return xrefOffset
            }

            private fun parse(bytes: ByteArray, xrefOffset: Long, startAt: Int, loadCatalog: ((Int) -> ByteArray)?): Structure {
                var p = skipSpace(bytes, startAt)
                if (!bytes.startsWith("xref".toByteArray(), p)) throw UnsupportedPdfException("Cross-reference streams are not supported")
                p += 4
                // Walk the subsections to find where the catalog object lives.
                val objectOffsets = mutableMapOf<Int, Long>()
                while (true) {
                    p = skipSpace(bytes, p)
                    if (bytes.startsWith("trailer".toByteArray(), p)) break
                    val start = readInt(bytes, p) ?: throw UnsupportedPdfException("Bad xref subsection")
                    p = skipToken(bytes, p)
                    val count = readInt(bytes, skipSpace(bytes, p)) ?: throw UnsupportedPdfException("Bad xref subsection")
                    p = skipToken(bytes, skipSpace(bytes, p))
                    p = skipSpace(bytes, p)
                    repeat(count) { k ->
                        val offset = readInt(bytes, p)?.toLong() ?: throw UnsupportedPdfException("Bad xref entry")
                        if (p > bytes.size - 20) throw UnsupportedPdfException("Incomplete xref table")
                        val type = bytes[p + 17].toInt().toChar()
                        if (type == 'n') objectOffsets[start + k] = offset
                        p += 20
                        // Some writers end entries with "\r\n", some with " \n"; both are 20 bytes.
                    }
                }
                val trailerDictStart = bytes.indexOf("<<".toByteArray(), p)
                val trailerDictEnd = matchDict(bytes, trailerDictStart) ?: throw UnsupportedPdfException("Bad trailer")
                val trailer = String(bytes, trailerDictStart, trailerDictEnd - trailerDictStart, Charsets.ISO_8859_1)
                val size = Regex("""/Size\s+(\d+)""").find(trailer)?.groupValues?.get(1)?.toInt()
                    ?: throw UnsupportedPdfException("Trailer has no /Size")
                val root = Regex("""/Root\s+(\d+)\s+(\d+)\s+R""").find(trailer)?.groupValues?.get(1)?.toInt()
                    ?: throw UnsupportedPdfException("Trailer has no /Root")
                val info = Regex("""/Info\s+(\d+\s+\d+\s+R)""").find(trailer)?.groupValues?.get(1)
                val id = Regex("""/ID\s*(\[.*?\])""", RegexOption.DOT_MATCHES_ALL).find(trailer)?.groupValues?.get(1)

                val catalogAt = objectOffsets[root]?.toInt()
                    ?: (if (loadCatalog == null) findObject(bytes, root) else null)
                    ?: throw UnsupportedPdfException("Catalog object not found")
                val catalog = loadCatalog?.invoke(catalogAt) ?: bytes
                var c = skipSpace(catalog, if (loadCatalog == null) catalogAt else 0)
                val objHeader = Regex("""^(\d+)\s+(\d+)\s+obj""").find(String(catalog, c, minOf(32, catalog.size - c), Charsets.ISO_8859_1))
                    ?: throw UnsupportedPdfException("Catalog offset does not point at an object")
                if (objHeader.groupValues[1].toInt() != root) throw UnsupportedPdfException("Catalog offset points at another object")
                c += objHeader.value.length
                val dictStart = catalog.indexOf("<<".toByteArray(), c)
                val dictEnd = matchDict(catalog, dictStart) ?: throw UnsupportedPdfException("Bad catalog dictionary")
                val dict = String(catalog, dictStart, dictEnd - dictStart, Charsets.ISO_8859_1)
                if (!dict.contains("/Catalog")) throw UnsupportedPdfException("Root object is not a catalog")
                return Structure(xrefOffset, size, root, dict, info, id, objectOffsets)
            }

            private fun findObject(bytes: ByteArray, number: Int): Int? {
                val needle = "\n$number 0 obj".toByteArray()
                val at = bytes.lastIndexOf(needle, bytes.size - 1)
                return if (at < 0) null else at + 1
            }
        }
    }

    // ---- byte helpers ------------------------------------------------------------------------------

    /** Index just past the `>>` that closes the dictionary opened at [start], or null. */
    private fun matchDict(bytes: ByteArray, start: Int): Int? {
        if (start < 0 || !bytes.startsWith("<<".toByteArray(), start)) return null
        var depth = 0
        var i = start
        while (i < bytes.size - 1) {
            when {
                bytes[i] == '<'.code.toByte() && bytes[i + 1] == '<'.code.toByte() -> { depth++; i += 2; continue }
                bytes[i] == '>'.code.toByte() && bytes[i + 1] == '>'.code.toByte() -> {
                    depth--; i += 2
                    if (depth == 0) return i
                    continue
                }
                bytes[i] == '('.code.toByte() -> {
                    // Skip a string literal, honouring escapes and nesting.
                    var nest = 1; i++
                    while (i < bytes.size && nest > 0) {
                        when (bytes[i]) {
                            '\\'.code.toByte() -> i++
                            '('.code.toByte() -> nest++
                            ')'.code.toByte() -> nest--
                        }
                        i++
                    }
                    continue
                }
            }
            i++
        }
        return null
    }

    private fun skipSpace(bytes: ByteArray, from: Int): Int {
        var i = from
        while (i < bytes.size && bytes[i].toInt().toChar().isWhitespace()) i++
        return i
    }

    private fun skipToken(bytes: ByteArray, from: Int): Int {
        var i = from
        while (i < bytes.size && !bytes[i].toInt().toChar().isWhitespace()) i++
        return i
    }

    private fun readInt(bytes: ByteArray, from: Int): Int? {
        var i = skipSpace(bytes, from)
        val start = i
        while (i < bytes.size && bytes[i] in '0'.code.toByte()..'9'.code.toByte()) i++
        if (i == start) return null
        return String(bytes, start, i - start, Charsets.ISO_8859_1).toIntOrNull()
    }

    private fun ByteArray.startsWith(prefix: ByteArray, at: Int = 0): Boolean {
        if (at < 0 || at + prefix.size > size) return false
        for (i in prefix.indices) if (this[at + i] != prefix[i]) return false
        return true
    }

    private fun ByteArray.indexOfBytes(needle: ByteArray, end: Int): Int {
        if (needle.isEmpty() || needle.size > end) return -1
        for (start in 0..end - needle.size) {
            var matches = true
            for (offset in needle.indices) {
                if (this[start + offset] != needle[offset]) {
                    matches = false
                    break
                }
            }
            if (matches) return start
        }
        return -1
    }

    private fun ByteArray.indexOf(needle: ByteArray, from: Int): Int {
        if (needle.isEmpty() || from < 0) return -1
        var i = from
        val last = size - needle.size
        outer@ while (i <= last) {
            for (j in needle.indices) if (this[i + j] != needle[j]) { i++; continue@outer }
            return i
        }
        return -1
    }

    private fun ByteArray.lastIndexOf(needle: ByteArray, from: Int): Int {
        var i = minOf(from, size - needle.size)
        outer@ while (i >= 0) {
            for (j in needle.indices) if (this[i + j] != needle[j]) { i--; continue@outer }
            return i
        }
        return -1
    }

    private fun deflate(data: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_SPEED)
        try {
            deflater.setInput(data)
            deflater.finish()
            val out = ByteArrayOutputStream(data.size / 2 + 64)
            val buffer = ByteArray(64 * 1024)
            while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
            return out.toByteArray()
        } finally { deflater.end() }
    }

    private fun inflate(data: ByteArray): ByteArray {
        val inflater = Inflater()
        try {
            inflater.setInput(data)
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (!inflater.finished()) {
                val n = inflater.inflate(buffer)
                require(n > 0 || inflater.finished()) { "Incomplete PDF attachment" }
                require(out.size() + n <= 64 * 1024 * 1024) { "PDF attachment too large" }
                out.write(buffer, 0, n)
            }
            return out.toByteArray()
        } finally { inflater.end() }
    }
}
