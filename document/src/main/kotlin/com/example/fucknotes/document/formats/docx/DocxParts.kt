package com.example.fucknotes.document.formats.docx

import com.example.fucknotes.document.Comment
import com.example.fucknotes.document.formats.escape
import java.time.Instant
import java.time.temporal.ChronoUnit

internal const val XML_HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"

internal const val NAMESPACES = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" " +
    "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" " +
    "xmlns:m=\"http://schemas.openxmlformats.org/officeDocument/2006/math\" " +
    "xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\" " +
    "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" " +
    "xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\" " +
    "xmlns:mc=\"http://schemas.openxmlformats.org/markup-compatibility/2006\" " +
    "xmlns:w14=\"http://schemas.microsoft.com/office/word/2010/wordml\" " +
    "xmlns:w15=\"http://schemas.microsoft.com/office/word/2012/wordml\" mc:Ignorable=\"w14 w15\""

private const val RELATION = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/"

/** The references one part makes: pictures, web addresses, other parts. */
internal class DocxRelations {
    private val out = StringBuilder()
    private val known = HashMap<String, String>()

    val isEmpty: Boolean get() = known.isEmpty()

    fun add(type: String, target: String, external: Boolean = false): String = known.getOrPut("$type $target") {
        val id = "rId${known.size + 1}"
        val url = if (type.startsWith("http")) type else RELATION + type
        out.append("<Relationship Id=\"$id\" Type=\"$url\" Target=\"${escape(target)}\"${if (external) " TargetMode=\"External\"" else ""}/>")
        id
    }

    fun xml(): String = "$XML_HEAD<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">$out</Relationships>"

    companion object {
        const val COMMENTS_EXTENDED = "http://schemas.microsoft.com/office/2011/relationships/commentsExtended"
        const val CORE = "http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties"

        /** Word reports the whole file as damaged for one address that is not a proper URI. */
        fun address(link: String): String = buildString {
            val bytes = link.trim().toByteArray(Charsets.UTF_8)
            for (i in bytes.indices) {
                val c = bytes[i].toInt() and 255
                val escape = c == '%'.code && i + 2 < bytes.size && isHex(bytes[i + 1]) && isHex(bytes[i + 2])
                if (escape || c in 0x21..0x7E && c.toChar() !in "%\"<>\\^`{|}") append(c.toChar())
                else append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 15])
            }
        }

        private fun isHex(b: Byte) = b.toInt().toChar().let { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    }
}

/** The small parts that hardly depend on the document. */
internal object DocxParts {
    fun contentTypes(header: Boolean, footer: Boolean): String = buildString {
        append(XML_HEAD).append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
        for ((extension, type) in listOf("rels" to "application/vnd.openxmlformats-package.relationships+xml", "xml" to "application/xml",
            "png" to "image/png", "jpg" to "image/jpeg", "gif" to "image/gif", "bmp" to "image/bmp", "webp" to "image/webp")) {
            append("<Default Extension=\"$extension\" ContentType=\"$type\"/>")
        }
        val word = "application/vnd.openxmlformats-officedocument.wordprocessingml."
        fun part(name: String, type: String) = append("<Override PartName=\"/$name\" ContentType=\"$type\"/>")
        part("word/document.xml", word + "document.main+xml")
        part("word/styles.xml", word + "styles+xml")
        part("word/settings.xml", word + "settings+xml")
        part("word/numbering.xml", word + "numbering+xml")
        part("word/footnotes.xml", word + "footnotes+xml")
        part("word/comments.xml", word + "comments+xml")
        part("word/commentsExtended.xml", word + "commentsExtended+xml")
        if (header) part("word/header1.xml", word + "header+xml")
        if (footer) part("word/footer1.xml", word + "footer+xml")
        part("docProps/core.xml", "application/vnd.openxmlformats-package.core-properties+xml")
        part("docProps/app.xml", "application/vnd.openxmlformats-officedocument.extended-properties+xml")
        append("</Types>")
    }

    val packageRelations: String = DocxRelations().apply {
        add("officeDocument", "word/document.xml")
        add(DocxRelations.CORE, "docProps/core.xml")
        add("extended-properties", "docProps/app.xml")
    }.xml()

