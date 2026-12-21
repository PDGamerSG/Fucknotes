package com.example.fucknotes.document.formats

import com.example.fucknotes.document.*
import com.example.fucknotes.document.CharFormat.Companion.OBJECT
import com.example.fucknotes.document.formats.DocxFixtures.paragraphs
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class MarkdownTest {
    private fun read(text: String) = MarkdownDocument.read(text)
    private fun one(text: String) = read(text).paragraphs.single()
    /** The text with its formatting as "[words:what]". */
    private fun marked(text: String): String = buildString {
        one(text).runs { run, f ->
            val marks = listOfNotNull("b".takeIf { f.bold == true }, "i".takeIf { f.italic == true }, "s".takeIf { f.strike == true }, "c".takeIf { f.font != null }, f.link?.let { "->$it" }, f.equation?.let { "=$it" }).joinToString("")
            append(if (marks.isEmpty()) run else "[$run:$marks]")
        }
    }

    @Test fun emphasisFollowsCommonMark() {
        assertEquals("[a:b] [b:i] [c:s]", marked("**a** *b* ~~c~~"))
        assertEquals("[a :b][b:bi][ c:b]", marked("**a *b* c**"))
        assertEquals("[ab:bi]", marked("***ab***"))
        assertEquals("a * b * c, snake_case_name, 2*3*4".replace("2*3*4", "2[3:i]4"), marked("a * b * c, snake_case_name, 2*3*4"))
        assertEquals("**not closed", marked("**not closed"))
        assertEquals("*[a:i]", marked("**a*"))
        assertEquals("[a:i][b:b]", marked("*a***b**"))
        assertEquals("*x* and [a*b:c]", marked("\\*x\\* and `a*b`"))
    }

    @Test fun linksPicturesAndAddresses() {
        assertEquals("[text:->http://a.example/b(c)] [ref:b->/x] [https://y.example/z:->https://y.example/z].", marked("[text](http://a.example/b(c) \"t\") [**ref**][r] https://y.example/z.\n\n[r]: /x"))
        assertEquals("[x] and [a]", one("[x] and [a]").text)
        assertEquals("[a@b.example:->mailto:a@b.example]", marked("<a@b.example>"))
        assertNull(one("[x](javascript:alert(1))").spans.firstOrNull())
        val png = picture()
        val read = MarkdownDocument.read("before ![An *alt*](img/a.png) after\n\n![gone](b.png)") { if (it == "img/a.png") png else null }
        assertEquals(listOf("before", null, "after", "gone"), read.document.blocks.map { (it as? Paragraph)?.text?.trim() })
        assertEquals("An alt", (read.document.blocks[1] as ImageBlock).alt)
        assertEquals(1, read.warnings.size); assertEquals(1, read.media.size)
    }

    @Test fun blocks() {
        val read = read("""
            ---
            title: "Plan"
            ---
            Setext
            ===
            ## Two ##
            line one
            line two  
            hard

            > quoted
            going on
            >
            > again

            > [!WARNING]
            > Careful

            ```kotlin
            fun a() {

              b
            }
            ```
            ***
                indented

            <div style="page-break-after: always"></div>

            ${'$'}${'$'}
            x^2
            ${'$'}${'$'}
            <!-- not shown -->
            | A | B |
            |---|:-:|
            | 1 \| 2 | `x` |
            | short |
        """.trimIndent())
        assertEquals("Plan", read.title)
        val blocks = read.document.blocks
        assertEquals(
            listOf("Heading 1:Setext", "Heading 2:Two", "Normal:line one line two\nhard", "Quote:quoted going on", "Quote:again", "Callout:Warning", "Callout:Careful", "Code:fun a() {", "Code:", "Code:  b", "Code:}", "DividerBlock", "Code:indented", "PageBreakBlock", "Normal:$OBJECT", "TableBlock"),
            blocks.map { if (it is Paragraph) "${it.format.style}:${it.text}" else it::class.simpleName },
        )
        val table = blocks.last() as TableBlock
        assertEquals(listOf("A", "B", "1 | 2", "x", "short", ""), table.rows.flatMap { it.cells }.map { it.blocks.single().text })
        assertTrue(table.rows[0].header); assertEquals(Align.CENTER, table.rows[1].cells[1].blocks[0].format.align)
    }

    @Test fun lists() {
        val read = read("- a\n  more\n\n  second\n- b\n  1. x\n  2. y\n- [ ] open\n- [x] done\n\n5) five\n6) six\n\ntext 1. not")
        val items = read.paragraphs.map { p -> p.text to p.format.list?.let { "${it.kind}${it.level}${it.marker ?: ""}${it.startAt ?: ""}${it.checked}" } }
        assertEquals(listOf("a more" to "BULLET0false", "second" to null, "b" to "BULLET0false", "x" to "NUMBER11.false", "y" to "NUMBER11.false", "open" to "CHECK0false", "done" to "CHECK0true", "five" to "NUMBER01)5false", "six" to "NUMBER01)false", "text 1. not" to null), items)
        assertEquals(36f, read.paragraphs[1].format.indentStart)
    }

    @Test fun footnotesAndHeadingLinks() {
        val read = read("See[^n] and [up](#my-head--1).\n\n# My head & 1\n\n[^n]: The *note*\n    goes on\n\n[^unused]: x")
        val p = read.paragraphs[0]
        assertEquals("The note goes on", read.document.footnotes.getValue(p.spans[0].format.footnote!!).single().text)
        assertEquals(1, read.document.footnotes.size)
        assertEquals("#" + read.paragraphs[1].id, p.spans[1].format.link)
    }

    /** Whether a space between two bold words is bold cannot be seen. */
    private fun settled(block: Block): Block = if (block !is Paragraph) block else TextBuilder().apply {
        block.runs { text, format -> for (c in text) append(c.toString(), if (c == ' ') CharFormat.Plain else format) }
    }.build(block.format).copy(id = block.id)

    private fun check(document: RichDocument, message: String = "") {
        val text = MarkdownDocument.write(document)
        val back = read(text).document.canonical().blocks.map(::settled)
        val expected = document.canonical().blocks.map(::settled)
        for (i in expected.indices) assertEquals("$message block $i of\n$text", expected[i], back.getOrNull(i))
        assertEquals("$message\n$text", expected.size, back.size)
    }

    /** Text full of signs, with every mix of the formatting Markdown knows. */
    @Test fun awkwardTextComesBack() {
        val random = Random(11)
        val words = listOf("a", "b*c", "_d_", "`e`", "[f](g)", "<b>", "#", "1.", "-", "+", ">", "|", "~x~", "\\", "&amp;", "$5", "http://x.example", "!", "é", "(z)", "\"q\"", "=", "**")
        repeat(400) { round ->
            val text = TextBuilder()
            repeat(random.nextInt(1, 6)) {
                val run = (1..random.nextInt(1, 4)).joinToString(" ") { words.random(random) }
                val format = CharFormat(bold = true.takeIf { random.nextInt(4) == 0 }, italic = true.takeIf { random.nextInt(4) == 0 }, strike = true.takeIf { random.nextInt(8) == 0 },
                    underline = Underline.SINGLE.takeIf { random.nextInt(8) == 0 }, link = "https://l.example/(a)".takeIf { random.nextInt(8) == 0 }, font = "Cousine".takeIf { random.nextInt(8) == 0 })
                if (!text.isEmpty && random.nextBoolean()) text.append(" ", CharFormat.Plain)
                text.append(run, format)
            }
            check(RichDocument(blocks = listOf(text.build(), Paragraph(text = "end"))), "round $round")
        }
    }

    @Test fun structuresComeBack() {
        fun item(text: String, kind: ListKind, level: Int, list: String, start: Int? = null, marker: String? = null, checked: Boolean = false) = Paragraph(text = text, format = ParagraphFormat(list = ListItem(kind, level, list, marker, start, checked)))
        check(RichDocument(blocks = listOf(
            Paragraph(text = "Head", format = ParagraphFormat("Heading 2")), item("one", ListKind.NUMBER, 0, "a", 3), item("deep", ListKind.BULLET, 1, "a"), item("deeper", ListKind.CHECK, 2, "a", checked = true), item("two", ListKind.NUMBER, 0, "a"),
            item("other", ListKind.BULLET, 0, "b"), item("third", ListKind.BULLET, 0, "c"), Paragraph(text = "Text", format = ParagraphFormat("Quote")), Paragraph(text = "Note", format = ParagraphFormat("Callout")),
            Paragraph(text = "```", format = ParagraphFormat("Code")), Paragraph(text = "", format = ParagraphFormat("Code")), Paragraph(text = "  x", format = ParagraphFormat("Code")), DividerBlock(id = "d"), PageBreakBlock(),
            Paragraph(text = "$OBJECT", spans = listOf(Span(0, 1, CharFormat(equation = "x^2"))), format = ParagraphFormat(align = Align.CENTER)), Paragraph(text = "in $OBJECT line", spans = listOf(Span(3, 4, CharFormat(equation = "y_1")))),
        )))
    }

    @Test fun tablesPicturesAndContentsAreWritten() {
        fun cell(text: String, span: Int = 1, down: Int = 1) = TableCell(blocks = listOf(Paragraph(text = text)), columnSpan = span, rowSpan = down)
        val text = MarkdownDocument.write(RichDocument(blocks = listOf(ContentsBlock(), Paragraph(text = "A & B", format = ParagraphFormat("Heading 1")), Paragraph(text = "Sub", format = ParagraphFormat("Heading 2")),
            TableBlock(columns = listOf(1f, 1f), rows = listOf(TableRow(listOf(cell("wide|", span = 2))), TableRow(listOf(cell("tall", down = 2), cell("x"))), TableRow(listOf(cell("y"))))),
            ImageBlock(sha256 = "ab", extension = "png", width = 1f, height = 1f, alt = "Alt", caption = "Cap"))))
        assertEquals("**Contents**\n\n- [A & B](#a--b)\n  - [Sub](#sub)\n\n# A & B\n\n## Sub\n\n| wide\\| |  |\n| --- | --- |\n| tall | x |\n|  | y |\n\n![Alt](ab.png)\n\n*Cap*\n", text)
    }

    @Test fun nothingBreaksIt() {
        val random = Random(3)
        val pieces = listOf("*", "_", "`", "[", "]", "(", ")", "!", "<", ">", "#", "-", "1. ", "|", "\n", "\n\n", "    ", "$", "\\", "&", "~~", "^", ":", "x", " ", "```", "<div>", "[^1]", "[^1]: ")
        repeat(3000) { read((1..random.nextInt(40)).joinToString("") { pieces.random(random) }) }
        read("> ".repeat(3000) + "x"); read("- ".repeat(3000) + "x"); read("[".repeat(20_000)); read("*a ".repeat(5_000)); read("`".repeat(20_000))
    }
}
