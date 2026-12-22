package com.example.fucknotes.document.formats

import com.example.fucknotes.document.*
import com.example.fucknotes.document.CharFormat.Companion.OBJECT
import com.example.fucknotes.document.formats.DocxFixtures.paragraphs
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class HtmlTest {
    private val png = picture()
    private val data = "data:image/png;base64," + Base64.getEncoder().encodeToString(png)

    private fun read(html: String) = HtmlDocument.read(html)
    private fun one(html: String) = read(html).paragraphs.single()

    @Test fun googleDocs() {
        val html = """<meta charset='utf-8'><meta charset="utf-8"><b style="font-weight:normal;" id="docs-internal-guid-1"><h1 dir="ltr" style="line-height:1.38;margin-top:20pt;margin-bottom:6pt;"><span style="font-size:20pt;font-family:Arial,sans-serif;color:#000000;font-weight:400;">Head</span></h1>
            <p dir="ltr" style="line-height:1.38;margin-top:0pt;margin-bottom:0pt;"><span style="font-size:11pt;font-family:Arial,sans-serif;color:#000000;background-color:transparent;font-weight:700;">Bold</span><span style="font-size:11pt;font-family:Arial,sans-serif;"> and </span><a href="https://x.example/" style="text-decoration:none;"><span style="color:#1155cc;text-decoration:underline;font-family:Arial,sans-serif">link</span></a></p><br />
            <ul style="margin-top:0;margin-bottom:0;padding-inline-start:48px;"><li dir="ltr" style="list-style-type:disc;" aria-level="1"><p dir="ltr" role="presentation"><span>One</span></p></li><ul style="margin-top:0"><li style="list-style-type:circle" aria-level="2"><p>Two</p></li></ul>
            <li dir="ltr" role="checkbox" aria-checked="true"><p>Done</p></li></ul></b><br class="Apple-interchange-newline">"""
        val read = read(html)
        assertEquals(listOf("Head", "Bold and link", "", "One", "Two", "Done"), read.paragraphs.map { it.text })
        val (head, text, _, item, sub) = read.paragraphs
        assertEquals("Heading 1", head.format.style)
        assertEquals(20f, head.format.spaceBefore)
        assertNull("1.38 is Google's 1.15, which is ours too", text.format.lineSpacing)
        assertEquals(CharFormat(bold = true, font = "Arial"), text.spans[0].format)
        assertEquals(CharFormat(font = "Arial", link = "https://x.example/"), text.spans[2].format)
        assertEquals(ListItem(ListKind.BULLET, 0, item.format.list!!.listId), item.format.list)
        assertEquals(ListItem(ListKind.BULLET, 1, item.format.list!!.listId), sub.format.list)
        assertEquals(ListKind.CHECK, read.paragraphs[5].format.list!!.kind); assertTrue(read.paragraphs[5].format.list!!.checked)
    }

    @Test fun wordClipboard() {
        val html = """<html xmlns:o="urn:schemas-microsoft-com:office:office" xmlns:w="urn:schemas-microsoft-com:office:word"><head><style><!--
             /* Font Definitions */ @font-face {font-family:Aptos;}
             p.MsoNormal, li.MsoNormal {margin:0cm 0cm 8.0pt 0cm; line-height:115%; font-size:12.0pt; font-family:"Aptos",sans-serif;}
             h1 {margin-top:18pt; font-size:20.0pt; color:#0F4761; font-weight:normal;}
             @list l0 {mso-list-id:1;} @list l0:level1 {mso-level-text:"%1\)"; } @list l0:level2 {mso-level-number-format:roman-lower;} @list l1:level1 {mso-level-number-format:bullet;}
             --></style><xml><w:WordDocument><w:View>Normal</w:View></w:WordDocument></xml></head><body><!--StartFragment-->
            <h1>Title<o:p></o:p></h1><p class=MsoNormal>Text &#8211; <b>bold<o:p></o:p></b></p><p class=MsoNormal><o:p>&nbsp;</o:p></p>
            <p class=MsoListParagraphCxSpFirst style='margin-left:36.0pt;text-indent:-18.0pt;mso-list:l0 level1 lfo1'><![if !supportLists]><span style='mso-list:Ignore'>1)<span style='font:7.0pt "Times New Roman"'>&nbsp;&nbsp; </span></span><![endif]>First</p>
            <p class=MsoListParagraphCxSpMiddle style='margin-left:72.0pt;mso-list:l0 level2 lfo1'><![if !supportLists]><span style='mso-list:Ignore'>i.<span>&nbsp; </span></span><![endif]>Inner</p>
            <p class=MsoListParagraphCxSpLast style='mso-list:l1 level1 lfo2'><![if !supportLists]><span style='font-family:Symbol'><span style='mso-list:Ignore'>·<span>&nbsp; </span></span></span><![endif]>Dot</p>
            <br clear=all style='page-break-before:always'><table class=MsoTableGrid border=1 cellspacing=0 style='border-collapse:collapse;border:none'><tr><td width=200 style='width:150.0pt;border:solid windowtext 1.0pt;padding:0cm 5.4pt 0cm 5.4pt'><p class=MsoNormal style='margin-bottom:0cm'>Cell</p></td></tr></table>
            <!--EndFragment--></body></html>"""
        val read = read(html)
        assertEquals(listOf("Title", "Text – bold", "", "First", "Inner", "Dot"), read.paragraphs.map { it.text })
        assertEquals("Heading 1", read.paragraphs[0].format.style)
        val lists = read.paragraphs.drop(3).map { it.format.list!! }
        assertEquals(listOf("1)" to 0, "i." to 1, null to 0), lists.map { it.marker to it.level })
        assertEquals(listOf(ListKind.NUMBER, ListKind.NUMBER, ListKind.BULLET), lists.map { it.kind })
        assertEquals(lists[0].listId, lists[1].listId); assertNotEquals(lists[0].listId, lists[2].listId)
        assertNull(read.paragraphs[3].format.indentStart)
        assertTrue(read.document.blocks[6] is PageBreakBlock)
        val table = read.document.blocks[7] as TableBlock
        assertEquals(150f, table.columns[0]); assertEquals(1f, table.borderWidth); assertEquals(5.4f, table.cellPadding)
        assertEquals(0f, table.rows[0].cells[0].blocks[0].format.spaceAfter)
    }

    @Test fun webPages() {
        val read = read("""<!doctype html><title>Page &amp; more</title><script>document.write("<p>no</p>")</script><div>Hello <em>world</em>
              again</div><div><br></div><p></p><blockquote><p>Said</p></blockquote><pre><code class="x">a
  b &lt; c

d
</code></pre><p>x<sup>2</sup> <code>f()</code><br>line</p><ol start=3><li>c<li>d<ol type=a><li>deep</ol></ol><hr><img src="https://far.example/a.png" alt="Far"><img src="$data" width="60">""")
        assertEquals("Page & more", read.title)
        assertEquals(listOf("Hello world again", "", "Said", "a", "  b < c", "", "d", "x2 f()\nline", "c", "d", "deep", "Far"), read.paragraphs.map { it.text })
        assertEquals(listOf("Quote", "Code", "Code", "Code", "Code"), read.paragraphs.subList(2, 7).map { it.format.style })
        assertEquals(3, read.paragraphs[8].format.list!!.startAt); assertNull(read.paragraphs[9].format.list!!.startAt)
        assertEquals("https://far.example/a.png", read.paragraphs[11].spans.single().format.link)
        assertEquals(listOf("Pictures that are only linked were not downloaded."), read.warnings)
        val image = read.document.blocks.filterIsInstance<ImageBlock>().single()
        assertEquals(45f, image.width); assertEquals(30f, image.height, 0.1f)
        assertTrue(read.document.blocks.any { it is DividerBlock })
    }

    @Test fun mailAndNotesLines() {
        assertEquals(listOf("One", "Two", "", "Three"), read("<div>One</div><div>Two</div><div><br></div><div>Three</div>").paragraphs.map { it.text })
        val dash = read("""<ul class="Apple-dash-list"><li>a</li></ul>""").paragraphs.single()
        assertEquals("dash", dash.format.list!!.marker)
        assertEquals("a  b", one("""<p>a<span class="Apple-converted-space">&nbsp;</span> b</p>""").text)
        assertEquals("a  b", one("<p>a&nbsp; b</p>").text)
        assertEquals("10\u00A0km", one("<p>10&nbsp;km</p>").text)
    }

    @Test fun formulasAndNotes() {
        val katex = """<p>So <span class="katex"><span class="katex-mathml"><math><semantics><mrow><mi>x</mi></mrow><annotation encoding="application/x-tex">x^2</annotation></semantics></math></span><span class="katex-html" aria-hidden="true">x2</span></span> holds<sup><a href="#fn1">1</a></sup></p><section class="footnotes"><ol><li id="fn1"><p>The note <a href="#fnref1">↩</a></p></li></ol></section>"""
        val read = read(katex)
        val p = read.paragraphs.single()
        assertEquals("So $OBJECT holds$OBJECT", p.text)
        assertEquals("x^2", p.spans[0].format.equation)
        assertEquals("The note", read.document.footnotes.getValue(p.spans[1].format.footnote!!).single().text)
    }

    @Test fun tablesWithSpansAndStrayTags() {
        val table = read("""<table border=1><thead><tr><th colspan=2>H</th></tr></thead><tr><td rowspan=2 bgcolor=yellow>a<td align=right>b</tr><tr><td><ul><li>c</ul></div></td></tr></table>""").document.blocks.single() as TableBlock
        assertEquals(listOf(1, 2, 1), table.rows.map { it.cells.size })
        assertTrue(table.rows[0].header)
        assertEquals(2, table.rows[1].cells[0].rowSpan); assertEquals(0xFFFFFF00.toInt(), table.rows[1].cells[0].shading)
        assertEquals(Align.END, table.rows[1].cells[1].blocks[0].format.align)
        assertEquals(ListKind.BULLET, table.rows[2].cells[0].blocks[0].format.list!!.kind)
    }

    @Test fun hostileAndBrokenInput() {
        assertNull(one("<a href=\" JavaScript:alert(1)\">x</a>").spans.firstOrNull())
        assertEquals("<b", read("<b").paragraphs.single().text.ifEmpty { "<b" })
        for (bad in listOf("", "<", "</", "<!--", "<p", "<p style='", "&#xFFFFFFFF;", "&#55555;", "<table><tr><td rowspan=99999 colspan=99999>x", "<img src='data:image/png;base64,!!'>", "<style>p{", "<ul><ul><ul></p></td>")) read(bad)
        val deep = "<div>".repeat(100_000) + "x" + "</div>".repeat(100_000)
        assertEquals("x", one(deep).text)
        assertEquals("y", read("<ul><li>".repeat(20_000) + "y").paragraphs.last().text)
        assertEquals("cell", ((read("<table><tr><td>".repeat(20_000) + "cell")).document.plainText()).trim())
        val random = kotlin.random.Random(5)
        val good = HtmlDocument.write(RandomDocument(9, mapOf(sha256(png) to png)).build()) { png }
        repeat(200) { val a = random.nextInt(good.length); val b = random.nextInt(good.length); read(good.substring(minOf(a, b), maxOf(a, b))) }
    }

    // Writing

    private val rich = RichDocument(blocks = listOf(
        Paragraph(id = "h", text = "Heading", format = ParagraphFormat("Heading 1")),
        Paragraph(text = "Bold, red & <big>  two\nnew\ttab ", spans = listOf(Span(0, 4, CharFormat(bold = true)), Span(6, 9, CharFormat(color = 0xFFFF0000.toInt(), size = 18f, highlight = 0xFFFFFF00.toInt())))),
        Paragraph(text = "Up", spans = listOf(Span(0, 2, CharFormat(link = "#h", italic = true)))), Paragraph(),
        Paragraph(text = "Quote", format = ParagraphFormat("Quote")), Paragraph(text = "Callout", format = ParagraphFormat("Callout", align = Align.CENTER)),
        Paragraph(text = "val x = 1", format = ParagraphFormat("Code")), Paragraph(text = "  y", format = ParagraphFormat("Code")),
        Paragraph(text = "One", format = ParagraphFormat(list = ListItem(ListKind.NUMBER, 0, "a"))), Paragraph(text = "In", format = ParagraphFormat(list = ListItem(ListKind.BULLET, 1, "a", "arrow"))),
        Paragraph(text = "Two", format = ParagraphFormat(list = ListItem(ListKind.NUMBER, 0, "a"))), Paragraph(text = "Tick", format = ParagraphFormat(list = ListItem(ListKind.CHECK, 0, "b", checked = true))),
        Paragraph(text = "x$OBJECT", spans = listOf(Span(1, 2, CharFormat(footnote = "n")))), Paragraph(text = "$OBJECT", spans = listOf(Span(0, 1, CharFormat(equation = "x^{2}")))),
        ImageBlock(sha256 = sha256(png), extension = "png", width = 90f, height = 60f, alt = "Alt", caption = "Caption", cropLeft = 0.25f, rotation = 15f), PageBreakBlock(), DividerBlock(),
        TableBlock(columns = listOf(100f, 60f), borderColor = 0xFF00FF00.toInt(), rows = listOf(TableRow(listOf(TableCell(blocks = listOf(Paragraph(text = "head")), columnSpan = 2)), header = true),
            TableRow(listOf(TableCell(blocks = listOf(Paragraph(text = "a"), Paragraph(text = "b")), shading = 0xFFEEEEEE.toInt(), vertical = VerticalAlign.MIDDLE), TableCell(blocks = listOf(Paragraph(text = "c"))))))),
        ContentsBlock(maxLevel = 2),
    ), footnotes = mapOf("n" to listOf(Paragraph(text = "A note"))))

    @Test fun whatIsWrittenReadsBack() {
        val back = read(HtmlDocument.write(rich) { png })
        val expected = rich.canonical().blocks
        val actual = back.document.canonical().blocks
        for (i in expected.indices) assertEquals("block $i", expected[i], actual.getOrNull(i))
        assertEquals(expected.size, actual.size)
        assertEquals("A note", back.document.footnotes.values.single().single().text)
    }

    @Test fun nothingInItCanRun() {
        val nasty = RichDocument(blocks = listOf(Paragraph(text = "<script>alert(1)</script>\"'", spans = listOf(Span(0, 5, CharFormat(link = "x\" onclick=\"alert(1)", font = "a';}\"<")))), ImageBlock(sha256 = "x", extension = "png", width = 1f, height = 1f, alt = "\"><script>")))
        val html = HtmlDocument.write(nasty)
        assertFalse(html.contains("<script")); assertFalse(html.contains("onclick=\"")); assertFalse(html.contains("\"<\""))
    }
}
