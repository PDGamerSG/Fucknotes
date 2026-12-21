package com.example.fucknotes.document.edit

import com.example.fucknotes.document.Block
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.TableCell
import java.text.BreakIterator

private enum class Kind { SPACE, WORD, IDEOGRAPH, OTHER }

private fun kind(c: Char): Kind = when {
    c.isWhitespace() -> Kind.SPACE
    Character.isIdeographic(c.code) || c in '\u3040'..'\u30FF' -> Kind.IDEOGRAPH
    c.isLetterOrDigit() || c == '_' || c == '\'' || c == '\u2019' || c.isSurrogate() ||
        c.category.let { it == CharCategory.NON_SPACING_MARK || it == CharCategory.COMBINING_SPACING_MARK } -> Kind.WORD
    else -> Kind.OTHER
}

fun nextCharacter(text: String, offset: Int): Int {
    if (offset >= text.length) return text.length
    if (text[offset].code < 0x300 && (offset + 1 >= text.length || text[offset + 1].code < 0x300)) return offset + 1
    val breaks = BreakIterator.getCharacterInstance().apply { setText(text) }
    return breaks.following(offset).takeIf { it != BreakIterator.DONE } ?: text.length
}

fun previousCharacter(text: String, offset: Int): Int {
    if (offset <= 0) return 0
    if (text[offset - 1].code < 0x300) return offset - 1
    val breaks = BreakIterator.getCharacterInstance().apply { setText(text) }
    return breaks.preceding(offset).takeIf { it != BreakIterator.DONE } ?: 0
}

/** The start of the next word, as Ctrl+Right in Word. */
fun nextWord(text: String, offset: Int): Int {
    if (offset >= text.length) return text.length
    var at = offset
    val start = kind(text[at])
    if (start != Kind.SPACE) { at++; while (at < text.length && start != Kind.IDEOGRAPH && kind(text[at]) == start) at++ }
    while (at < text.length && kind(text[at]) == Kind.SPACE) at++
    return at
}

/** The end of this or the next word, as Option+Right on a Mac. */
fun nextWordEnd(text: String, offset: Int): Int {
    var at = offset
    while (at < text.length && kind(text[at]) == Kind.SPACE) at++
    if (at >= text.length) return text.length
    val start = kind(text[at])
    at++
    while (at < text.length && start != Kind.IDEOGRAPH && kind(text[at]) == start) at++
    return at
}

fun previousWord(text: String, offset: Int): Int {
    var at = offset
    while (at > 0 && kind(text[at - 1]) == Kind.SPACE) at--
    if (at == 0) return 0
    val start = kind(text[at - 1])
    at--
    while (at > 0 && start != Kind.IDEOGRAPH && kind(text[at - 1]) == start) at--
    return at
}

/** The word a double click takes: the letters around [offset], or the run of whatever is there. */
fun wordAround(text: String, offset: Int): IntRange {
    if (text.isEmpty()) return IntRange(0, -1)
    var at = offset.coerceIn(0, text.length - 1)
    if (at == offset && at > 0 && kind(text[at]) != Kind.WORD && kind(text[at - 1]) == Kind.WORD) at--
    val here = kind(text[at])
    if (here == Kind.IDEOGRAPH) return at..at
    var start = at
    var end = at + 1
    while (start > 0 && kind(text[start - 1]) == here) start--
    while (end < text.length && kind(text[end]) == here) end++
    return start until end
}

/** The caret stands between two letters of one word. */
fun insideWord(text: String, offset: Int) = offset > 0 && offset < text.length && kind(text[offset]) == Kind.WORD && kind(text[offset - 1]) == Kind.WORD

enum class Step { CHARACTER, WORD, WORD_END }

/**
 * The caret one step on, through paragraphs, cells and past objects. An object the caret comes to is
 * selected as a whole, since there is no place for a caret inside it.
 */
