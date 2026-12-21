package com.example.fucknotes.document.formats

import com.example.fucknotes.document.*
import com.example.fucknotes.document.CharFormat.Companion.OBJECT
import com.example.fucknotes.document.formats.DocxFixtures.file
import com.example.fucknotes.document.formats.DocxFixtures.p
import com.example.fucknotes.document.formats.DocxFixtures.paragraphs
import com.example.fucknotes.document.formats.DocxFixtures.texts
import org.junit.Assert.*
import org.junit.Test

class DocxReadTest {
    private val png = picture()

    // Styles

    private val wordStyles = """<w:styles><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:asciiTheme="minorHAnsi" w:hAnsiTheme="minorHAnsi"/><w:sz w:val="24"/></w:rPr></w:rPrDefault>
        <w:pPrDefault><w:pPr><w:spacing w:after="160" w:line="278" w:lineRule="auto"/></w:pPr></w:pPrDefault></w:docDefaults>
        <w:style w:type="paragraph" w:default="1" w:styleId="Standard"><w:name w:val="Normal"/><w:qFormat/></w:style>
        <w:style w:type="paragraph" w:styleId="berschrift1"><w:name w:val="heading 1"/><w:basedOn w:val="Standard"/><w:next w:val="Standard"/><w:pPr><w:keepNext/><w:spacing w:before="360" w:after="80"/><w:outlineLvl w:val="0"/></w:pPr>
          <w:rPr><w:rFonts w:asciiTheme="majorHAnsi" w:hAnsiTheme="majorHAnsi"/><w:color w:val="0F4761" w:themeColor="accent1" w:themeShade="BF"/><w:sz w:val="40"/></w:rPr></w:style>
        <w:style w:type="paragraph" w:customStyle="1" w:styleId="Fancy"><w:name w:val="Fancy One"/><w:basedOn w:val="berschrift1"/><w:rPr><w:b/><w:color w:themeColor="accent2"/></w:rPr></w:style>
        <w:style w:type="paragraph" w:customStyle="1" w:styleId="Loner"><w:name w:val="Loner"/><w:rPr><w:sz w:val="24"/></w:rPr></w:style>
        <w:style w:type="character" w:styleId="Strong"><w:name w:val="Strong"/><w:rPr><w:b/></w:rPr></w:style>
        <w:style w:type="paragraph" w:styleId="ListParagraph"><w:name w:val="List Paragraph"/><w:basedOn w:val="Standard"/><w:pPr><w:ind w:left="720"/><w:contextualSpacing/></w:pPr></w:style></w:styles>"""
    private val theme = """<a:theme><a:themeElements><a:clrScheme name="x"><a:dk1><a:sysClr val="windowText" lastClr="000000"/></a:dk1><a:accent1><a:srgbClr val="156082"/></a:accent1><a:accent2><a:srgbClr val="E97132"/></a:accent2></a:clrScheme>
        <a:fontScheme name="x"><a:majorFont><a:latin typeface="Aptos Display"/></a:majorFont><a:minorFont><a:latin typeface="Aptos"/></a:minorFont></a:fontScheme></a:themeElements></a:theme>"""

    private fun word(body: String, vararg more: Pair<String, Any>, rels: List<String> = emptyList()) =
        file(body, "styles.xml" to wordStyles, *more, "theme1.xml" to theme, rels = rels + "t theme theme1.xml").readDocx()

    @Test fun stylesComeThroughInheritanceThemeAndLanguage() {
        val read = word(p("Kopf", "<w:pStyle w:val=\"berschrift1\"/>") + p("Fancy", "<w:pStyle w:val=\"Fancy\"/>") + p("Plain"))
        val normal = read.document.style("Normal")
        assertEquals("Aptos", normal.char.font)
        assertEquals(12f, normal.char.size)
        assertEquals(1.158f, normal.paragraph.lineSpacing)
        assertEquals("Heading 1", read.paragraphs[0].format.style)
        val head = read.document.style("Heading 1")
        assertEquals(1, head.outline)
        assertEquals("Aptos Display", head.char.font)
        assertEquals(0xFF0F4761.toInt(), head.char.color)
        assertEquals("Normal", head.next)
        val fancy = read.document.style("Fancy One")
        assertEquals(CharFormat(bold = true, font = "Aptos Display", size = 20f, color = 0xFFE97132.toInt()), fancy.char)
        assertEquals(18f, fancy.paragraph.spaceBefore)
        assertEquals("Normal", read.paragraphs[2].format.style)
        assertEquals(emptyList<Span>(), read.paragraphs[2].spans)
        // A style that is based on nothing still looks as in Word, although here everything stands on Normal.
        assertEquals("Aptos", read.document.baseChar(read.paragraphs[0].copy(format = ParagraphFormat("Loner"))).font)
    }

