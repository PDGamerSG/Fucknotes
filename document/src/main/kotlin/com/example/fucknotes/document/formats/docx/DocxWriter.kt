package com.example.fucknotes.document.formats.docx

import com.example.fucknotes.document.Align
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ContentsBlock
import com.example.fucknotes.document.DividerBlock
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.ImageWrap
import com.example.fucknotes.document.PageBreakBlock
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphBorder
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.TableCell
import com.example.fucknotes.document.VerticalAlign
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Writes a document as a Word file. */
internal class DocxWriter(
    private val document: RichDocument, title: String, private val author: String,
    private val media: (String) -> ByteArray?, private val pages: Map<String, Int>,
) {
    private val writing = DocxWriting(document, title)
    private val relations = DocxRelations()
    private val text = DocxTextWriter(writing, relations, DocxTextWriter.Place.BODY)
    private val body = StringBuilder(document.blocks.size * 400 + 4096)
    private lateinit var pictures: DocxPictureWriter

    private class Heading(val level: Int, val text: String, val bookmark: String)

    /** Headings by block, when the document has a table of contents to list them in. */
    private val headings: Map<String, Heading> = if (document.blocks.none { it is ContentsBlock }) emptyMap() else buildMap {
        for (block in document.blocks) {
            if (block !is Paragraph) continue
            val level = document.style(block.format.style).outline
            val words = block.text.replace(CharFormat.OBJECT.toString(), "").replace('\n', ' ').trim()
            if (level in 1..6 && words.isNotEmpty()) put(block.id, Heading(level, words, "_Toc" + (size + 1).toString().padStart(9, '0')))
        }
    }

    fun write(out: OutputStream) {
        val zip = ZipOutputStream(out)
        fun part(name: String, content: String) {
            zip.putNextEntry(ZipEntry(name).apply { time = ZIP_TIME })
            zip.write(content.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        val hasHeader = document.header.isNotEmpty()
        val hasFooter = document.footer.isNotEmpty()
        part("[Content_Types].xml", DocxParts.contentTypes(hasHeader, hasFooter))
        part("_rels/.rels", DocxParts.packageRelations)
        part("docProps/core.xml", DocxParts.core(writing.title, author))
        part("docProps/app.xml", DocxParts.APP)

        for (name in listOf("styles", "settings", "numbering", "footnotes", "comments")) relations.add(name, "$name.xml")
        relations.add(DocxRelations.COMMENTS_EXTENDED, "commentsExtended.xml")
        val headerId = if (hasHeader) relations.add("header", "header1.xml") else null
        val footerId = if (hasFooter) relations.add("footer", "footer1.xml") else null

        pictures = DocxPictureWriter(zip, media, relations, writing)
        blocks()
        section(headerId, footerId)

        val background = document.setup.pageColor.takeIf { it != 0 }?.let { "<w:background w:color=\"${hex(it)}\"/>" }.orEmpty()
        zip.putNextEntry(ZipEntry("word/document.xml").apply { time = ZIP_TIME })
        val writer = zip.writer(Charsets.UTF_8)
        writer.append(XML_HEAD).append("<w:document ").append(NAMESPACES).append('>').append(background).append("<w:body>")
        writer.append(body).append("</w:body></w:document>")
        writer.flush()
        zip.closeEntry()

        fun story(name: String, root: String, place: DocxTextWriter.Place, content: (StringBuilder, DocxTextWriter) -> Unit) {
            val own = DocxRelations()
            val xml = StringBuilder(XML_HEAD).append("<w:$root ").append(NAMESPACES).append('>')
            content(xml, DocxTextWriter(writing, own, place))
            part("word/$name.xml", xml.append("</w:$root>").toString())
            if (!own.isEmpty) part("word/_rels/$name.xml.rels", own.xml())
        }
        if (hasHeader) story("header1", "hdr", DocxTextWriter.Place.MARGIN) { xml, to -> document.header.forEach { to.paragraph(xml, it) } }
        if (hasFooter) story("footer1", "ftr", DocxTextWriter.Place.MARGIN) { xml, to -> document.footer.forEach { to.paragraph(xml, it) } }
        story("footnotes", "footnotes", DocxTextWriter.Place.NOTE, ::footnotes)
        part("word/comments.xml", DocxParts.comments(writing.comments.used))
        part("word/commentsExtended.xml", DocxParts.commentsExtended(writing.comments.used))
        part("word/styles.xml", writing.styles.xml())
        part("word/settings.xml", DocxParts.settings(background.isNotEmpty()))
        part("word/numbering.xml", writing.lists.xml())
        part("word/_rels/document.xml.rels", relations.xml())
        zip.finish()
        zip.flush()
    }

    private fun footnotes(xml: StringBuilder, to: DocxTextWriter) {
        for ((id, kind) in listOf(-1 to "separator", 0 to "continuationSeparator")) {
            xml.append("<w:footnote w:type=\"$kind\" w:id=\"$id\"><w:p><w:pPr><w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr><w:r><w:$kind/></w:r></w:p></w:footnote>")
        }
        writing.footnotes.toList().forEachIndexed { i, note ->
            xml.append("<w:footnote w:id=\"${i + 1}\">")
            note.ifEmpty { listOf(Paragraph()) }.forEachIndexed { p, paragraph -> to.paragraph(xml, paragraph, if (p == 0) NOTE_MARK else "") }
            xml.append("</w:footnote>")
        }
    }

    private fun blocks() {
        /** Pictures with text beside them hang on the paragraph that follows. */
        val floating = StringBuilder()
        fun settle() {
            if (floating.length > 0) body.append("<w:p>").append(floating).append("</w:p>")
            floating.setLength(0)
        }
        document.blocks.forEachIndexed { i, block ->
            when (block) {
                is Paragraph -> {
                    // A paragraph with nothing but a picture reads as the picture alone, so an empty one stays apart.
                    if (block.text.isEmpty()) settle()
                    text.paragraph(body, block, floating.toString(), listOfNotNull(headings[block.id]?.bookmark))
                    floating.setLength(0)
                }
                is ImageBlock -> {
                    val run = pictures.run(block)
                    val caption = Paragraph(id = block.id, text = block.caption, format = DocxTextWriter.CAPTION)
                    if (run == null) {
                        settle()
                        text.paragraph(body, Paragraph(id = block.id, text = "[${block.alt.ifBlank { "Picture" }}]", format = ParagraphFormat(align = block.align)))
                        if (block.caption.isNotEmpty()) text.paragraph(body, caption.copy(id = ""))
                    } else if (block.wrap == ImageWrap.BLOCK) {
                        settle()
                        body.append("<w:p><w:pPr>").append(if (block.caption.isEmpty()) "" else "<w:keepNext/>")
                            .append("<w:jc w:val=\"${justification(block.align)}\"/></w:pPr>")
                        val id = if (block.id in writing.places) writing.nextId() else null
                        id?.let { body.append("<w:bookmarkStart w:id=\"$it\" w:name=\"${DocxWriting.bookmark(block.id)}\"/>") }
                        body.append(run)
                        id?.let { body.append("<w:bookmarkEnd w:id=\"$it\"/>") }
                        body.append("</w:p>")
                        if (block.caption.isNotEmpty()) text.paragraph(body, caption.copy(id = ""))
                    } else {
                        floating.append(run)
                        if (block.caption.isNotEmpty()) { text.paragraph(body, caption, floating.toString()); floating.setLength(0) }
                    }
                }
                is TableBlock -> {
                    settle()
                    table(block)
                    val next = document.blocks.getOrNull(i + 1)
                    if (next == null || next is TableBlock) body.append(DocxTextWriter.SPACER)
                }
                is DividerBlock -> {
                    settle()
                    val line = ParagraphFormat(spaceBefore = 6f, spaceAfter = 6f, lineSpacing = 1f, border = ParagraphBorder(block.color, block.thickness, bottom = true))
                    text.paragraph(body, Paragraph(id = block.id, format = line))
                }
                is PageBreakBlock -> { settle(); body.append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>") }
                is ContentsBlock -> { settle(); contents(block) }
            }
        }
        settle()
    }

    // Tables

    private fun table(table: TableBlock) {
        val columns = table.columns.ifEmpty { listOf(document.setup.contentWidth) }
        body.append("<w:tbl><w:tblPr><w:tblW w:w=\"${columns.sumOf { twips(it) }}\" w:type=\"dxa\"/><w:jc w:val=\"${justification(table.align)}\"/><w:tblBorders>")
        val line = if (table.borderWidth > 0f) "w:val=\"single\" w:sz=\"${eighths(table.borderWidth)}\" w:space=\"0\" w:color=\"${hex(table.borderColor)}\"" else "w:val=\"nil\""
        for (side in listOf("top", "left", "bottom", "right", "insideH", "insideV")) body.append("<w:$side $line/>")
        val padding = twips(table.cellPadding).coerceAtLeast(0)
        body.append("</w:tblBorders><w:tblLayout w:type=\"fixed\"/><w:tblCellMar><w:left w:w=\"$padding\" w:type=\"dxa\"/><w:right w:w=\"$padding\" w:type=\"dxa\"/></w:tblCellMar><w:tblLook w:val=\"0000\"/></w:tblPr><w:tblGrid>")
        columns.forEach { body.append("<w:gridCol w:w=\"${twips(it)}\"/>") }
        body.append("</w:tblGrid>")

        /** Cells from rows above that still reach down: rows left, by their first column. */
        val open = arrayOfNulls<Pair<TableCell, Int>>(columns.size)
        for (row in table.rows) {
            body.append("<w:tr><w:trPr>")
            if (row.height > 0f) body.append("<w:trHeight w:val=\"${twips(row.height)}\" w:hRule=\"atLeast\"/>")
            if (row.header) body.append("<w:tblHeader/>")
            body.append("</w:trPr>")
            val cells = row.cells.iterator()
            var column = 0
            while (column < columns.size) {
                val above = open[column]
                if (above != null) {
                    val (cell, left) = above
                    cell(cell, column, columns, "<w:vMerge/>", null)
                    open[column] = if (left > 1) cell to left - 1 else null
                    column += cell.columnSpan.coerceIn(1, columns.size - column)
                    continue
                }
                // A row that is short of cells, which a damaged document may have, is filled up.
                val cell = if (cells.hasNext()) cells.next() else TableCell()
                // A cell cannot reach over one that hangs down from above.
                var span = 1
                while (span < cell.columnSpan && column + span < columns.size && open[column + span] == null) span++
                val shown = cell.copy(columnSpan = span)
                if (cell.rowSpan > 1) open[column] = shown to cell.rowSpan - 1
                cell(shown, column, columns, if (cell.rowSpan > 1) "<w:vMerge w:val=\"restart\"/>" else "", cell.blocks.ifEmpty { listOf(Paragraph()) })
                column += span
            }
            body.append("</w:tr>")
        }
        body.append("</w:tbl>")
    }

    private fun cell(cell: TableCell, column: Int, columns: List<Float>, merge: String, paragraphs: List<Paragraph>?) {
        val span = cell.columnSpan.coerceIn(1, columns.size - column)
        body.append("<w:tc><w:tcPr><w:tcW w:w=\"${columns.subList(column, column + span).sumOf { twips(it) }}\" w:type=\"dxa\"/>")
        if (span > 1) body.append("<w:gridSpan w:val=\"$span\"/>")
        body.append(merge)
        cell.shading?.takeIf { it != 0 }?.let { body.append("<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"${hex(it)}\"/>") }
        when (cell.vertical) {
            VerticalAlign.TOP -> Unit
            VerticalAlign.MIDDLE -> body.append("<w:vAlign w:val=\"center\"/>")
            VerticalAlign.BOTTOM -> body.append("<w:vAlign w:val=\"bottom\"/>")
        }
        body.append("</w:tcPr>")
        // Under a merged cell a full line would make its row taller than the text beside it does.
        if (paragraphs == null) body.append(DocxTextWriter.COVERED) else paragraphs.forEach { text.paragraph(body, it) }
        body.append("</w:tc>")
    }

    // Contents

    /** Word's own table of contents, filled in, so it also shows where fields are never updated. */
    private fun contents(block: ContentsBlock) {
        val depth = block.maxLevel.coerceIn(1, 6)
        val entries = headings.entries.filter { it.value.level <= depth }
        val complete = entries.all { it.key in pages }
        body.append("<w:sdt><w:sdtPr><w:id w:val=\"${100_000 + writing.nextId()}\"/><w:docPartObj><w:docPartGallery w:val=\"Table of Contents\"/><w:docPartUnique/></w:docPartObj></w:sdtPr><w:sdtContent>")
        if (block.title.isNotEmpty()) {
            body.append("<w:p><w:pPr><w:pStyle w:val=\"TOCHeading\"/></w:pPr>")
            text.plain(body, block.title)
            body.append("</w:p>")
        }
        val begin = "<w:r><w:fldChar w:fldCharType=\"begin\"${if (complete) "" else " w:dirty=\"true\""}/></w:r>" +
            "<w:r><w:instrText xml:space=\"preserve\"> TOC \\o &quot;1-$depth&quot; \\h \\z \\u </w:instrText></w:r><w:r><w:fldChar w:fldCharType=\"separate\"/></w:r>"
        val tab = "<w:tabs><w:tab w:val=\"right\" w:leader=\"dot\" w:pos=\"${twips(document.setup.contentWidth)}\"/></w:tabs>"
        entries.forEachIndexed { i, (id, heading) ->
            body.append("<w:p><w:pPr><w:pStyle w:val=\"TOC${heading.level}\"/>$tab</w:pPr>")
            if (i == 0) body.append(begin)
            body.append("<w:hyperlink w:anchor=\"${heading.bookmark}\" w:history=\"1\">")
            text.plain(body, heading.text)
            body.append("<w:r><w:tab/></w:r><w:r><w:fldChar w:fldCharType=\"begin\"/></w:r><w:r><w:instrText xml:space=\"preserve\"> PAGEREF ${heading.bookmark} \\h </w:instrText></w:r><w:r><w:fldChar w:fldCharType=\"separate\"/></w:r>")
            pages[id]?.let { text.plain(body, it.toString()) }
            body.append("<w:r><w:fldChar w:fldCharType=\"end\"/></w:r></w:hyperlink></w:p>")
        }
        body.append("<w:p>").append(if (entries.isEmpty()) begin else "").append("<w:r><w:fldChar w:fldCharType=\"end\"/></w:r></w:p></w:sdtContent></w:sdt>")
    }

    private fun section(headerId: String?, footerId: String?) {
        val setup = document.setup
        body.append("<w:sectPr>")
        headerId?.let { body.append("<w:headerReference w:type=\"default\" r:id=\"$it\"/>") }
        footerId?.let { body.append("<w:footerReference w:type=\"default\" r:id=\"$it\"/>") }
        body.append("<w:pgSz w:w=\"${twips(setup.width)}\" w:h=\"${twips(setup.height)}\"${if (setup.width > setup.height) " w:orient=\"landscape\"" else ""}/>")
        body.append("<w:pgMar w:top=\"${twips(setup.marginTop)}\" w:right=\"${twips(setup.marginRight)}\" w:bottom=\"${twips(setup.marginBottom)}\" w:left=\"${twips(setup.marginLeft)}\"")
        body.append(" w:header=\"${twips(setup.headerDistance)}\" w:footer=\"${twips(setup.footerDistance)}\" w:gutter=\"0\"/>")
        if (setup.differentFirstPage) body.append("<w:titlePg/>")
        body.append("</w:sectPr>")
    }

    companion object {
        /** 1 January 1990, so the same document always gives the same parts. */
        const val ZIP_TIME = 631_152_000_000L
        private const val NOTE_MARK = "<w:r><w:rPr><w:rStyle w:val=\"FootnoteReference\"/></w:rPr><w:footnoteRef/></w:r><w:r><w:t xml:space=\"preserve\"> </w:t></w:r>"
    }
}