fun EditState.moved(forward: Boolean, step: Step = Step.CHARACTER, extend: Boolean = false): EditState {
    if (!extend && !selection.collapsed) {
        val (start, end) = document.ordered(selection)
        val edge = document.locate((if (forward) end else start).block)
        if (edge?.block is Paragraph) return EditState(document, DocSelection(if (forward) end else start))
        return moveOut(edge ?: return this, forward, false)
    }
    val at = document.locate(caret.block) ?: return this
    val paragraph = at.block as? Paragraph ?: return if (extend && caret.offset != (if (forward) 1 else 0))
        withFocus(DocPosition(at.block.id, if (forward) 1 else 0)) else moveOut(at, forward, extend)
    val text = paragraph.text
    val offset = caret.offset.coerceIn(0, text.length)
    if (if (forward) offset < text.length else offset > 0) {
        val to = when {
            !forward && step == Step.CHARACTER -> previousCharacter(text, offset)
            !forward -> previousWord(text, offset)
            step == Step.CHARACTER -> nextCharacter(text, offset)
            step == Step.WORD -> nextWord(text, offset)
            else -> nextWordEnd(text, offset)
        }
        return land(DocPosition(paragraph.id, to), extend)
    }
    return moveOut(at, forward, extend)
}

private fun EditState.land(position: DocPosition, extend: Boolean) =
    if (extend) withFocus(position) else EditState(document, DocSelection(position))

fun EditState.withFocus(position: DocPosition) = EditState(document, DocSelection(selection.anchor, position))

private fun EditState.moveOut(at: Location, forward: Boolean, extend: Boolean): EditState {
    val items = document.contents(at.container)
    val next = items.getOrNull(at.index + if (forward) 1 else -1)
    if (next != null) return enter(next, forward, extend)
    val cell = at.container as? Container.Cell ?: return this
    val table = document.blocks[cell.table] as TableBlock
    val entries = TableGrid(table).entries
    val here = entries.indexOfFirst { it.sourceRow == cell.row && it.sourceCell == cell.cell }
    val beside = entries.getOrNull(here + if (forward) 1 else -1)
    if (beside != null) return land(if (forward) beside.cell.start() else beside.cell.end(), extend)
    return enter(document.blocks.getOrNull(cell.table + if (forward) 1 else -1) ?: return this, forward, extend)
}

private fun EditState.enter(block: Block, forward: Boolean, extend: Boolean): EditState = when (block) {
    is Paragraph -> land(DocPosition(block.id, if (forward) 0 else block.text.length), extend)
    is TableBlock -> land(if (forward) block.rows.first().cells.first().start() else block.rows.last().cells.last().end(), extend)
    else -> if (extend) withFocus(DocPosition(block.id, if (forward) 1 else 0)) else selectBlock(block)
}

internal fun TableCell.start() = DocPosition(blocks.first().id, 0)
internal fun TableCell.end() = blocks.last().let { DocPosition(it.id, it.text.length) }

/** Tab in a table: the next cell with its words selected; after the last one, a new row. */
fun EditState.nextCell(forward: Boolean): EditState {
    val cell = document.locate(caret.block)?.container as? Container.Cell ?: return this
    val table = document.blocks[cell.table] as TableBlock
    val entries = TableGrid(table).entries
    val target = entries.getOrNull(entries.indexOfFirst { it.sourceRow == cell.row && it.sourceCell == cell.cell } + if (forward) 1 else -1)
    if (target != null) return EditState(document, DocSelection(target.cell.start(), target.cell.end()))
    if (!forward) return this
    return copy(selection = DocSelection(caret)).insertRow(below = true)
}

/** All of the text the caret is in: the body, or one header, footer or note. In a cell, the cell first. */
fun EditState.selectAll(): EditState {
    val at = document.locate(caret.block) ?: return this
    if (at.container is Container.Cell) {
        val blocks = document.contents(at.container)
        val whole = DocSelection(DocPosition(blocks.first().id, 0), DocPosition(blocks.last().id, blocks.last().length))
        if (document.ordered(selection) != (whole.anchor to whole.focus) && blocks.any { it.length > 0 }) return EditState(document, whole)
    }
    val items = if (at.container is Container.Cell) document.blocks else document.contents(at.container)
    fun edge(block: Block, end: Boolean) = if (block is TableBlock) block.rows.let { if (end) it.last().cells.last().end() else it.first().cells.first().start() }
        else DocPosition(block.id, if (end) block.length else 0)
    return EditState(document, DocSelection(edge(items.first(), false), edge(items.last(), true)))
}
