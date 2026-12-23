package com.example.fucknotes.document.formats

import com.example.fucknotes.document.*
import com.example.fucknotes.document.formats.latex.LatexParser
import com.example.fucknotes.document.formats.latex.latex
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

/** A PNG with a dot in the middle and a red corner, made by hand so that the tests also run on Android. */
internal fun picture(width: Int = 120, height: Int = 80, seed: Int = 1): ByteArray {
    val back = 0x2F6FBF + seed * 7919 * 97 and 0xFFFFFF
    val rows = ByteArrayOutputStream()
    for (y in 0 until height) {
        rows.write(0)
        for (x in 0 until width) {
            val dx = (x - width / 2f) / (width / 4f)
            val dy = (y - height / 2f) / (height / 4f)
            val color = if (x < width / 6 && y < height / 6) 0xFF0000 else if (dx * dx + dy * dy < 1f) 0xFFFFFF else back
            rows.write(color shr 16); rows.write(color shr 8); rows.write(color)
        }
    }
    val out = ByteArrayOutputStream()
    fun number(value: Int) = byteArrayOf((value shr 24).toByte(), (value shr 16).toByte(), (value shr 8).toByte(), value.toByte())
    fun chunk(name: String, data: ByteArray) {
        val named = name.toByteArray(Charsets.US_ASCII) + data
        out.write(number(data.size)); out.write(named); out.write(number(CRC32().apply { update(named) }.value.toInt()))
    }
    out.write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10))
    chunk("IHDR", number(width) + number(height) + byteArrayOf(8, 2, 0, 0, 0))
    chunk("IDAT", ByteArrayOutputStream().also { packed -> DeflaterOutputStream(packed).use { it.write(rows.toByteArray()) } }.toByteArray())
    chunk("IEND", ByteArray(0))
    return out.toByteArray()
}

internal fun RichDocument.docx(title: String = "Title", author: String = "Author", media: Map<String, ByteArray> = emptyMap(), pages: Map<String, Int> = emptyMap()): ByteArray =
    ByteArrayOutputStream().also { Docx.write(this, title, author, media::get, it, pages) }.toByteArray()

internal fun ByteArray.readDocx(): ImportedDocument = Docx.read(ByteArrayInputStream(this))

internal fun zip(vararg parts: Pair<String, Any>): ByteArray = ByteArrayOutputStream().also { out ->
    ZipOutputStream(out).use { zip ->
        for ((name, content) in parts) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(content as? ByteArray ?: content.toString().toByteArray())
            zip.closeEntry()
        }
    }
}.toByteArray()

/**
 * The same document with everything that has no meaning made equal: ids are numbered in reading
 * order, and fonts have the name other programs know.
 */
internal fun RichDocument.canonical(): RichDocument {
    val ids = HashMap<String, String>()
    val lists = HashMap<String, String>()
    val footnoteIds = LinkedHashMap<String, String>()
    val commentIds = LinkedHashMap<String, String>()
    fun id(id: String) = ids.getOrPut(id) { "b${ids.size}" }
    for (block in blocks) { id(block.id); if (block is TableBlock) for (row in block.rows) for (cell in row.cells) for (p in cell.blocks) id(p.id) }
    fun char(f: CharFormat) = f.copy(
        font = f.font?.let(FontNames::outside), link = f.link?.let { if (it.startsWith("#")) "#" + id(it.substring(1)) else it },
        footnote = f.footnote?.let { footnoteIds.getOrPut(it) { "f${footnoteIds.size}" } }, comment = f.comment?.let { commentIds.getOrPut(it) { "c${commentIds.size}" } },
    )
    fun paragraph(p: Paragraph) = p.copy(
        id = id(p.id), spans = p.spans.map { it.copy(format = char(it.format)) },
        format = p.format.copy(list = p.format.list?.let { it.copy(listId = lists.getOrPut(it.listId) { "l${lists.size}" }) }),
    )
    val body = blocks.map { b ->
        when (b) {
            is Paragraph -> paragraph(b)
            is TableBlock -> b.copy(id = id(b.id), rows = b.rows.map { r -> r.copy(cells = r.cells.map { c -> c.copy(id = "", blocks = c.blocks.map(::paragraph)) }) })
            is ImageBlock -> b.copy(id = id(b.id), align = if (b.wrap == ImageWrap.BLOCK) b.align else Align.CENTER)
            is DividerBlock -> b.copy(id = id(b.id))
            is PageBreakBlock -> b.copy(id = id(b.id))
            is ContentsBlock -> b.copy(id = id(b.id))
        }
    }
    fun apart(ps: List<Paragraph>) = ps.map { paragraph(it).copy(id = "") }
    val notes = footnotes.filterKeys { it in footnoteIds }.map { (k, v) -> footnoteIds.getValue(k) to apart(v) }.toMap()
    return copy(
        blocks = body, header = apart(header), footer = apart(footer), footnotes = notes.toSortedMap(),
        comments = comments.filterKeys { it in commentIds }.map { (k, v) -> commentIds.getValue(k) to v }.toMap().toSortedMap(),
        styles = styles.mapValues { it.value.copy(char = char(it.value.char)) }.toSortedMap(),
    )
}

