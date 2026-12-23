package com.example.fucknotes.document.formats.docx

import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.PageSetup
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.code.withoutCodeColors
import com.example.fucknotes.document.formats.ImportNotes
import com.example.fucknotes.document.formats.ImportedDocument
import com.example.fucknotes.document.formats.UnreadableFile
import com.example.fucknotes.document.formats.XmlNode
import com.example.fucknotes.document.formats.withoutLeadingSpace

/** Puts the parts of a Word file together into one document. */
internal class DocxReader(private val zip: DocxPackage) {
    private val notes = ImportNotes()
    private val context = DocxContext(zip, notes)

    fun read(): ImportedDocument {
        val body = zip.main.xml.child("w:body") ?: throw UnreadableFile("This is not a Word document (.docx).")
        val sectionNodes = body.descendants().filter { it.name == "w:sectPr" }.toList()
        context.contentWidth = setup(sectionNodes.lastOrNull()).contentWidth

        val story = DocxStory(context, zip.main)
        val blocks = story.read(body)
        val sections = story.sections
        // The layout most of the document has; a cover or one wide page does not decide.
        val main = sections.indices.maxByOrNull { i -> sections[i].second - (sections.getOrNull(i - 1)?.second ?: 0) }
        val section = main?.let { sections[it].first }
        val setup = setup(section)
        if (sections.map { setup(it.first).copy(differentFirstPage = false) }.distinct().size > 1) {
            notes.warn("The file has pages of more than one size or margin. All pages now have the most common one.")
        }
        if ((section?.child("w:cols")?.int("w:num") ?: 1) > 1) notes.warn("Text in columns was put into one column.")

        val before = sections.take((main ?: -1) + 1).map { it.first }
        val header = marginText(before, "w:headerReference", "header", setup.differentFirstPage)
        val footer = marginText(before, "w:footerReference", "footer", setup.differentFirstPage)
        val footnotes = notes()
        val read = context.resolveLinks(
            RichDocument(
                setup = setup, styles = context.styles.collect(), blocks = blocks.ifEmpty { listOf(Paragraph()) },
                header = header, footer = footer, footnotes = footnotes, comments = context.comments.placedOnly(),
            ),
        )
        val document = DocxCodeMarks.read(read, context.bookmarks).withoutCodeColors()
        for (comment in context.comments.lost()) notes.warn("A comment without a place in the text was left out: \"${comment.text.take(200)}\"")
        if (context.numbering.simplified) notes.warn("Some list numbers or bullets have a simpler form here.")
        if (zip.damaged) notes.warn("The file is damaged. What could be read of it is here.")
        val title = zip.xml("docProps/core.xml")?.child("dc:title")?.text?.trim()?.ifEmpty { null }
        val shown = document.blocks.mapNotNullTo(HashSet()) { (it as? ImageBlock)?.sha256 }
        return ImportedDocument(document, notes.media.filterKeys { it in shown }, title, notes.warnings)
    }

    private fun setup(section: XmlNode?): PageSetup {
        val size = section?.child("w:pgSz")
        val margins = section?.child("w:pgMar")
        val plain = PageSetup()
        val width = twips(size?.attr("w:w"))?.takeIf { it in 72f..5000f } ?: plain.width
        val height = twips(size?.attr("w:h"))?.takeIf { it in 72f..5000f } ?: plain.height
        fun margin(name: String, other: Float) = twips(margins?.attr(name))?.let { kotlin.math.abs(it) } ?: other
        var left = margin("w:left", plain.marginLeft) + margin("w:gutter", 0f)
        var right = margin("w:right", plain.marginRight)
        var top = margin("w:top", plain.marginTop)
        var bottom = margin("w:bottom", plain.marginBottom)
        // Margins that leave no room for text cannot be meant.
        if (width - left - right < 36f) { left = 36f; right = 36f }
        if (height - top - bottom < 36f) { top = 36f; bottom = 36f }
        val background = zip.main.xml.child("w:background")?.let { parseHex(it.attr("w:color")) ?: context.theme.color(it.attr("w:themeColor")) }
        val shown = zip.related("settings")?.xml?.child("w:displayBackgroundShape")?.on() == true
        return PageSetup(
            width, height, top, bottom, left, right,
            margin("w:header", plain.headerDistance), margin("w:footer", plain.footerDistance),
            differentFirstPage = section?.child("w:titlePg")?.on() == true,
            pageColor = if (shown && background != null && background != -1) background else 0,
        )
    }

    /** A section without its own header has the one of the section before. */
    private fun marginText(sections: List<XmlNode>, reference: String, name: String, differentFirst: Boolean): List<Paragraph> {
        fun of(kind: String): List<Paragraph> {
            val id = sections.asReversed().firstNotNullOfOrNull { section ->
                section.children.firstOrNull { it.name == reference && (it.attr("w:type") ?: "default") == kind }?.attr("r:id")
            }
            val part = zip.main.rel(id)?.takeIf { !it.external }?.let { zip.part(it.target) } ?: return emptyList()
            val pictures = ArrayList<ImageBlock>()
            val blocks = DocxStory(context, part).read(part.xml)
            if (blocks.any { it is TableBlock }) notes.warn("A table in the $name was turned into lines of text.")
            val paragraphs = flatten(blocks, pictures)
            if (pictures.isNotEmpty()) notes.warn("Pictures in the $name were left out.")
            return if (paragraphs.all { it.text.isBlank() && it.format.border == null }) emptyList() else paragraphs
        }
        val usual = of("default")
        for ((kind, shown) in listOf("first" to differentFirst, "even" to (zip.related("settings")?.xml?.child("w:evenAndOddHeaders")?.on() == true))) {
            if (!shown) continue
            val text = of(kind).joinToString(" ") { it.text.trim() }.trim()
            if (text.isNotEmpty() && text != usual.joinToString(" ") { it.text.trim() }.trim()) {
                notes.warn("The $name of ${if (kind == "first") "the first page" else "even pages"} was left out: \"${text.take(200)}\"")
            }
        }
        return usual
    }

    private fun notes(): Map<String, List<Paragraph>> {
        val out = LinkedHashMap<String, List<Paragraph>>()
        fun add(kind: String, relationship: String, element: String) {
            val part = zip.related(relationship) ?: return
            part.xml.each(element) { node ->
                val id = kind + (node.attr("w:id") ?: return@each)
                if (id !in context.mentioned) return@each
                val pictures = ArrayList<ImageBlock>()
                val paragraphs = flatten(DocxStory(context, part).read(node), pictures)
                if (pictures.isNotEmpty()) notes.warn("Pictures in footnotes were left out.")
                // The mark is drawn by the page; the space behind it goes with it.
                out[id] = paragraphs.ifEmpty { listOf(Paragraph()) }.let { listOf(it[0].withoutLeadingSpace()) + it.drop(1) }
            }
        }
        add("fn", "footnotes", "w:footnote")
        add("en", "endnotes", "w:endnote")
        if (out.keys.any { it.startsWith("en") }) notes.warn("Endnotes were turned into footnotes.")
        for (id in context.mentioned) if (id !in out) out[id] = listOf(Paragraph())
        return out
    }
}
