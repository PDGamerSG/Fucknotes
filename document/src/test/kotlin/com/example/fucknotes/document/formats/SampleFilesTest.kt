package com.example.fucknotes.document.formats

import com.example.fucknotes.document.*
import com.example.fucknotes.document.CharFormat.Companion.OBJECT
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * Leaves files in `build/formats` for other programs to open: a document with everything in it, random
 * ones, and one of about 300 pages, which also has to be quick.
 */
class SampleFilesTest {
    private val folder = File(System.getProperty("samples") ?: "build/formats").apply { mkdirs() }
    private val pictures = (1..4).associate { seed -> picture(600, 400, seed).let { sha256(it) to it } }

    private fun text(vararg runs: Pair<String, CharFormat>, format: ParagraphFormat = ParagraphFormat()) = TextBuilder().apply { runs.forEach { (t, f) -> append(t, f) } }.build(format)
    private fun plain(text: String, style: String = "Normal") = Paragraph(text = text, format = ParagraphFormat(style))
    private fun item(text: String, kind: ListKind, level: Int, list: String, marker: String? = null, checked: Boolean = false, start: Int? = null) =
        Paragraph(text = text, format = ParagraphFormat(list = ListItem(kind, level, list, marker, start, checked)))

    private fun showcase(): RichDocument {
        val (one, two) = pictures.keys.toList()
        val lorem = "The quick brown fox jumps over the lazy dog while the band plays on, and nobody in the hall seems to mind the noise at all. ".repeat(4).trim()
        val cell = ParagraphFormat(spaceAfter = 0f, lineSpacing = 1f)
        fun cell(text: String, span: Int = 1, down: Int = 1, shade: Int? = null) = TableCell(blocks = listOf(Paragraph(text = text, format = cell)), columnSpan = span, rowSpan = down, shading = shade)
        return RichDocument(
            blocks = listOf(
                plain("Everything a document can hold", "Title"), plain("Written by the app, opened somewhere else", "Subtitle"), ContentsBlock(),
                Paragraph(id = "sec1", text = "Text", format = ParagraphFormat("Heading 1")),
                text("Bold" to CharFormat(bold = true), ", " to CharFormat.Plain, "italic" to CharFormat(italic = true), ", " to CharFormat.Plain, "double" to CharFormat(underline = Underline.DOUBLE), ", " to CharFormat.Plain,
                    "wavy" to CharFormat(underline = Underline.WAVY), ", " to CharFormat.Plain, "struck" to CharFormat(strike = true), ", x" to CharFormat.Plain, "2" to CharFormat(script = Script.SUPER), ", H" to CharFormat.Plain, "2" to CharFormat(script = Script.SUB),
                    "O, " to CharFormat.Plain, "red" to CharFormat(color = 0xFFC00000.toInt()), ", " to CharFormat.Plain, "yellow" to CharFormat(highlight = 0xFFFFFF00.toInt()), ", " to CharFormat.Plain, "pale" to CharFormat(highlight = 0xFFE6D5F5.toInt()),
                    ", " to CharFormat.Plain, "Small Caps" to CharFormat(caps = Caps.SMALL), ", " to CharFormat.Plain, "wide" to CharFormat(letterSpacing = 3f), ", " to CharFormat.Plain, "big serif" to CharFormat(font = "Tinos", size = 18f), "." to CharFormat.Plain),
                text("A " to CharFormat.Plain, "web link" to CharFormat(link = "https://example.com/?a=1&b=2"), ", one " to CharFormat.Plain, "to the tables" to CharFormat(link = "#sec3"), ", a note" to CharFormat.Plain, "$OBJECT" to CharFormat(footnote = "n1"),
                    " and " to CharFormat.Plain, "a remark" to CharFormat(comment = "c1"), ". Inline " to CharFormat.Plain, "$OBJECT" to CharFormat(equation = """e^{i\pi}+1=0"""), "." to CharFormat.Plain),
                text("$OBJECT" to CharFormat(equation = """x = \frac{-b \pm \sqrt{b^2-4ac}}{2a}, \quad \sum_{i=1}^{n} i^2, \quad \int_0^\infty e^{-x^2}\,dx, \quad \begin{pmatrix} a & b \\ c & d \end{pmatrix}, \quad \lim_{x \to 0} \hat{f}(x)"""), format = ParagraphFormat(align = Align.CENTER)),
                plain("A quotation stands apart.", "Quote"), plain("A callout with its bar.", "Callout"), plain("fun main() {", "Code"), plain("    println(\"code\")", "Code"), plain("}", "Code"),
                Paragraph(text = lorem, format = ParagraphFormat(align = Align.JUSTIFY, firstLine = 24f, border = ParagraphBorder(0xFF2F6FBF.toInt(), 1.5f, true, true, true, true), shading = 0xFFF5F8FC.toInt())),
                DividerBlock(), plain("Lists", "Heading 1"),
                item("First", ListKind.NUMBER, 0, "a"), item("Letter", ListKind.NUMBER, 1, "a"), item("Roman", ListKind.NUMBER, 2, "a"), item("Second", ListKind.NUMBER, 0, "a"),
                item("Disc", ListKind.BULLET, 0, "b"), item("Arrow", ListKind.BULLET, 1, "b", "arrow"), item("Dash", ListKind.BULLET, 2, "b", "dash"), item("Bought", ListKind.CHECK, 0, "c", checked = true), item("Still to buy", ListKind.CHECK, 0, "c"), item("Nested", ListKind.CHECK, 1, "c"),
                item("Third goes on", ListKind.NUMBER, 0, "a"), item("Outline", ListKind.NUMBER, 0, "d", "1.1."), item("Deeper", ListKind.NUMBER, 1, "d", "1.1."), item("Starts at seven", ListKind.NUMBER, 0, "e", "1)", start = 7), item("Eight", ListKind.NUMBER, 0, "e", "1)"),
                Paragraph(id = "sec3", text = "Tables", format = ParagraphFormat("Heading 1")),
                TableBlock(columns = listOf(150f, 150f, 150f), borderColor = 0xFF2F6FBF.toInt(), borderWidth = 1f, rows = listOf(
                    TableRow(listOf(cell("Wide head", span = 2, shade = 0xFFDCE9F7.toInt()), cell("C", shade = 0xFFDCE9F7.toInt())), header = true),
                    TableRow(listOf(cell("Tall", down = 2), cell("x"), cell("y")), height = 40f), TableRow(listOf(cell("z"), cell("w"))))),
                TableBlock(columns = listOf(80f, 80f), borderWidth = 0f, align = Align.CENTER, rows = listOf(TableRow(listOf(cell("no"), cell("lines"))))),
                PageBreakBlock(), plain("Pictures", "Heading 1"), ImageBlock(sha256 = one, extension = "png", width = 240f, height = 160f, alt = "A dot", caption = "Figure 1. A picture with a caption"),
                ImageBlock(sha256 = two, extension = "png", width = 150f, height = 100f, wrap = ImageWrap.SQUARE_END), Paragraph(text = lorem),
                ImageBlock(sha256 = one, extension = "png", width = 120f, height = 120f, cropLeft = 0.25f, cropRight = 0.75f, cropTop = 0.2f, cropBottom = 0.8f, rotation = 20f, cornerRadius = 12f, borderColor = 0xFF000000.toInt(), borderWidth = 2f),
                plain("Smaller heading", "Heading 2"), plain("The end."),
            ),
            header = listOf(text("$OBJECT" to CharFormat(field = Field.TITLE), "\tHeader" to CharFormat.Plain)),
            footer = listOf(text("Page " to CharFormat.Plain, "$OBJECT" to CharFormat(field = Field.PAGE), " of " to CharFormat.Plain, "$OBJECT" to CharFormat(field = Field.PAGES), format = ParagraphFormat(align = Align.CENTER))),
            footnotes = mapOf("n1" to listOf(text("The note, with a " to CharFormat.Plain, "link" to CharFormat(link = "https://example.org"), "." to CharFormat.Plain))),
            comments = mapOf("c1" to Comment("Ann Lee", "Is this right?", 1_700_000_000_000)),
        )
    }

