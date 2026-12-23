package com.example.fucknotes.document.edit

import com.example.fucknotes.document.Block
import com.example.fucknotes.document.BuiltInStyles
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.code.CodeLanguages
import com.example.fucknotes.document.code.sameCode
import com.example.fucknotes.document.newBlockId

/** Spaces one press of Tab stands for. */
private const val TAB = 4

val Paragraph.isCode: Boolean get() = format.style == BuiltInStyles.CODE

/** Lines of code that belong together: neighbours in one list of blocks, in one language. */
class CodeBlock(val container: Container, val from: Int, val lines: List<Paragraph>) {
    val until: Int get() = from + lines.size
    /** As stored: null when nobody chose one. */
    val language: String? get() = lines[0].format.code
    val text: String get() = lines.joinToString("\n") { line -> line.text.filter { it != CharFormat.OBJECT } }
}

/** The block of code the paragraph [id] is a line of. */
fun RichDocument.codeBlock(id: String): CodeBlock? {
    val at = locate(id) ?: return null
    if ((at.block as? Paragraph)?.isCode != true) return null
    val items = contents(at.container)
    var from = at.index
    while (from > 0 && sameCode(items[from - 1], at.block)) from--
    var until = at.index + 1
    while (until < items.size && sameCode(at.block, items[until])) until++
    return CodeBlock(at.container, from, items.subList(from, until).map { it as Paragraph })
}

/** Whether everything selected is code. */
fun EditState.inCode(): Boolean {
    if (selection.collapsed) return (document.locate(caret.block)?.block as? Paragraph)?.isCode == true
    val selected = document.selected(selection).parts
    return selected.isNotEmpty() && selected.all { (it.block as? Paragraph)?.isCode == true }
}

/** Only what is part of the text and not of its looks. */
private fun Paragraph.asCode(language: String?): Paragraph =
    mapFormat(0, text.length) { CharFormat(footnote = it.footnote, comment = it.comment, equation = it.equation, field = it.field) }
        .copy(format = ParagraphFormat(BuiltInStyles.CODE, pageBreakBefore = format.pageBreakBefore, code = language))

private fun Paragraph.asText() = copy(format = ParagraphFormat(pageBreakBefore = format.pageBreakBefore))

/**
 * Makes the selected paragraphs a block of code, or gives an empty one its place at the caret. In
 * code it does the opposite: the selected lines, or the whole block around the caret, become text.
 */
fun EditState.toggleCodeBlock(): EditState {
    if (inCode()) {
        val block = if (selection.collapsed) document.codeBlock(caret.block) else null
        val lines = block?.lines?.mapIndexed { i, line -> Part(Location(block.container, block.from + i, line), 0, line.text.length) }
            ?: document.selected(selection).paragraphs()
        return changeParts(lines) { (it.block as Paragraph).asText() }.copy(pending = null)
    }
    if (!selection.collapsed) {
        val parts = document.selected(selection).paragraphs()
        if (parts.isNotEmpty()) return changeParts(parts) { (it.block as Paragraph).asCode(null) }.copy(pending = null).withLineBelow()
    }
    val state = if (selection.collapsed) this else at(caret.block, caret.offset)
    val at = state.document.locate(state.caret.block) ?: return this
    val paragraph = at.block as? Paragraph
    if (paragraph != null && paragraph.text.isEmpty())
        return caretAt(state.document.withBlock(at, paragraph.asCode(null)), paragraph.id, 0).withLineBelow()
    val line = Paragraph(format = ParagraphFormat(BuiltInStyles.CODE))
    return caretAt(state.replaceBlocks(at.container, at.index + 1, at.index + 1, listOf(line)), line.id, 0).withLineBelow()
}

/** Text can always go on below a block of code that ends the document. */
private fun EditState.withLineBelow(): EditState =
    if ((document.blocks.lastOrNull() as? Paragraph)?.isCode != true) this else copy(document = document.copy(blocks = document.blocks + Paragraph()))

/** [language] is an id of [CodeLanguages], or null to work it out from the code. */
fun EditState.setCodeLanguage(language: String?, line: String = caret.block): EditState {
    val block = document.codeBlock(line) ?: return this
    val stored = CodeLanguages.stored(language)
    if (stored == block.language) return this
    val lines = block.lines.map { it.copy(format = it.format.copy(code = stored)) }
    return copy(document = replaceBlocks(block.container, block.from, block.until, lines))
}

/** The caret goes to the text below the block, which gets a new line unless an empty one is there. */
fun EditState.leaveCodeBlock(): EditState {
    val block = document.codeBlock(caret.block) ?: return this
    val below = document.contents(block.container).getOrNull(block.until) as? Paragraph
    if (below != null && below.text.isEmpty() && !below.isCode) return at(below.id, 0)
    val line = Paragraph()
    return caretAt(replaceBlocks(block.container, block.until, block.until, listOf(line)), line.id, 0)
}

