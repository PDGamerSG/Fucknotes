package com.example.fucknotes.document.edit

import com.example.fucknotes.document.Align
import com.example.fucknotes.document.Block
import com.example.fucknotes.document.BuiltInStyles
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ContentsBlock
import com.example.fucknotes.document.DividerBlock
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.ListItem
import com.example.fucknotes.document.PageBreakBlock
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.Script
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.Underline
import com.example.fucknotes.document.baseChar
import com.example.fucknotes.document.newBlockId
import com.example.fucknotes.document.resolved

/**
 * A document with the selection in it: what every edit takes and gives back, and what undo keeps.
 * All edits are pure, and blocks an edit does not touch stay the same objects.
 */
data class EditState(
    val document: RichDocument,
    val selection: DocSelection,
    /** Formatting chosen with nothing selected, for the next typed character only. */
    val pending: CharFormat? = null,
) {
    val caret: DocPosition get() = selection.focus

    companion object {
        /** An opened document, with whatever another program got wrong put right and the caret at the top. */
        fun open(document: RichDocument): EditState {
            val sound = document.repaired()
            return EditState(sound, DocSelection(sound.firstPosition()))
        }
    }
}

fun RichDocument.firstPosition(): DocPosition = when (val first = blocks.first()) {
    is TableBlock -> DocPosition(first.rows.first().cells.first().blocks.first().id, 0)
    else -> DocPosition(first.id, 0)
}

internal fun EditState.at(block: String, offset: Int) = copy(selection = DocSelection(DocPosition(block, offset)), pending = null)
internal fun EditState.caretAt(document: RichDocument, block: String, offset: Int) = EditState(document, DocSelection(DocPosition(block, offset)))

/** Lengths of tables and lists that make no sense, spans out of order and ids used twice break editing. */
fun RichDocument.repaired(): RichDocument {
    val seen = HashSet<String>()
    fun fresh(id: String) = if (id.isNotEmpty() && seen.add(id)) id else newBlockId().also { seen += it }
    fun fix(paragraph: Paragraph): Paragraph {
        val id = fresh(paragraph.id)
        val text = paragraph.text.replace("\r\n", "\n").replace('\r', '\n')
        val spans = normalised(text.length, paragraph.spans)
        return if (id == paragraph.id && spans === paragraph.spans && text == paragraph.text) paragraph else paragraph.copy(id = id, text = text, spans = spans)
    }
    val fixed = ArrayList<Block>(blocks.size + 1)
    for (block in blocks) {
        fixed += when (block) {
            is Paragraph -> fix(block)
            is TableBlock -> {
                val rows = block.rows.filter { it.cells.isNotEmpty() }
                if (rows.isEmpty() || block.columns.isEmpty()) continue
                block.copy(id = fresh(block.id), rows = rows.map { row ->
                    row.copy(cells = row.cells.map { cell -> cell.copy(blocks = cell.blocks.ifEmpty { listOf(Paragraph()) }.map(::fix)) })
                })
            }
            is ImageBlock -> block.copy(id = fresh(block.id))
            is DividerBlock -> block.copy(id = fresh(block.id))
            is PageBreakBlock -> block.copy(id = fresh(block.id))
            is ContentsBlock -> block.copy(id = fresh(block.id))
        }
    }
    // Below a table or a picture at the end there must be a line to write on.
    if (fixed.lastOrNull() !is Paragraph) fixed += Paragraph()
    return copy(blocks = fixed, header = header.map(::fix), footer = footer.map(::fix),
        footnotes = footnotes.mapValues { (_, note) -> note.ifEmpty { listOf(Paragraph()) }.map(::fix) })
}

private const val LIST_INDENT = 36f
private const val LIST_HANG = -18f
private val listFormats = Array(9) { level -> ParagraphFormat(indentStart = LIST_INDENT * (level + 1), firstLine = LIST_HANG) }
private val cellFormat = ParagraphFormat(spaceBefore = 0f, spaceAfter = 0f, lineSpacing = 1f)
private const val FOOTNOTE_SIZE = 9f

/**
 * Every property as the page shows it: Normal, what being in a table cell, a footnote or a list
 * brings with it, the style, then the paragraph itself.
 */
fun RichDocument.shown(paragraph: Paragraph, container: Container = Container.Body): ParagraphFormat {
    val list = paragraph.format.list
    val tight = container is Container.Cell || container is Container.Footnote
    if (list == null && !tight) return resolved(paragraph)
    var format = style(BuiltInStyles.NORMAL).paragraph
    if (tight) format = format.with(cellFormat)
    if (list != null) format = format.with(listFormats[list.level.coerceIn(0, 8)])
    if (paragraph.format.style != BuiltInStyles.NORMAL) format = format.with(style(paragraph.format.style).paragraph)
    return format.with(paragraph.format)
}