    @Test fun characterStylesToggleAgainstTheParagraphStyle() {
        val read = word("<w:p><w:pPr><w:pStyle w:val=\"Fancy\"/></w:pPr><w:r><w:rPr><w:rStyle w:val=\"Strong\"/></w:rPr><w:t>not bold</w:t></w:r></w:p>" + p("bold", rPr = "<w:rStyle w:val=\"Strong\"/>"))
        assertEquals(false, read.paragraphs[0].spans.single().format.bold)
        assertEquals(true, read.paragraphs[1].spans.single().format.bold)
    }

    // Lists

    private val numbering = """<w:numbering><w:abstractNum w:abstractNumId="0"><w:multiLevelType w:val="hybridMultilevel"/>
        <w:lvl w:ilvl="0"><w:start w:val="1"/><w:numFmt w:val="decimal"/><w:lvlText w:val="%1."/><w:lvlJc w:val="left"/><w:pPr><w:ind w:left="720" w:hanging="360"/></w:pPr></w:lvl>
        <w:lvl w:ilvl="1"><w:start w:val="1"/><w:numFmt w:val="lowerLetter"/><w:lvlText w:val="%2)"/><w:pPr><w:ind w:left="1440" w:hanging="360"/></w:pPr></w:lvl></w:abstractNum>
        <w:abstractNum w:abstractNumId="1"><w:lvl w:ilvl="0"><w:numFmt w:val="bullet"/><w:lvlText w:val="&#xF0B7;"/><w:pPr><w:ind w:left="360" w:hanging="360"/></w:pPr><w:rPr><w:rFonts w:ascii="Symbol" w:hAnsi="Symbol"/></w:rPr></w:lvl>
        <w:lvl w:ilvl="1"><w:numFmt w:val="bullet"/><w:lvlText w:val="&#xF0D8;"/><w:rPr><w:rFonts w:ascii="Wingdings" w:hAnsi="Wingdings"/></w:rPr></w:lvl></w:abstractNum>
        <w:abstractNum w:abstractNumId="2"><w:lvl w:ilvl="0"><w:numFmt w:val="bullet"/><w:lvlText w:val="☐"/></w:lvl></w:abstractNum>
        <w:num w:numId="1"><w:abstractNumId w:val="0"/></w:num><w:num w:numId="2"><w:abstractNumId w:val="1"/></w:num>
        <w:num w:numId="3"><w:abstractNumId w:val="0"/><w:lvlOverride w:ilvl="0"><w:startOverride w:val="7"/></w:lvlOverride></w:num><w:num w:numId="4"><w:abstractNumId w:val="2"/></w:num></w:numbering>"""

    private fun item(text: String, num: Int, level: Int = 0, more: String = "") = p(text, "<w:pStyle w:val=\"ListParagraph\"/><w:numPr><w:ilvl w:val=\"$level\"/><w:numId w:val=\"$num\"/></w:numPr>$more")

    @Test fun listsHaveKindLevelMarkerAndStart() {
        val read = word(item("one", 1) + item("sub", 1, 1) + item("seven", 3) + item("eight", 3) + item("dot", 2) + item("arrow", 2, 1) + item("todo", 4) + item("none", 0), "numbering.xml" to numbering)
        val lists = read.paragraphs.map { it.format.list }
        assertEquals(listOf(ListKind.NUMBER, ListKind.NUMBER, ListKind.NUMBER, ListKind.NUMBER, ListKind.BULLET, ListKind.BULLET, ListKind.CHECK, null), lists.map { it?.kind })
        assertEquals(listOf(null, null, 7, null, null, null, null, null), lists.map { it?.startAt })
        assertEquals("numbers that share a definition count on", lists[0]!!.listId, lists[2]!!.listId)
        assertEquals("arrow", lists[5]!!.marker)
        // The usual indent is the list's own; another one is kept.
        assertNull(read.paragraphs[0].format.indentStart)
        assertEquals(18f, read.paragraphs[4].format.indentStart)
        assertEquals("Normal", read.paragraphs[0].format.style)
    }

