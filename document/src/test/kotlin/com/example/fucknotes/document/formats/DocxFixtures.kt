package com.example.fucknotes.document.formats

import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.plainText

/** Word files put together from the XML other programs write. */
internal object DocxFixtures {
    private const val W = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" " +
        "xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\" xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" " +
        "xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\" xmlns:v=\"urn:schemas-microsoft-com:vml\" xmlns:o=\"urn:schemas-microsoft-com:office:office\" " +
        "xmlns:mc=\"http://schemas.openxmlformats.org/markup-compatibility/2006\" xmlns:wps=\"http://schemas.microsoft.com/office/word/2010/wordprocessingShape\" " +
        "xmlns:w14=\"http://schemas.microsoft.com/office/word/2010/wordml\" xmlns:w15=\"http://schemas.microsoft.com/office/word/2012/wordml\" " +
        "xmlns:m=\"http://schemas.openxmlformats.org/officeDocument/2006/math\""
    private const val REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/"

    /** [rels] are "id type target", with "!" before an address outside the file. */
    fun file(body: String, vararg parts: Pair<String, Any>, rels: List<String> = emptyList(), namespace: String = W): ByteArray {
        val named = parts.filter { it.first.count { c -> c == '/' } == 0 && it.first.endsWith(".xml") }
        val links = named.mapIndexed { i, (name, _) -> "<Relationship Id=\"p$i\" Type=\"$REL${name.removeSuffix(".xml").trimEnd('1')}\" Target=\"$name\"/>" } + rels.map { rel ->
            val (id, type, target) = rel.split(' ', limit = 3)
            "<Relationship Id=\"$id\" Type=\"$REL$type\" Target=\"${escape(target.removePrefix("!"))}\"${if (target.startsWith("!")) " TargetMode=\"External\"" else ""}/>"
        }
        val sheet = "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">${links.joinToString("")}</Relationships>"
        return zip(
            "_rels/.rels" to "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"r\" Type=\"${REL}officeDocument\" Target=\"word/document.xml\"/></Relationships>",
            "word/document.xml" to "<w:document $namespace><w:body>$body</w:body></w:document>", "word/_rels/document.xml.rels" to sheet,
            *parts.map { (name, content) -> "word/$name" to if (content is String) content.replace("<w:", "<w:").replaceFirst(">", " $namespace>") else content }.toTypedArray(),
        )
    }

    fun p(text: String, pPr: String = "", rPr: String = "") = "<w:p><w:pPr>$pPr</w:pPr><w:r><w:rPr>$rPr</w:rPr><w:t xml:space=\"preserve\">$text</w:t></w:r></w:p>"

    val ImportedDocument.paragraphs: List<Paragraph> get() = document.blocks.filterIsInstance<Paragraph>()
    val ImportedDocument.texts: List<String> get() = document.plainText().split('\n')
}