    fun core(title: String, author: String): String {
        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        return XML_HEAD + "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" " +
            "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">" +
            "<dc:title>${escape(title)}</dc:title><dc:creator>${escape(author)}</dc:creator><cp:lastModifiedBy>${escape(author)}</cp:lastModifiedBy>" +
            "<dcterms:created xsi:type=\"dcterms:W3CDTF\">$now</dcterms:created><dcterms:modified xsi:type=\"dcterms:W3CDTF\">$now</dcterms:modified></cp:coreProperties>"
    }

    const val APP = XML_HEAD + "<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/extended-properties\"><Application>Fucknotes</Application></Properties>"

    /** Compatibility mode 15 is today's Word; without it the file opens as one from 2007. */
    fun settings(background: Boolean): String = XML_HEAD + "<w:settings $NAMESPACES>" +
        (if (background) "<w:displayBackgroundShape/>" else "") + "<w:defaultTabStop w:val=\"720\"/><w:characterSpacingControl w:val=\"doNotCompress\"/>" +
        "<w:footnotePr><w:footnote w:id=\"-1\"/><w:footnote w:id=\"0\"/></w:footnotePr><w:compat>" +
        "<w:compatSetting w:name=\"compatibilityMode\" w:uri=\"http://schemas.microsoft.com/office/word\" w:val=\"15\"/>" +
        "<w:compatSetting w:name=\"overrideTableStyleFontSizeAndJustification\" w:uri=\"http://schemas.microsoft.com/office/word\" w:val=\"1\"/>" +
        "<w:compatSetting w:name=\"enableOpenTypeFeatures\" w:uri=\"http://schemas.microsoft.com/office/word\" w:val=\"1\"/>" +
        "<w:compatSetting w:name=\"doNotFlipMirrorIndents\" w:uri=\"http://schemas.microsoft.com/office/word\" w:val=\"1\"/>" +
        "</w:compat><w:decimalSymbol w:val=\".\"/><w:listSeparator w:val=\",\"/></w:settings>"

    /** The comments the text refers to, by the number it refers to them with. */
    fun comments(comments: List<Pair<Int, Comment>>): String = buildString {
        append(XML_HEAD).append("<w:comments ").append(NAMESPACES).append('>')
        for ((id, comment) in comments) {
            val initials = comment.author.split(' ').mapNotNull { it.firstOrNull() }.take(3).joinToString("")
            append("<w:comment w:id=\"$id\" w:author=\"${escape(comment.author)}\"")
            if (comment.createdAt > 0) append(" w:date=\"${Instant.ofEpochMilli(comment.createdAt).truncatedTo(ChronoUnit.SECONDS)}\"")
            append(" w:initials=\"${escape(initials)}\">")
            val lines = comment.text.split('\n')
            lines.forEachIndexed { i, line ->
                val mark = if (i == lines.lastIndex) " w14:paraId=\"${paragraphId(id)}\"" else ""
                append("<w:p$mark><w:pPr><w:pStyle w:val=\"CommentText\"/></w:pPr>")
                if (i == 0) append("<w:r><w:rPr><w:rStyle w:val=\"CommentReference\"/></w:rPr><w:annotationRef/></w:r>")
                line.split('\t').forEachIndexed { t, text ->
                    if (t > 0) append("<w:r><w:tab/></w:r>")
                    append("<w:r><w:t xml:space=\"preserve\">").append(escape(text)).append("</w:t></w:r>")
                }
                append("</w:p>")
            }
            append("</w:comment>")
        }
        append("</w:comments>")
    }

    fun commentsExtended(comments: List<Pair<Int, Comment>>): String = buildString {
        append(XML_HEAD).append("<w15:commentsEx ").append(NAMESPACES).append('>')
        for ((id, comment) in comments) append("<w15:commentEx w15:paraId=\"${paragraphId(id)}\" w15:done=\"${if (comment.resolved) 1 else 0}\"/>")
        append("</w15:commentsEx>")
    }

    private fun paragraphId(comment: Int) = (0x10000000 + comment).toString(16).uppercase()
}