/** Documents of every shape the format allows, the same for the same seed. */
internal class RandomDocument(seed: Int, private val media: Map<String, ByteArray>) {
    private val random = Random(seed)
    private var notes = LinkedHashMap<String, List<Paragraph>>()
    private val comments = LinkedHashMap<String, Comment>()
    /** Word marks one stretch of text with a comment, so each is used once. */
    private val unplaced = ArrayList<String>()
    private val linked = ArrayList<String>()
    private val markers = HashMap<Pair<String, Int>, Pair<ListKind, String?>>()

    private fun chance(percent: Int) = random.nextInt(100) < percent
    private fun <T> T.maybe(percent: Int = 12): T? = if (chance(percent)) this else null
    private fun color() = random.nextInt() or 0xFF000000.toInt()
    private fun half(from: Int, to: Int) = random.nextInt(from * 2, to * 2 + 1) / 2f

    private fun words(count: Int = random.nextInt(1, 12)) = (1..count).joinToString(" ") { WORDS.random(random) }

    private fun char(objects: Boolean) = CharFormat(
        bold = random.nextBoolean().maybe(), italic = random.nextBoolean().maybe(), underline = Underline.entries.random(random).maybe(),
        strike = random.nextBoolean().maybe(5), font = listOf("Carlito", "Arimo", "Tinos", "Inter", "Cousine", "Comic Sans MS").random(random).maybe(),
        size = half(6, 40).maybe(), color = color().maybe(), highlight = (if (random.nextBoolean()) 0xFFFFFF00.toInt() else color()).maybe(8),
        script = Script.entries.random(random).maybe(6), letterSpacing = half(-1, 3).maybe(4), caps = Caps.entries.random(random).maybe(4),
        link = (if (linked.isNotEmpty() && random.nextBoolean()) "#" + linked.random(random) else "https://example.com/a?b=${random.nextInt(9)}&c=%20d").maybe(if (objects) 5 else 0),
        comment = unplaced.lastOrNull()?.maybe(if (objects) 30 else 0)?.also { unplaced -= it },
    )

    fun paragraph(style: String? = null, body: Boolean = true, list: Boolean = true): Paragraph {
        val text = TextBuilder()
        if (!chance(8)) repeat(random.nextInt(1, 6)) {
            when {
                body && chance(4) -> { val id = "n${notes.size}"; notes[id] = List(random.nextInt(1, 3)) { paragraph("Normal", body = false, list = false) }; text.appendObject(CharFormat(footnote = id)) }
                chance(4) -> text.appendObject(CharFormat(equation = FORMULAS.random(random)))
                chance(4) -> text.appendObject(char(false).copy(field = Field.entries.random(random)))
                else -> { if (body && chance(6)) { val id = "c${comments.size}"; unplaced += id; comments[id] = Comment("Ann Lee", words(), 1_700_000_000_000L + random.nextInt(9999) * 1000L, random.nextBoolean()) }; text.append(words() + listOf(" ", "", "\n", "\t", "  ").random(random), if (chance(40)) char(body) else CharFormat.Plain) }
            }
        }
        val item = if (list && chance(25)) item() else null
        val format = ParagraphFormat(
            style = style ?: STYLES.random(random), align = Align.entries.random(random).maybe(), spaceBefore = half(0, 30).maybe(), spaceAfter = half(0, 30).maybe(),
            lineSpacing = listOf(1f, 1.15f, 1.5f, 2f, 0.9f).random(random).maybe(), indentStart = half(0, 90).maybe(), indentEnd = half(0, 40).maybe(),
            firstLine = half(-30, 40).maybe(), shading = color().maybe(6),
            border = ParagraphBorder(color(), random.nextInt(2, 40) / 8f, random.nextBoolean(), random.nextBoolean(), start = true, end = random.nextBoolean()).maybe(6),
            list = item, pageBreakBefore = random.nextBoolean().maybe(4), keepWithNext = random.nextBoolean().maybe(4),
        )
            .let { if (it.style == "Code") it.copy(code = listOf("kotlin", "bash", "text", "c++x").random(random).maybe(50)) else it }
        return text.build(format)
    }

    private fun item(): ListItem {
        val list = "list${random.nextInt(4)}"
        val level = random.nextInt(4)
        val (kind, marker) = markers.getOrPut(list to level) {
            when (random.nextInt(3)) {
                0 -> ListKind.BULLET to listOf("disc", "circle", "square", "dash", "arrow", "check").random(random)
                1 -> ListKind.NUMBER to listOf("1.", "1)", "a.", "A.", "i.", "I.", if (level > 0) "1.1." else "1.").random(random)
                else -> ListKind.CHECK to ""
            }.let { (k, m) -> k to m.takeIf { it != defaultMarker(k, level) } }
        }
        return ListItem(kind, level, list, marker, if (kind == ListKind.NUMBER) random.nextInt(1, 9).maybe() else null, kind == ListKind.CHECK && random.nextBoolean())
    }