    @Test fun checklistsAndPictureShapesAsLibreOfficeWritesThem() {
        val none = "<w:numbering><w:abstractNum w:abstractNumId=\"0\"><w:lvl w:ilvl=\"0\"><w:numFmt w:val=\"none\"/><w:lvlText w:val=\"%1\"/></w:lvl></w:abstractNum><w:num w:numId=\"1\"><w:abstractNumId w:val=\"0\"/></w:num></w:numbering>"
        val box = "<w:sdt><w:sdtPr><w14:checkbox><w14:checked w14:val=\"1\"/></w14:checkbox></w:sdtPr><w:sdtContent><w:r/><w:r><w:t>☒</w:t></w:r></w:sdtContent></w:sdt>"
        val shape = "<w:p><w:r><mc:AlternateContent><mc:Choice Requires=\"wps\"><w:drawing><wp:inline><wp:extent cx=\"1270000\" cy=\"1270000\"/><a:graphic><a:graphicData><wps:wsp><wps:spPr><a:prstGeom prst=\"roundRect\"/><a:blipFill><a:blip r:embed=\"i\"/></a:blipFill></wps:spPr></wps:wsp></a:graphicData></a:graphic></wp:inline></w:drawing></mc:Choice><mc:Fallback><w:pict><v:roundrect/></w:pict></mc:Fallback></mc:AlternateContent></w:r></w:p>"
        val read = word("<w:p><w:pPr><w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"1\"/></w:numPr></w:pPr>$box<w:r><w:tab/><w:t>Bought</w:t></w:r></w:p>$shape", "numbering.xml" to none, "media/image1.png" to png, rels = listOf("i image media/image1.png"))
        assertEquals("Bought", read.paragraphs[0].text)
        assertEquals(true, read.paragraphs[0].format.list?.checked)
        assertEquals(100f, read.document.blocks.filterIsInstance<ImageBlock>().single().width)
        assertEquals(emptyList<String>(), read.warnings)
    }

    // Word's parts