/** What text without formatting of its own looks like there. */
fun RichDocument.shownChar(paragraph: Paragraph, container: Container = Container.Body): CharFormat =
    if (container is Container.Footnote && paragraph.format.style == BuiltInStyles.NORMAL)
        baseChar(paragraph).copy(size = FOOTNOTE_SIZE) else baseChar(paragraph)

/** Taken for granted when neither a style nor the text says anything. */
private val unstated = CharFormat(bold = false, italic = false, underline = Underline.NONE, strike = false,
    script = Script.NORMAL, letterSpacing = 0f)

/** What the selection has in common, resolved; without one, what the next character gets. */
fun EditState.commonChar(): CharFormat {
    if (selection.collapsed) {
        val at = document.locate(caret.block) ?: return unstated
        val paragraph = at.block as? Paragraph ?: return unstated
        // The marks under the caret itself count here, so that a link can be shown and edited.
        val own = pending ?: paragraph.typingFormat(caret.offset)
        return unstated.with(document.shownChar(paragraph, at.container)).with(own)
    }
    var common: CharFormat? = null
    for (part in document.selected(selection).paragraphs()) {
        val paragraph = part.block as Paragraph
        val base = unstated.with(document.shownChar(paragraph, part.at.container))
        if (part.start == part.end) {
            if (paragraph.text.isEmpty() && common == null) common = base
            continue
        }
        paragraph.forEachRun(part.start, part.end) { _, _, format ->
            val full = base.with(format)
            common = common?.common(full) ?: full
        }
    }
    return common ?: unstated
}

fun EditState.commonParagraph(): ParagraphFormat {
    val parts = document.selected(selection).paragraphs()
    var common: ParagraphFormat? = null
    for (part in parts) {
        val format = document.shown(part.block as Paragraph, part.at.container).let { it.copy(align = it.align ?: Align.START) }
        val before = common
        common = when {
            before == null || before == format -> format
            else -> ParagraphFormat(
                // The style cannot be null; a mixed selection says so with an empty name.
                if (before.style == format.style) format.style else "",
                format.align.takeIf { it == before.align }, format.spaceBefore.takeIf { it == before.spaceBefore },
                format.spaceAfter.takeIf { it == before.spaceAfter }, format.lineSpacing.takeIf { it == before.lineSpacing },
                format.indentStart.takeIf { it == before.indentStart }, format.indentEnd.takeIf { it == before.indentEnd },
                format.firstLine.takeIf { it == before.firstLine }, format.shading.takeIf { it == before.shading },
                format.border.takeIf { it == before.border }, commonList(before.list, format.list),
                format.pageBreakBefore.takeIf { it == before.pageBreakBefore }, format.keepWithNext.takeIf { it == before.keepWithNext },
                format.code.takeIf { it == before.code },
            )
        }
    }
    return common ?: ParagraphFormat()
}

/** Items of one list differ in level and tick, and are still "a bulleted list". */
private fun commonList(a: ListItem?, b: ListItem?): ListItem? = if (a == null || b == null || a.kind != b.kind) null
    else ListItem(a.kind, minOf(a.level, b.level), if (a.listId == b.listId) a.listId else "", a.marker.takeIf { it == b.marker }, checked = a.checked && b.checked)

/** The selected words, one line for each paragraph and a tab between cells. */
fun EditState.selectedText(): String {
    if (selection.collapsed) return ""
    val selected = document.selected(selection)
    val out = StringBuilder()
    fun table(entries: List<GridEntry>) {
        var row = -1
        for (entry in entries) {
            if (row >= 0) out.append(if (entry.row == row) '\t' else '\n')
            row = entry.row
            entry.cell.blocks.forEachIndexed { i, p -> if (i > 0) out.append(' '); out.append(p.text) }
        }
    }
    selected.cells?.let { range ->
        table(TableGrid(document.blocks[range.table] as TableBlock).inside(range))
        return out.toString().visible()
    }
    selected.parts.forEachIndexed { i, part ->
        if (i > 0) out.append('\n')
        when (val block = part.block) {
            is Paragraph -> out.append(block.text, part.start, part.end)
            is TableBlock -> table(TableGrid(block).entries)
            is ImageBlock -> out.append(block.caption)
            else -> Unit
        }
    }
    return out.toString().visible()
}

private fun String.visible() = if (indexOf(CharFormat.OBJECT) < 0) this else replace(CharFormat.OBJECT.toString(), "")