    private fun image(): ImageBlock {
        val (sha, bytes) = media.entries.random(random)
        val cropped = chance(30)
        return ImageBlock(
            sha256 = sha, extension = PictureInfo.of(bytes)!!.extension, width = half(20, 400), height = half(20, 300), align = listOf(Align.START, Align.CENTER, Align.END).random(random),
            wrap = ImageWrap.entries.random(random), rotation = if (chance(20)) half(1, 359) else 0f,
            cropLeft = if (cropped) 0.125f else 0f, cropTop = if (cropped) 0.25f else 0f, cropRight = if (cropped) 0.75f else 1f, cropBottom = if (cropped) 0.5f else 1f,
            borderColor = if (cropped) color() else 0, borderWidth = if (cropped) 1.5f else 0f, alt = if (chance(50)) words() else "", caption = if (chance(40)) words() else "",
        )
    }

    private fun table(): TableBlock {
        val columns = random.nextInt(1, 6)
        val rows = random.nextInt(1, 6)
        val until = IntArray(columns)
        return TableBlock(
            columns = List(columns) { half(30, 90) }, borderColor = color(), borderWidth = random.nextInt(2, 24) / 8f, align = listOf(Align.START, Align.CENTER, Align.END).random(random),
            cellPadding = half(0, 12),
            rows = List(rows) { r ->
                val cells = ArrayList<TableCell>()
                var c = 0
                while (c < columns) {
                    if (until[c] > r) { c++; continue }
                    var span = 1
                    while (chance(15) && c + span < columns && until[c + span] <= r) span++
                    val down = if (chance(15)) random.nextInt(1, rows - r + 1) else 1
                    for (i in c until c + span) until[i] = r + down
                    cells += TableCell(blocks = List(random.nextInt(1, 3)) { paragraph("Normal") }, columnSpan = span, rowSpan = down, shading = color().maybe(20), vertical = VerticalAlign.entries.random(random))
                    c += span
                }
                TableRow(cells, if (chance(20)) half(10, 60) else 0f, header = r == 0 && random.nextBoolean())
            },
        )
    }

    fun build(size: Int = 30): RichDocument {
        val blocks = ArrayList<Block>()
        repeat(size) {
            val before = blocks.lastOrNull()
            blocks += when (random.nextInt(14)) {
                0 -> image()
                1 -> table()
                2 -> DividerBlock(color = color(), thickness = random.nextInt(2, 30) / 8f)
                3 -> PageBreakBlock()
                4 -> ContentsBlock(title = if (random.nextBoolean()) "Contents" else "", maxLevel = random.nextInt(1, 6))
                else -> paragraph(if (before is ImageBlock) "Normal" else null)
            }
            blocks.last().takeIf { it is Paragraph && it.text.isNotEmpty() }?.let { linked += it.id }
        }
        val custom = NamedStyle("My Notes", 0, CharFormat(color = color(), size = half(8, 20)), ParagraphFormat("My Notes", spaceAfter = 3f, shading = color()), next = "Heading 2")
        val changed = BuiltInStyles.byName.getValue("Heading 1").copy(char = CharFormat(size = half(12, 30), color = color(), bold = true))
        return RichDocument(
            setup = PageSetup(width = 612f, height = 792f, marginTop = half(20, 80), marginLeft = half(20, 80), differentFirstPage = random.nextBoolean(), pageColor = if (random.nextBoolean()) color() else 0),
            styles = if (random.nextBoolean()) mapOf("My Notes" to custom, "Heading 1" to changed) else emptyMap(),
            blocks = blocks, header = if (random.nextBoolean()) listOf(filled()) else emptyList(), footer = if (random.nextBoolean()) listOf(filled(), filled()) else emptyList(),
            footnotes = notes, comments = comments,
        )
    }

    private fun filled(): Paragraph { while (true) { val p = paragraph("Normal", body = false, list = false); if (p.text.isNotBlank()) return p } }

    private companion object {
        val STYLES = listOf("Normal", "Normal", "Normal", "Heading 1", "Heading 2", "Heading 4", "Title", "Quote", "Callout", "Code", "No Spacing")
        val WORDS = listOf("alpha", "beta", "grün", "naïve", "ab<c>&d", "\"quoted\"", "हिन्दी", "日本語", "🙂", "it's", "100%", "a_b*c", "x\u00A0y", "ﬁn", "–")
        val FORMULAS = listOf("""\frac{1}{2}""", """x^{2}+y_{i}""", """\sum_{i=1}^{n} i""", """\sqrt[3]{a}""").map(::spelled)
    }
}

/** LaTeX in the one spelling the reader of Word equations uses. */
internal fun spelled(source: String): String = LatexParser(source).parse().latex()