    @Test fun everythingInOneFile() {
        val document = showcase()
        File(folder, "showcase.docx").writeBytes(document.docx("Everything", "Ann Lee", pictures))
        File(folder, "showcase-pages.docx").writeBytes(document.docx("Everything", "Ann Lee", pictures, document.blocks.associate { it.id to 1 }))
        File(folder, "showcase.html").writeText(HtmlDocument.write(document, pictures::get))
        File(folder, "showcase.md").writeText(MarkdownDocument.write(document))
        assertEquals(document.canonical().blocks.size, File(folder, "showcase.docx").readBytes().readDocx().document.blocks.size)
    }

    @Test fun randomFiles() { for (seed in 1..12) File(folder, "random$seed.docx").writeBytes(RandomDocument(seed, pictures).build(40).docx(media = pictures)) }

    @Test fun threeHundredPagesAreQuick() {
        val media = pictures
        val blocks = ArrayList<Block>()
        var words = 0
        while (words < 120_000) {
            // Notes and comments belong to the document they were made with.
            val part = RandomDocument(blocks.size, media).build(20).blocks.filter { it !is PageBreakBlock && it !is ContentsBlock }
                .filter { b -> b !is Paragraph || b.format.pageBreakBefore != true && b.spans.none { it.format.footnote != null || it.format.comment != null } }
            blocks += part
            repeat(8) { blocks += Paragraph(text = "The quick brown fox jumps over the lazy dog. ".repeat(12)) }
            words += 8 * 108
        }
        val document = RichDocument(blocks = blocks)
        fun <T> timed(what: String, run: () -> T): Pair<T, Long> {
            val start = System.nanoTime()
            val value = run()
            return (value to (System.nanoTime() - start) / 1_000_000).also { println("$what: ${it.second} ms") }
        }
        val (bytes, write) = timed("write ${blocks.size} blocks") { document.docx(media = media) }
        File(folder, "long.docx").writeBytes(bytes)
        val (back, read) = timed("read ${bytes.size / 1024} KB") { bytes.readDocx() }
        document.blocks.zip(back.document.blocks).forEachIndexed { i, (a, b) -> assertEquals("block $i, $a", a.javaClass, b.javaClass); if (a is Paragraph) assertEquals("block $i", a.text, (b as Paragraph).text) }
        assertEquals(document.blocks.size, back.document.blocks.size)
        val (html, _) = timed("write HTML") { HtmlDocument.write(document) }
        timed("read ${html.length / 1024} KB of HTML") { HtmlDocument.read(html) }
        val (text, _) = timed("write Markdown") { MarkdownDocument.write(document) }
        timed("read ${text.length / 1024} KB of Markdown") { MarkdownDocument.read(text) }
        // Generous, for a machine that is busy with other builds.
        assertTrue("write took $write ms", write < 10_000)
        assertTrue("read took $read ms", read < 10_000)
    }
}
