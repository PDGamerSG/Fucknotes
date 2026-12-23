package com.example.fucknotes.document.formats.docx

import com.example.fucknotes.document.BuiltInStyles
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.NamedStyle
import com.example.fucknotes.document.ParagraphBorder
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.formats.escape

/** Writes `styles.xml`: our named styles under the ids Word knows them by, and the helpers Word expects. */
internal class DocxStyleSheet(private val document: RichDocument) {
    private val names = LinkedHashMap<String, String>()

    init {
        for (style in BuiltInStyles.all) names[style.name] = style.name.replace(" ", "")
        val taken = (names.values + HELPER_IDS).mapTo(HashSet()) { it.lowercase() }
        for (name in document.styles.keys) {
            if (name in names) continue
            val plain = name.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }.ifEmpty { "Style" }.take(40)
            var id = plain
            var n = 1
            while (!taken.add(id.lowercase())) id = plain + n++
            names[name] = id
        }
    }

    /** Null for Normal, which paragraphs do not name. */
    fun id(style: String): String? = names[style]?.takeIf { style != BuiltInStyles.NORMAL }

    fun xml(): String = buildString {
        val normal = document.style(BuiltInStyles.NORMAL)
        val char = DocxStyles.WORD_CHAR.with(normal.char).where(DocxStyles.WORD_CHAR)
        val paragraph = DocxStyles.WORD_PARAGRAPH.with(normal.paragraph).where(DocxStyles.WORD_PARAGRAPH)
        // Font, size and spacing are the document's defaults, as Word has it; anything else is Normal's own.
        val defaultChar = CharFormat(font = normal.char.font ?: BuiltInStyles.DEFAULT_FONT, size = normal.char.size)
        val defaultParagraph = ParagraphFormat(spaceBefore = paragraph.spaceBefore, spaceAfter = paragraph.spaceAfter, lineSpacing = paragraph.lineSpacing)

        append(XML_HEAD).append("<w:styles ").append(NAMESPACES).append("><w:docDefaults><w:rPrDefault><w:rPr>")
        runProperties(defaultChar)
        append("</w:rPr></w:rPrDefault><w:pPrDefault><w:pPr>")
        paragraphProperties(defaultParagraph)
        append("</w:pPr></w:pPrDefault></w:docDefaults>")

        append("<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/><w:qFormat/><w:pPr>")
        paragraphProperties(paragraph.copy(
            spaceBefore = null, spaceAfter = null, lineSpacing = null,
            keepWithNext = normal.paragraph.keepWithNext.takeIf { it == true }, pageBreakBefore = normal.paragraph.pageBreakBefore.takeIf { it == true },
        ))
        append("</w:pPr><w:rPr>")
        runProperties(char.copy(font = null, size = null))
        append("</w:rPr></w:style>")

        for ((name, id) in names) if (name != BuiltInStyles.NORMAL) style(document.style(name).copy(name = name), id)
        append(HELPERS)
        append("</w:styles>")
    }

    private fun StringBuilder.style(style: NamedStyle, id: String) {
        val known = WORD_NAMES[style.name]
        append("<w:style w:type=\"paragraph\"${if (known == null) " w:customStyle=\"1\"" else ""} w:styleId=\"$id\"><w:name w:val=\"${escape(known ?: style.name)}\"/>")
        append("<w:basedOn w:val=\"Normal\"/><w:next w:val=\"${names[style.next] ?: "Normal"}\"/><w:qFormat/><w:pPr>")
        val outline = if (style.outline in 1..9) "<w:outlineLvl w:val=\"${style.outline - 1}\"/>" else ""
        val shading = style.paragraph.shading?.takeIf { it != 0 }
        // Word pads a box only up to a border, so code gets one in the colour of the box. DocxStyles.plainCode takes it off again.
        if (style.name == BuiltInStyles.CODE && shading != null && style.paragraph.border == null && style.paragraph.spaceAfter == 0f) {
            paragraphProperties(style.paragraph.copy(border = ParagraphBorder(shading, 0.5f, top = true, bottom = true, start = true, end = true), spaceAfter = 10f), codeBox = true)
        } else paragraphProperties(style.paragraph, closing = outline)
        append("</w:pPr><w:rPr>")
        runProperties(style.char)
        append("</w:rPr></w:style>")
    }

    private companion object {
        /** Names Word has of its own; the rest are custom styles to it. */
        val WORD_NAMES = mapOf("No Spacing" to "No Spacing", "Title" to "Title", "Subtitle" to "Subtitle", "Quote" to "Quote", "Caption" to "caption") +
            (1..6).associate { "Heading $it" to "heading $it" }

        val HELPER_IDS = listOf("DefaultParagraphFont", "TableNormal", "NoList", "ListParagraph", "Hyperlink", "FootnoteText", "FootnoteReference",
            "CommentText", "CommentReference", "TOCHeading", "Header", "Footer", "TableGrid") + (1..6).map { "TOC$it" }

        val HELPERS = buildString {
            append("<w:style w:type=\"character\" w:default=\"1\" w:styleId=\"DefaultParagraphFont\"><w:name w:val=\"Default Paragraph Font\"/><w:uiPriority w:val=\"1\"/><w:semiHidden/><w:unhideWhenUsed/></w:style>")
            append("<w:style w:type=\"table\" w:default=\"1\" w:styleId=\"TableNormal\"><w:name w:val=\"Normal Table\"/><w:uiPriority w:val=\"99\"/><w:semiHidden/><w:unhideWhenUsed/><w:tblPr><w:tblInd w:w=\"0\" w:type=\"dxa\"/><w:tblCellMar><w:top w:w=\"0\" w:type=\"dxa\"/><w:left w:w=\"108\" w:type=\"dxa\"/><w:bottom w:w=\"0\" w:type=\"dxa\"/><w:right w:w=\"108\" w:type=\"dxa\"/></w:tblCellMar></w:tblPr></w:style>")
            append("<w:style w:type=\"numbering\" w:default=\"1\" w:styleId=\"NoList\"><w:name w:val=\"No List\"/><w:uiPriority w:val=\"99\"/><w:semiHidden/><w:unhideWhenUsed/></w:style>")
            fun paragraph(id: String, name: String, pPr: String, rPr: String = "", basedOn: String = "Normal") {
                append("<w:style w:type=\"paragraph\" w:styleId=\"$id\"><w:name w:val=\"$name\"/><w:basedOn w:val=\"$basedOn\"/><w:uiPriority w:val=\"39\"/><w:unhideWhenUsed/><w:pPr>$pPr</w:pPr><w:rPr>$rPr</w:rPr></w:style>")
            }
            paragraph("ListParagraph", "List Paragraph", "<w:ind w:left=\"720\"/><w:contextualSpacing/>")
            paragraph("Header", "header", "")
            paragraph("Footer", "footer", "")
            paragraph("FootnoteText", "footnote text", "<w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/>", "<w:sz w:val=\"18\"/><w:szCs w:val=\"18\"/>")
            paragraph("CommentText", "annotation text", "<w:spacing w:line=\"240\" w:lineRule=\"auto\"/>", "<w:sz w:val=\"20\"/><w:szCs w:val=\"20\"/>")
            paragraph("TOCHeading", "TOC Heading", "<w:outlineLvl w:val=\"9\"/>", basedOn = "Heading1")
            for (level in 1..6) paragraph("TOC$level", "toc $level", "<w:spacing w:after=\"100\"/><w:ind w:left=\"${(level - 1) * 220}\"/>")
            fun character(id: String, name: String, rPr: String) {
                append("<w:style w:type=\"character\" w:styleId=\"$id\"><w:name w:val=\"$name\"/><w:basedOn w:val=\"DefaultParagraphFont\"/><w:uiPriority w:val=\"99\"/><w:unhideWhenUsed/><w:rPr>$rPr</w:rPr></w:style>")
            }
            character("Hyperlink", "Hyperlink", "<w:color w:val=\"467886\"/><w:u w:val=\"single\"/>")
            character("FootnoteReference", "footnote reference", "<w:vertAlign w:val=\"superscript\"/>")
            character("CommentReference", "annotation reference", "<w:sz w:val=\"16\"/><w:szCs w:val=\"16\"/>")
        }
    }
}
