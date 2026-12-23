package com.example.fucknotes.document.formats

import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.DocumentCodec
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.Span
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.TableCell
import com.example.fucknotes.document.TableRow
import com.example.fucknotes.document.code.CodeColors
import com.example.fucknotes.document.code.CodeToken
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import org.junit.Assert.*
import org.junit.Test

/** Blocks of code in every kind of file: lines, languages and the colours nobody picked. */
class CodeFilesTest {
    private fun code(language: String?, vararg lines: String) = lines.map { Paragraph(text = it, format = ParagraphFormat("Code", code = language)) }
    private val own = Paragraph(text = "val red = 1", spans = listOf(Span(4, 7, CharFormat(color = 0xFFFF0000.toInt()))), format = ParagraphFormat("Code", code = "kotlin"))
    private val document = RichDocument(blocks = listOf(Paragraph(text = "Above")) +
        code("kotlin", "", "fun a() {", "    return \"<b>  &\" /* x", "\t*/ }") + own + Paragraph(text = "Between") +
        code(null, "npm install -g x", "") + code("bash", "ls") + code(null, "{\"a\": 1}") + code("objective-c", "@end") + Paragraph(text = "Below"))
    private val inTable = document.copy(blocks = document.blocks + TableBlock(columns = listOf(200f), rows = listOf(TableRow(listOf(TableCell(blocks = code("sql", "SELECT 1", "FROM a")))))) + Paragraph())

    /** Style, language, words and formatting of every line. */
    private fun RichDocument.lines(): List<Any> = blocks.flatMap { block ->
        when (block) {
            is Paragraph -> listOf(listOf(block.format, block.text, block.spans))
            is TableBlock -> block.rows.flatMap { row -> row.cells.flatMap { cell -> cell.blocks.map { listOf(it.format.style, it.format.code, it.text, it.spans) } } }
            else -> emptyList()
        }
    }

    private fun RichDocument.word(): ByteArray = ByteArrayOutputStream().also { Docx.write(this, "T", "A", { null }, it) }.toByteArray()
    private fun ByteArray.part(name: String): String = ZipInputStream(inputStream()).use { zip ->
        generateSequence { zip.nextEntry }.first { it.name == name }
        zip.readBytes().decodeToString()
    }
    private fun hex(token: CodeToken) = "%06X".format(CodeColors.of(token) and 0xFFFFFF)

    @Test fun wordKeepsBlocksAndTheirLanguages() {
        val bytes = inTable.word()
        val back = Docx.read(ByteArrayInputStream(bytes))
        assertEquals(inTable.lines(), back.document.lines())
        assertEquals(emptyMap<String, Any>(), back.document.styles)
        assertEquals(emptyList<String>(), back.warnings)
        val body = bytes.part("word/document.xml")
        assertTrue("keywords are coloured in Word", body.contains("w:val=\"${hex(CodeToken.KEYWORD)}\""))
        assertTrue("the box has room around the text", bytes.part("word/styles.xml").contains("w:space=\"14\""))
    }

    @Test fun theWebKeepsBlocksAndTheirLanguages() {
        val html = HtmlDocument.write(inTable)
        assertEquals(inTable.lines(), HtmlDocument.read(html).document.lines())
        assertTrue(html.contains("<pre data-style=\"Code\" data-code=\"kotlin\""))
        assertTrue(html.contains("color:#${hex(CodeToken.STRING)}", ignoreCase = true))
    }

    @Test fun lineBreaksAndIndentsInCodeStay() {
        val odd = RichDocument(blocks = listOf(Paragraph(text = "a\n  b", format = ParagraphFormat("Code", code = "text")), Paragraph(text = "c", format = ParagraphFormat("Code", indentStart = 40f, code = "text")), Paragraph(text = "end")))
        assertEquals(odd.lines(), HtmlDocument.read(HtmlDocument.write(odd)).document.lines())
        assertEquals(odd.lines(), Docx.read(ByteArrayInputStream(odd.word())).document.lines())
    }

    @Test fun markdownFencesNameTheLanguage() {
        val plain = document.copy(blocks = document.blocks.filter { it !== own })
        val text = MarkdownDocument.write(plain)
        assertTrue(text, text.contains("```kotlin\n\nfun a() {\n"))
        assertTrue(text, text.contains("```\nnpm install -g x\n\n```\n\n```bash\nls\n```"))
        assertEquals(plain.lines(), MarkdownDocument.read(text).document.lines())
        fun language(fence: String) = (MarkdownDocument.read("$fence\nx\n```").document.blocks[0] as Paragraph).format.code
        assertEquals("javascript", language("```js {1,3}"))
        assertEquals("python", language("``` py title=\"a\""))
        assertNull(language("```"))
        assertNull(language("```{.x}"))
    }

    @Test fun listingsOfOtherPages() {
        fun read(html: String) = HtmlDocument.read(html).document.blocks.map { (it as Paragraph).let { p -> Triple(p.format.code, p.text, p.spans) } }
        assertEquals(listOf(Triple("javascript", "let a", emptyList<Span>()), Triple("javascript", "  b", emptyList())),
            read("<pre><code class=\"hljs language-js\"><span style=\"color:#fff;background:#000\">let</span> a\n  b\n</code></pre>"))
        assertEquals(listOf(Triple("bash", "ls", emptyList<Span>())), read("<div class=\"highlight highlight-source-shell\"><pre>ls</pre></div>"))
        assertEquals(listOf(Triple(null, "x", emptyList<Span>())), read("<pre>\nx</pre>"))
        assertEquals(listOf(Triple(null, "words", emptyList<Span>())), read("<div class=\"language-js\"><p>words</p></div>"))
    }

    @Test fun documentsWithoutCodeAreStoredAsBefore() {
        val old = RichDocument(blocks = listOf(Paragraph("p", "x", format = ParagraphFormat("Code"))))
        assertFalse(DocumentCodec.encode(old).contains("\"code\""))
        assertEquals(document, DocumentCodec.decode(DocumentCodec.encode(document)))
    }
}