/** Enter in code: the new line begins as far in as this one. After two empty lines at the end it leaves the block. */
fun EditState.enterInCode(): EditState {
    val state = ready()
    val at = state.document.locate(state.caret.block) ?: return state
    val paragraph = at.block as? Paragraph ?: return state
    val block = state.document.codeBlock(paragraph.id) ?: return state.splitParagraph()
    val line = at.index - block.from
    if (selection.collapsed && line == block.lines.size - 1 && line >= 2 && paragraph.text.isBlank() && block.lines[line - 1].text.isBlank()) {
        val out = state.leaveCodeBlock()
        return out.copy(document = out.replaceBlocks(at.container, at.index - 1, at.index + 1, emptyList()))
    }
    val offset = state.caret.offset
    if (offset == 0) return state.splitParagraph()
    val start = paragraph.text.lastIndexOf('\n', offset - 1) + 1
    val margin = paragraph.text.substring(start, offset).takeWhile { it == ' ' || it == '\t' }
    val rest = paragraph.slice(offset, paragraph.text.length).copy(id = newBlockId(), format = paragraph.format.copy(pageBreakBefore = null))
    val next = if (margin.isEmpty()) rest else rest.replaceRange(0, 0, margin, CharFormat.Plain)
    return state.caretAt(state.replaceBlocks(at.container, at.index, at.index + 1, listOf(paragraph.slice(0, offset), next)), next.id, margin.length)
}

/** Tab in code: spaces up to the next stop, or every selected line further in, and with [by] below 0 further out. */
fun EditState.indentCode(by: Int): EditState {
    if (by > 0 && selection.collapsed) {
        val paragraph = document.locate(caret.block)?.block as? Paragraph ?: return this
        val column = caret.offset - (paragraph.text.lastIndexOf('\n', caret.offset - 1) + 1)
        return insertText(" ".repeat(TAB - column % TAB))
    }
    val all = document.selected(selection).paragraphs()
    // A selection that ends in front of a line does not take that line along.
    val parts = if (all.size > 1 && all.last().end == 0) all.dropLast(1) else all
    val moved = HashMap<String, Int>()
    val changed = changeParts(parts) { part ->
        val line = part.block as Paragraph
        val step = when {
            by > 0 -> if (line.text.isEmpty()) 0 else TAB
            line.text.startsWith('\t') -> -1
            else -> -minOf(TAB, line.text.length - line.text.trimStart(' ').length)
        }
        if (step == 0) return@changeParts line
        moved[line.id] = step
        if (step > 0) line.replaceRange(0, 0, " ".repeat(step), CharFormat.Plain) else line.replaceRange(0, -step, "", CharFormat.Plain)
    }
    if (moved.isEmpty()) return this
    fun shift(p: DocPosition): DocPosition {
        val step = moved[p.block] ?: return p
        // The start of a selection stays in front of the line, so that Tab can be pressed again.
        return if (p.offset == 0 && !selection.collapsed) p else p.copy(offset = maxOf(0, p.offset + step))
    }
    return changed.copy(selection = DocSelection(shift(selection.anchor), shift(selection.focus)), pending = null)
}

/** All of the block around the caret, or null when it is selected already or there is none. */
fun EditState.selectCodeBlock(): EditState? {
    val block = document.codeBlock(selection.focus.block) ?: return null
    val whole = DocSelection(DocPosition(block.lines.first().id, 0), DocPosition(block.lines.last().id, block.lines.last().text.length))
    if (document.ordered(selection) == (whole.anchor to whole.focus)) return null
    return copy(selection = whole, pending = null)
}

/** Backspace where it means more than one character in code: null everywhere else. */
internal fun EditState.deleteBackwardInCode(at: Location, paragraph: Paragraph): EditState? {
    if (!paragraph.isCode) return null
    val offset = caret.offset
    if (offset == 0) {
        val above: Block? = document.contents(at.container).getOrNull(at.index - 1)
        if (above != null && sameCode(above, paragraph)) return null
        return caretAt(document.withBlock(at, paragraph.asText()), paragraph.id, 0)
    }
    val margin = paragraph.text.substring(paragraph.text.lastIndexOf('\n', offset - 1) + 1, offset)
    if (margin.length < 2 || margin.any { it != ' ' }) return null
    val back = (margin.length - 1) % TAB + 1
    return deleteRange(DocPosition(paragraph.id, offset - back), caret)
}

/** Three backticks at the start of a line begin a block of code, with the words behind them in it. */
internal fun EditState.fence(at: Location, paragraph: Paragraph, offset: Int): EditState? {
    if (offset != 3 || !paragraph.text.startsWith("```") || paragraph.format.list != null) return null
    val rest = paragraph.slice(offset, paragraph.text.length).asCode(null)
    return caretAt(document.withBlock(at, rest), paragraph.id, 0).withLineBelow()
}