    @Test fun fieldsLinksAndTableOfContents() {
        fun field(code: String, result: String) = "<w:r><w:fldChar w:fldCharType=\"begin\"/></w:r><w:r><w:instrText xml:space=\"preserve\"> ${escape(code)} </w:instrText></w:r><w:r><w:fldChar w:fldCharType=\"separate\"/></w:r><w:r><w:t>$result</w:t></w:r><w:r><w:fldChar w:fldCharType=\"end\"/></w:r>"
        val read = word(
            "<w:p><w:r><w:fldChar w:fldCharType=\"begin\"/></w:r><w:r><w:instrText> TOC \\o \"1-2\" \\h </w:instrText></w:r><w:r><w:fldChar w:fldCharType=\"separate\"/></w:r><w:r><w:t>Intro 1</w:t></w:r></w:p>" +
                p("Second 2") + "<w:p><w:r><w:fldChar w:fldCharType=\"end\"/></w:r></w:p>" +
                "<w:p>${field("HYPERLINK \"https://a.example/x y\"", "site")}<w:r><w:t> page </w:t></w:r>${field("PAGE \\* MERGEFORMAT", "3")}<w:fldSimple w:instr=\" NUMPAGES \"><w:r><w:t>9</w:t></w:r></w:fldSimple>${field("SEQ Figure", "4")}</w:p>" +
                "<w:p><w:hyperlink r:id=\"h\"><w:r><w:t>rel</w:t></w:r></w:hyperlink><w:hyperlink w:anchor=\"spot\"><w:r><w:t>in</w:t></w:r></w:hyperlink><w:hyperlink w:anchor=\"nowhere\"><w:r><w:t>out</w:t></w:r></w:hyperlink><w:hyperlink r:id=\"j\"><w:r><w:t>bad</w:t></w:r></w:hyperlink></w:p>" +
                "<w:p><w:bookmarkStart w:id=\"1\" w:name=\"spot\"/><w:r><w:t>Here</w:t></w:r><w:bookmarkEnd w:id=\"1\"/></w:p>",
            rels = listOf("h hyperlink !mailto:a@b.example", "j hyperlink !javascript:alert(1)"),
        )
        assertEquals(ContentsBlock(id = read.document.blocks[0].id, title = "", maxLevel = 2), read.document.blocks[0])
        val (first, second, here) = read.paragraphs
        assertEquals("site page $OBJECT${OBJECT}4", first.text)
        assertEquals("https://a.example/x y", first.spans[0].format.link)
        assertEquals(listOf(Field.PAGE, Field.PAGES), first.spans.mapNotNull { it.format.field })
        assertEquals("relinoutbad", second.text)
        assertEquals(listOf("mailto:a@b.example", "#${here.id}"), second.spans.map { it.format.link })
    }

    @Test fun picturesInlineFloatingAndVml() {
        fun drawing(anchor: Boolean, wrap: String = "") = "<w:r><w:drawing><wp:${if (anchor) "anchor" else "inline"}>" + (if (anchor) "<wp:positionH relativeFrom=\"margin\"><wp:align>right</wp:align></wp:positionH>" else "") +
            "<wp:extent cx=\"1270000\" cy=\"635000\"/>$wrap<wp:docPr id=\"1\" name=\"x\" descr=\"A kite\"/><a:graphic><a:graphicData uri=\"pic\"><pic:pic><pic:blipFill><a:blip r:embed=\"i\"/><a:srcRect l=\"10000\" b=\"25000\"/></pic:blipFill>" +
            "<pic:spPr><a:xfrm rot=\"5400000\"><a:ext cx=\"1270000\" cy=\"635000\"/></a:xfrm></pic:spPr></pic:pic></a:graphicData></a:graphic></wp:${if (anchor) "anchor" else "inline"}></w:drawing></w:r>"
        val read = word(
            "<w:p><w:r><w:t>before</w:t></w:r>${drawing(false)}<w:r><w:t>after</w:t></w:r></w:p><w:p>${drawing(true, "<wp:wrapSquare wrapText=\"bothSides\"/>")}<w:r><w:t>beside</w:t></w:r></w:p>" +
                "<w:p><w:r><w:pict><v:shape style=\"width:60pt;height:0.5in\" alt=\"old\"><v:imagedata r:id=\"i\"/></v:shape></w:pict></w:r></w:p><w:p><w:r><w:pict><v:rect style=\"width:0;height:1.5pt\" o:hr=\"t\" fillcolor=\"#a0a0a0\"/></w:pict></w:r></w:p>",
            "media/image1.png" to png, rels = listOf("i image media/image1.png"),
        )
        val blocks = read.document.blocks
        assertEquals(listOf("before", null, "after", null, "beside", null, null), blocks.map { (it as? Paragraph)?.text })
        val inline = blocks[1] as ImageBlock
        assertEquals(100f, inline.width); assertEquals(50f, inline.height); assertEquals(90f, inline.rotation)
        assertEquals(0.1f, inline.cropLeft); assertEquals(0.75f, inline.cropBottom); assertEquals("A kite", inline.alt)
        assertEquals(ImageWrap.SQUARE_END, (blocks[3] as ImageBlock).wrap)
        assertEquals(36f, (blocks[5] as ImageBlock).height)
        assertEquals(0xFFA0A0A0.toInt(), (blocks[6] as DividerBlock).color)
        assertArrayEquals(png, read.media.values.single().bytes)
    }

    @Test fun whatCannotBeShownIsSaidAndNoTextIsLost() {
        val read = word(
            "<w:p><w:r><w:t>text</w:t></w:r><w:r><mc:AlternateContent><mc:Choice Requires=\"wps\"><w:drawing><wp:anchor><a:graphic><a:graphicData><wps:wsp><wps:txbx><w:txbxContent>${p("in a box")}</w:txbxContent></wps:txbx></wps:wsp></a:graphicData></a:graphic></wp:anchor></w:drawing></mc:Choice>" +
                "<mc:Fallback><w:pict><v:shape><v:textbox><w:txbxContent>${p("in a box")}</w:txbxContent></v:textbox></v:shape></w:pict></mc:Fallback></mc:AlternateContent></w:r></w:p>" +
                "<w:p><w:r><w:drawing><wp:inline><a:graphic><a:graphicData><c:chart xmlns:c=\"http://schemas.openxmlformats.org/drawingml/2006/chart\" r:id=\"x\"/></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>" +
                "<w:p><w:r><w:drawing><wp:inline><wp:docPr descr=\"Vector\"/><a:graphic><a:graphicData><pic:pic><pic:blipFill><a:blip r:embed=\"e\"/></pic:blipFill></pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>",
            "media/image1.emf" to ByteArray(200), rels = listOf("e image media/image1.emf"),
        )
        assertEquals(listOf("text", "in a box"), read.texts.filter { it.isNotEmpty() })
        assertEquals(listOf("Text boxes were placed in the text.", "A chart was left out.", "The picture \"Vector\" has a format this app cannot show (EMF) and was left out."), read.warnings)
    }

    @Test fun trackedChangesAreTakenAsAccepted() {
        val read = word("<w:p><w:r><w:t>keep </w:t></w:r><w:del><w:r><w:delText>gone</w:delText></w:r></w:del><w:ins><w:r><w:t>new</w:t></w:r></w:ins></w:p>" +
            "<w:p><w:pPr><w:rPr><w:del w:id=\"1\"/></w:rPr></w:pPr><w:r><w:t>first </w:t></w:r></w:p>" + p("joined"))
        assertEquals(listOf("keep new", "first joined"), read.texts)
        assertEquals(listOf("Tracked changes were taken as accepted."), read.warnings)
    }

    @Test fun commentsWithRepliesAndFootnotes() {
        val read = word(
            "<w:p><w:r><w:t>Some </w:t></w:r><w:commentRangeStart w:id=\"0\"/><w:r><w:t>words</w:t></w:r><w:commentRangeEnd w:id=\"0\"/><w:r><w:commentReference w:id=\"0\"/></w:r><w:r><w:t>.</w:t></w:r><w:r><w:rPr><w:vertAlign w:val=\"superscript\"/></w:rPr><w:footnoteReference w:id=\"2\"/></w:r></w:p>",
            "comments.xml" to "<w:comments><w:comment w:id=\"0\" w:author=\"Ann\" w:date=\"2024-05-01T10:00:00Z\"><w:p w14:paraId=\"0A\"><w:r><w:annotationRef/></w:r><w:r><w:t>Why?</w:t></w:r></w:p></w:comment><w:comment w:id=\"1\" w:author=\"Bo\"><w:p w14:paraId=\"0B\"><w:r><w:t>Because.</w:t></w:r></w:p></w:comment></w:comments>",
            "commentsExtended.xml" to "<w15:commentsEx><w15:commentEx w15:paraId=\"0A\" w15:done=\"1\"/><w15:commentEx w15:paraId=\"0B\" w15:paraIdParent=\"0A\" w15:done=\"1\"/></w15:commentsEx>",
            "footnotes.xml" to "<w:footnotes><w:footnote w:type=\"separator\" w:id=\"-1\"><w:p/></w:footnote><w:footnote w:id=\"2\"><w:p><w:r><w:footnoteRef/></w:r><w:r><w:t xml:space=\"preserve\"> A note.</w:t></w:r></w:p></w:footnote></w:footnotes>",
        )
        val paragraph = read.paragraphs[0]
        assertEquals("Some words.$OBJECT", paragraph.text)
        val comment = read.document.comments.getValue(paragraph.spans[0].format.comment!!)
        assertEquals(Comment("Ann", "Why?\nBo: Because.", 1714557600000, resolved = true), comment)
        assertEquals("A note.", read.document.footnotes.getValue(paragraph.spans[1].format.footnote!!)[0].text)
        assertNull(paragraph.spans[1].format.script)
        assertEquals(emptyList<String>(), read.warnings)
    }

    // Tables

    @Test fun mergedCellsAndTheLookOfATableStyle() {
        val styles = wordStyles.replace("</w:styles>", """<w:style w:type="table" w:styleId="Grid4"><w:name w:val="Grid Table 4"/><w:pPr><w:spacing w:after="0" w:line="240" w:lineRule="auto"/></w:pPr>
            <w:tblPr><w:tblBorders><w:top w:val="single" w:sz="8" w:color="45B0E1"/><w:insideH w:val="single" w:sz="4" w:color="45B0E1"/></w:tblBorders><w:tblCellMar><w:left w:w="108" w:type="dxa"/></w:tblCellMar></w:tblPr>
            <w:tblStylePr w:type="firstRow"><w:rPr><w:b/><w:color w:val="FFFFFF"/></w:rPr><w:tcPr><w:shd w:val="clear" w:color="auto" w:fill="156082"/></w:tcPr></w:tblStylePr>
            <w:tblStylePr w:type="band1Horz"><w:tcPr><w:shd w:val="clear" w:color="auto" w:fill="C1E4F5"/></w:tcPr></w:tblStylePr></w:style></w:styles>""")
        fun cell(text: String, pr: String = "") = "<w:tc><w:tcPr>$pr</w:tcPr>${p(text)}</w:tc>"
        val body = "<w:tbl><w:tblPr><w:tblStyle w:val=\"Grid4\"/><w:tblW w:w=\"0\" w:type=\"auto\"/><w:tblLook w:val=\"0420\"/></w:tblPr><w:tblGrid><w:gridCol w:w=\"2000\"/><w:gridCol w:w=\"3000\"/><w:gridCol w:w=\"1000\"/></w:tblGrid>" +
            "<w:tr><w:trPr><w:tblHeader/></w:trPr>${cell("wide", "<w:gridSpan w:val=\"2\"/>")}${cell("c")}</w:tr>" +
            "<w:tr>${cell("tall", "<w:vMerge w:val=\"restart\"/>")}${cell("x")}${cell("y")}</w:tr><w:tr>${cell("", "<w:vMerge/>")}${cell("z")}</w:tr></w:tbl><w:p/>"
        val read = file(body, "styles.xml" to styles).readDocx()
        val table = read.document.blocks[0] as TableBlock
        assertEquals(listOf(100f, 150f, 50f), table.columns)
        assertEquals(0xFF45B0E1.toInt(), table.borderColor); assertEquals(0.5f, table.borderWidth); assertEquals(5.4f, table.cellPadding)
        assertEquals(listOf(2, 3, 2), table.rows.map { it.cells.size })
        assertTrue(table.rows[0].header)
        assertEquals(2, table.rows[0].cells[0].columnSpan); assertEquals(2, table.rows[1].cells[0].rowSpan)
        assertEquals(listOf(0xFF156082.toInt(), 0xFFC1E4F5.toInt(), null), table.rows.map { it.cells[0].shading })
        val head = table.rows[0].cells[0].blocks[0]
        assertEquals(CharFormat(bold = true, color = -1), head.spans.single().format)
        assertEquals(0f, head.format.spaceAfter); assertEquals(1f, head.format.lineSpacing)
    }

    @Test fun tablesAsGoogleAndLibreOfficeWriteThem() {
        // Lines on the cells only, no usable grid, a nested table, content controls around rows.
        val inner = "<w:tbl><w:tr><w:tc>${p("n1")}</w:tc><w:tc>${p("n2")}</w:tc></w:tr></w:tbl>"
        val body = "<w:tbl><w:tblPr><w:tblW w:w=\"5000\" w:type=\"pct\"/></w:tblPr><w:tblGrid/><w:sdt><w:sdtContent><w:tr><w:tc><w:tcPr><w:tcW w:w=\"1000\" w:type=\"dxa\"/><w:tcBorders><w:top w:val=\"single\" w:sz=\"8\" w:color=\"FF0000\"/></w:tcBorders></w:tcPr>${p("a")}$inner<w:p/></w:tc>" +
            "<w:tc><w:tcPr><w:tcW w:w=\"3000\" w:type=\"dxa\"/></w:tcPr>${p("b")}</w:tc></w:tr></w:sdtContent></w:sdt></w:tbl>"
        val table = file(body).readDocx().document.blocks[0] as TableBlock
        assertEquals(0xFFFF0000.toInt(), table.borderColor); assertEquals(1f, table.borderWidth)
        assertEquals(3f, table.columns[1] / table.columns[0], 0.01f)
        assertEquals(PageSetup().contentWidth, table.columns.sum(), 0.1f)
        assertEquals(listOf("a", "n1\tn2"), table.rows[0].cells[0].blocks.map { it.text }.filter { it.isNotEmpty() })
    }

    // Pages

    @Test fun sectionsHeadersAndBreaks() {
        val read = word(
            p("one") + "<w:p><w:pPr><w:sectPr><w:headerReference w:type=\"default\" r:id=\"h1\"/><w:headerReference w:type=\"first\" r:id=\"h2\"/><w:pgSz w:w=\"15840\" w:h=\"12240\" w:orient=\"landscape\"/><w:pgMar w:top=\"720\" w:right=\"720\" w:bottom=\"720\" w:left=\"720\" w:header=\"360\" w:footer=\"360\"/></w:sectPr></w:pPr></w:p>" +
                p("two") + p("three") + p("four") + "<w:p><w:r><w:t>left</w:t></w:r><w:r><w:br w:type=\"page\"/></w:r><w:r><w:t>right</w:t></w:r></w:p>" +
                "<w:sectPr><w:pgSz w:w=\"12240\" w:h=\"15840\"/><w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\" w:gutter=\"0\"/><w:titlePg/></w:sectPr>",
            "header1.xml" to "<w:hdr><w:p><w:r><w:t>Usual</w:t></w:r><w:r><w:tab/></w:r><w:fldSimple w:instr=\"PAGE\"/></w:p></w:hdr>", "header2.xml" to "<w:hdr>${p("Only on the first")}</w:hdr>",
            rels = listOf("h1 header header1.xml", "h2 header header2.xml"),
        )
        assertEquals(612f, read.document.setup.width)
        assertTrue(read.document.setup.differentFirstPage)
        assertEquals("Usual\t$OBJECT", read.document.header.single().text)
        assertEquals(2, read.document.blocks.count { it is PageBreakBlock })
        assertEquals(listOf("one", "", "two", "three", "four", "left", "right"), read.paragraphs.map { it.text })
        assertEquals(2, read.warnings.size)
        assertTrue(read.warnings.any { "Only on the first" in it })
    }

    @Test fun checkboxesOfWordAndGoogle() {
        fun box(on: Int) = "<w:sdt><w:sdtPr><w14:checkbox><w14:checked w14:val=\"$on\"/></w14:checkbox></w:sdtPr><w:sdtContent><w:r><w:t>☐</w:t></w:r></w:sdtContent></w:sdt>"
        val read = word("<w:p>${box(1)}<w:r><w:t xml:space=\"preserve\"> done</w:t></w:r></w:p><w:p>${box(0)}<w:r><w:t>open</w:t></w:r></w:p><w:p><w:r><w:t>mid </w:t></w:r>${box(0)}</w:p>")
        assertEquals(listOf("done", "open", "mid ☐"), read.paragraphs.map { it.text })
        assertEquals(listOf(true, false, null), read.paragraphs.map { it.format.list?.checked })
    }

    @Test fun strictFilesAndOtherPrefixesRead() {
        val strict = "xmlns:x=\"http://purl.oclc.org/ooxml/wordprocessingml/main\""
        val bytes = zip("_rels/.rels" to "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"r\" Type=\"http://purl.oclc.org/ooxml/officeDocument/relationships/officeDocument\" Target=\"/word/document.xml\"/></Relationships>",
            "word/document.xml" to "<x:document $strict><x:body><x:p><x:pPr><x:jc x:val=\"end\"/><x:ind x:start=\"1in\"/></x:pPr><x:r><x:t>strict</x:t></x:r></x:p></x:body></x:document>")
        val paragraph = bytes.readDocx().paragraphs.single()
        assertEquals("strict", paragraph.text); assertEquals(Align.END, paragraph.format.align); assertEquals(72f, paragraph.format.indentStart)
    }

    @Test fun equationsComeAsLatex() {
        val read = word("<w:p><m:oMathPara><m:oMath><m:f><m:num><m:r><m:t>a</m:t></m:r></m:num><m:den><m:r><m:t>b+1</m:t></m:r></m:den></m:f></m:oMath></m:oMathPara></w:p>")
        assertEquals("\\frac{a}{b+1}", read.paragraphs.single().spans.single().format.equation)
        assertEquals(Align.CENTER, read.paragraphs.single().format.align)
    }

    @Test fun symbolsHiddenTextAndBreaks() {
        val read = word("<w:p><w:r><w:sym w:font=\"Wingdings\" w:char=\"F0FC\"/><w:sym w:font=\"Symbol\" w:char=\"F061\"/><w:noBreakHyphen/><w:br/><w:cr/></w:r><w:r><w:rPr><w:vanish/></w:rPr><w:t>secret</w:t></w:r></w:p>")
        assertEquals("✔α\u2011\n\n", read.paragraphs.single().text)
        assertEquals(listOf("Hidden text was left out."), read.warnings)
    }
}
