package com.example.fucknotes.document.ui.engine

import com.example.fucknotes.document.BuiltInStyles
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ContentsBlock
import com.example.fucknotes.document.Field
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.NamedStyle
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.code.CodeLine
import com.example.fucknotes.document.edit.Container
import com.example.fucknotes.document.edit.forEachParagraph
import com.example.fucknotes.document.edit.listNumbers
import java.util.IdentityHashMap

/** Stand-ins for "in some cell" and "in some note": which one makes no difference to the layout. */
internal val CELL = Container.Cell(0, 0, 0)
internal val NOTE = Container.Footnote("")

/** What a paragraph gets from the ones before it: list numbers by paragraph, note numbers by note, and how each line of code is read. */
internal class Numbering(val labels: Map<String, String>, val notes: Map<String, Int>, val code: Map<String, CodeLine> = emptyMap()) {
    fun sameAs(other: Numbering) = labels == other.labels && notes == other.notes && code == other.code
}

/** One heading a table of contents lists. */
internal data class Heading(val block: String, val level: Int, val text: String)

internal class ContentsLayout(val block: ContentsBlock, val headings: List<Heading>, val title: ShapedWords, val entries: List<ShapedWords>, val tops: FloatArray, val width: Float) {
    /** Line 0 is the title. */
    val lineCount: Int get() = tops.size - 1
    fun indent(line: Int): Float = if (line == 0) 0f else (headings[line - 1].level - 1) * 12f
}

/**
 * Lays out single blocks and remembers them by identity: an edit makes new objects for exactly the
 * blocks it touches, so everything else is found again without being looked at.
 */
internal class Typesetter(val shaper: Shaper) {
    private val shaping = ParagraphShaping(shaper)
    private var paragraphs = IdentityHashMap<Paragraph, ParagraphLayout>()
    private var tables = IdentityHashMap<TableBlock, TableLayout>()
    private val captions = IdentityHashMap<ImageBlock, Paragraph>()
    private var contents: ContentsLayout? = null
    private var styles: Map<String, NamedStyle> = emptyMap()
    /** How many paragraphs were shaped since the start; tests read it. */
    var shaped = 0
        private set

    /** Styles change every paragraph that uses them, so nothing remembered holds any longer. */
    fun prepare(document: RichDocument) {
        if (document.styles != styles) forget()
        styles = document.styles
        // Undo and typing leave old versions behind; past a point the live ones are cheaper to keep alone.
        if (paragraphs.size > 2000 && paragraphs.size > document.blocks.size * 4) forgetUnused(document)
    }

    fun forget() { paragraphs.clear(); tables.clear(); captions.clear(); contents = null }

    private fun forgetUnused(document: RichDocument) {
        val kept = IdentityHashMap<Paragraph, ParagraphLayout>()
        document.forEachParagraph { _, _, p -> paragraphs[p]?.let { kept[p] = it } }
        if (kept.size * 2 > paragraphs.size) return
        paragraphs = kept
        tables = IdentityHashMap()
    }

    fun paragraph(document: RichDocument, paragraph: Paragraph, width: Float, container: Container, numbering: Numbering,
                  beside: Beside? = null, fields: FieldValues = FieldValues(null, null)): ParagraphLayout {
        val key = LayoutKey(width, container, numbering.labels[paragraph.id].takeIf { paragraph.format.list != null }, beside, marks(paragraph, numbering, fields), numbering.code[paragraph.id])
        paragraphs[paragraph]?.let { if (it.key == key) return it }
        shaped++
        return shaping.layOut(document, paragraph, key, numbering.notes, fields).also { paragraphs[paragraph] = it }
    }

    private val margins = HashMap<Pair<Paragraph, FieldValues>, ParagraphLayout>()

    /** Header and footer lines as one page shows them. Only for the thread that draws, unlike the rest. */
    fun margin(document: RichDocument, paragraph: Paragraph, width: Float, fields: FieldValues): ParagraphLayout {
        val needed = if (paragraph.spans.any { it.format.field == Field.PAGE || it.format.field == Field.PAGES }) fields else FieldValues(null, null)
        val key = LayoutKey(width, Container.Header, marginLabel(document, paragraph), null, marks(paragraph, Numbering(emptyMap(), emptyMap()), needed))
        margins[paragraph to needed]?.let { if (it.key == key && it.paragraph === paragraph && marginStyles === document.styles) return it }
        if (margins.size > 300 || marginStyles !== document.styles) margins.clear()
        marginStyles = document.styles
        return shaping.layOut(document, paragraph, key, emptyMap(), needed).also { margins[paragraph to needed] = it }
    }
    private var marginStyles: Map<String, NamedStyle>? = null
    private fun marginLabel(document: RichDocument, paragraph: Paragraph) = if (paragraph.format.list == null) null else document.listNumbers()[paragraph.id]

    private fun marks(paragraph: Paragraph, numbering: Numbering, fields: FieldValues): List<String> {
        var marks: ArrayList<String>? = null
        for (span in paragraph.spans) {
            val mark = when {
                span.format.footnote != null -> numbering.notes[span.format.footnote].toString()
                span.format.field != null -> when (span.format.field) {
                    Field.PAGE -> "${fields.page}"
                    Field.PAGES -> "${fields.pages}"
                    Field.TITLE -> shaper.title()
                    else -> ""
                }
                else -> continue
            }
            marks = (marks ?: ArrayList()).also { it += mark }
        }
        return marks ?: emptyList()
    }

    fun table(document: RichDocument, table: TableBlock, numbering: Numbering): TableLayout {
        tables[table]?.let { if (it.numbering === numbering) return it }
        return layOutTable(document, table, numbering).also { tables[table] = it }
    }

    /** The words under a picture as a paragraph, always the same one for the same picture. */
    fun caption(image: ImageBlock): Paragraph = captions.getOrPut(image) { Paragraph(image.id, image.caption, format = ParagraphFormat("Caption")) }

    fun contents(document: RichDocument, block: ContentsBlock, headings: List<Heading>, width: Float): ContentsLayout {
        val listed = headings.filter { it.level <= block.maxLevel && it.text.isNotBlank() }
        contents?.let { if (it.block === block && it.headings == listed && it.width == width) return it }
        val normal = document.style(BuiltInStyles.NORMAL)
        val look = ParagraphShaping.wordLook(normal.char)
        val title = ParagraphShaping.wordLook(normal.char.with(document.style("Heading 1").char))
        fun line(format: CharFormat) = shaper.metrics(format.font ?: BuiltInStyles.DEFAULT_FONT).line * (format.size ?: 11f)
        val tops = FloatArray(listed.size + 2)
        tops[1] = if (block.title.isBlank()) 0f else line(title) + 6f
        for (i in listed.indices) tops[i + 2] = tops[i + 1] + line(look) * 1.15f + 3f
        return ContentsLayout(block, listed, shaper.words(block.title.ifBlank { " " }, title), listed.map { shaper.words(it.text, look) }, tops, width).also { contents = it }
    }
}

internal fun RichDocument.headings(): List<Heading> {
    val found = ArrayList<Heading>()
    for (block in blocks) {
        if (block !is Paragraph || block.format.style == BuiltInStyles.NORMAL) continue
        val level = style(block.format.style).outline
        if (level > 0) found += Heading(block.id, level, block.text.replace(CharFormat.OBJECT, ' ').trim())
    }
    return found
}
