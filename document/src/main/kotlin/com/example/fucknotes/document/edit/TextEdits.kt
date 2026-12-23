package com.example.fucknotes.document.edit

import com.example.fucknotes.document.Block
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ContentsBlock
import com.example.fucknotes.document.DividerBlock
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.ListItem
import com.example.fucknotes.document.PageBreakBlock
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.Span
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.newBlockId

/** Types [text] over the selection. Line ends in it start new paragraphs. */
fun EditState.insertText(text: String, format: CharFormat? = null): EditState {
    val state = ready()
    val at = state.document.locate(state.caret.block) ?: return this
    val paragraph = at.block as? Paragraph ?: return this
    val chosen = (format ?: state.pending ?: pending ?: typedOver() ?: paragraph.typingFormat(state.caret.offset))
        // A comment whose last words were just replaced is gone, and so must be its mark.
        .let { if (it.comment == null || it.comment in state.document.comments) it else it.copy(comment = null) }
    val offset = state.caret.offset.coerceIn(0, paragraph.text.length)
    val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    if (lines.size == 1) {
        if (text.isEmpty()) return state
        val changed = paragraph.replaceRange(offset, offset, text, chosen)
        return caretAt(state.document.withBlock(at, changed), paragraph.id, offset + text.length)
    }
    val first = paragraph.slice(0, offset).let { it.replaceRange(offset, offset, lines.first(), chosen) }
    val middle = lines.subList(1, lines.size - 1).map { Paragraph(text = it, spans = normalised(it.length, listOf(Span(0, it.length, chosen))), format = paragraph.format) }
    val rest = paragraph.slice(offset, paragraph.text.length)
    val last = Paragraph(format = paragraph.format).replaceRange(0, 0, lines.last(), chosen).plus(rest)
    return caretAt(state.replaceBlocks(at.container, at.index, at.index + 1, listOf(first) + middle + last), last.id, lines.last().length)
}

/** Shift+Enter: a new line in the same paragraph, stored as a line feed in its text. */
fun EditState.insertLineBreak(): EditState {
    val state = ready()
    val at = state.document.locate(state.caret.block) ?: return this
    val paragraph = at.block as? Paragraph ?: return this
    val offset = state.caret.offset
    val look = state.pending ?: paragraph.typingFormat(offset)
    return caretAt(state.document.withBlock(at, paragraph.replaceRange(offset, offset, "\n", look)), paragraph.id, offset + 1)
}

/** Text typed over a selection looks like the start of what it replaces. */
private fun EditState.typedOver(): CharFormat? {
    if (selection.collapsed) return null
    val part = document.selected(selection).paragraphs().firstOrNull { it.end > it.start } ?: return null
    return (part.block as Paragraph).formatAt(part.start).withoutObjects().copy(link = null, comment = null)
}

/** The state with nothing selected and the caret in a paragraph, making one where there is none. */
internal fun EditState.ready(): EditState {
    val only = if (selection.collapsed) null else document.selected(selection).parts.singleOrNull()?.takeIf { it.block !is Paragraph && it.whole }
    if (only != null) {
        // What is typed over a picture stands where it was, not in the paragraph after it.
        val line = Paragraph()
        return caretAt(replaceBlocks(only.at.container, only.at.index, only.at.index + 1, listOf(line)), line.id, 0)
            .pruned(listOf(only.block).paragraphsOnly())
    }
    val state = if (selection.collapsed) this else deleteSelection()
    val at = state.document.locate(state.caret.block) ?: return state.at(state.document.firstPosition().block, 0)
    if (at.block is Paragraph) return state
    val fresh = Paragraph()
    val index = at.index + if (state.caret.offset > 0) 1 else 0
    return state.caretAt(state.replaceBlocks(at.container, index, index, listOf(fresh)), fresh.id, 0)
}

internal fun EditState.replaceBlocks(container: Container, from: Int, to: Int, items: List<Block>): RichDocument =
    document.withContents(container, document.contents(container).splice(from, to, items))

/** Enter: the paragraph parts at the caret, and an empty list item leaves its list. */
fun EditState.splitParagraph(): EditState {
    if (!selection.collapsed) {
        val selected = document.selected(selection)
        val only = selected.parts.singleOrNull()
        // Enter on a picture gives a line under it instead of taking it away.
        if (only != null && only.block !is Paragraph) {
            val next = Paragraph()
            return caretAt(replaceBlocks(only.at.container, only.at.index + 1, only.at.index + 1, listOf(next)), next.id, 0)
        }
    }
    val state = ready()
    val at = state.document.locate(state.caret.block) ?: return state
    val paragraph = at.block as Paragraph
    val offset = state.caret.offset
    val list = paragraph.format.list
    if (list != null && paragraph.text.isEmpty()) {
        val out = if (list.level > 0) list.copy(level = list.level - 1, marker = null, startAt = null) else null
        return state.caretAt(state.document.withBlock(at, paragraph.copy(format = paragraph.format.copy(list = out))), paragraph.id, 0)
    }
    // In front of a table that starts the document there is no other way to get a line.
    if (at.container is Container.Cell && at.container.table == 0 && at.container.row == 0 && at.container.cell == 0 && at.index == 0 &&
        offset == 0 && paragraph.text.isNotEmpty()) {
        val above = Paragraph()
        return state.caretAt(state.replaceBlocks(Container.Body, 0, 0, listOf(above)), above.id, 0)
    }
    val typing = state.pending ?: paragraph.typingFormat(offset)
    if (offset == 0 && paragraph.text.isNotEmpty()) {
        // The words keep their paragraph, so comments, links to it and the caret stay with them.
        val above = Paragraph(format = paragraph.format.copy(list = list?.copy(checked = false), pageBreakBefore = paragraph.format.pageBreakBefore))
        val below = if (paragraph.format.pageBreakBefore == true) paragraph.copy(format = paragraph.format.copy(pageBreakBefore = null)) else paragraph
        val started = below.withoutRestart(list)
        return state.caretAt(state.replaceBlocks(at.container, at.index, at.index + 1, listOf(above, started)), paragraph.id, 0)
    }
    val style = state.document.style(paragraph.format.style)
    val atEnd = offset == paragraph.text.length
    val format = when {
        atEnd && style.next != style.name -> ParagraphFormat(style.next, align = paragraph.format.align, list = list)
        else -> paragraph.format.copy(pageBreakBefore = null)
    }.copy(list = list?.copy(checked = false, startAt = null))
    val next = paragraph.slice(offset, paragraph.text.length).copy(id = newBlockId(), format = format)
    val document = state.replaceBlocks(at.container, at.index, at.index + 1, listOf(paragraph.slice(0, offset), next))
    val keeps = next.text.isEmpty() && format.style == paragraph.format.style
    return state.caretAt(document, next.id, 0).copy(pending = typing.takeIf { keeps && !it.isPlain })
}

private fun Paragraph.withoutRestart(list: ListItem?) =
    if (list?.startAt == null) this else copy(format = format.copy(list = list.copy(startAt = null)))

/** Backspace. */
fun EditState.deleteBackward(byWord: Boolean = false): EditState {
    if (!selection.collapsed) return deleteSelection()
    val at = document.locate(caret.block) ?: return this
    val paragraph = at.block as? Paragraph ?: return selectBlock(at.block)
    if (!byWord || caret.offset == 0) deleteBackwardInCode(at, paragraph)?.let { return it }
    if (caret.offset > 0) {
        val from = if (byWord) previousWord(paragraph.text, caret.offset) else previousCharacter(paragraph.text, caret.offset)
        return deleteRange(DocPosition(paragraph.id, from), caret)
    }
    val format = paragraph.format
    if (format.list != null) return caretAt(document.withBlock(at, paragraph.copy(format = format.copy(list = null))), paragraph.id, 0)
    if ((format.indentStart ?: 0f) > 0f || (format.firstLine ?: 0f) != 0f)
        return caretAt(document.withBlock(at, paragraph.copy(format = format.copy(indentStart = null, firstLine = null))), paragraph.id, 0)
    if (at.index == 0) return this
    return when (val before = document.contents(at.container)[at.index - 1]) {
        is Paragraph -> {
            val end = before.text.length
            // An empty line above goes; the words below keep their own style.
            val joined = if (before.text.isEmpty()) paragraph.copy(id = before.id) else before.plus(paragraph)
            caretAt(replaceBlocks(at.container, at.index - 1, at.index + 1, listOf(joined)), before.id, end)
        }
        is DividerBlock, is PageBreakBlock -> caretAt(replaceBlocks(at.container, at.index - 1, at.index, emptyList()), paragraph.id, 0)
        is TableBlock -> {
            val last = before.rows.last().cells.last().blocks.last()
            val removable = paragraph.text.isEmpty() && at.index < document.blocks.size - 1
            caretAt(if (removable) replaceBlocks(at.container, at.index, at.index + 1, emptyList()) else document, last.id, last.text.length)
        }
        is ImageBlock, is ContentsBlock -> selectBlock(before)
    }
}

/** The Delete key. */
fun EditState.deleteForward(byWord: Boolean = false): EditState {
    if (!selection.collapsed) return deleteSelection()
    val at = document.locate(caret.block) ?: return this
    val paragraph = at.block as? Paragraph ?: return selectBlock(at.block)
    if (caret.offset < paragraph.text.length) {
        val to = if (byWord) nextWord(paragraph.text, caret.offset) else nextCharacter(paragraph.text, caret.offset)
        return deleteRange(caret, DocPosition(paragraph.id, to))
    }
    val items = document.contents(at.container)
    if (at.index == items.size - 1) return this
    return when (val after = items[at.index + 1]) {
        is Paragraph -> {
            val joined = if (paragraph.text.isEmpty()) after.copy(id = paragraph.id) else paragraph.plus(after)
            caretAt(replaceBlocks(at.container, at.index, at.index + 2, listOf(joined)), paragraph.id, caret.offset)
        }
        is DividerBlock, is PageBreakBlock -> caretAt(replaceBlocks(at.container, at.index + 1, at.index + 2, emptyList()), paragraph.id, caret.offset)
        is TableBlock -> if (paragraph.text.isEmpty()) {
            val first = after.rows.first().cells.first().blocks.first()
            caretAt(replaceBlocks(at.container, at.index, at.index + 1, emptyList()), first.id, 0)
        } else this
        is ImageBlock, is ContentsBlock -> selectBlock(after)
    }
}

/** The whole of a picture, a rule or another block that is not text. */
fun EditState.selectBlock(block: Block) = EditState(document, DocSelection(DocPosition(block.id, 0), DocPosition(block.id, block.length)))

fun EditState.deleteRange(from: DocPosition, to: DocPosition): EditState = copy(selection = DocSelection(from, to)).deleteSelection()

fun EditState.deleteSelection(): EditState {
    if (selection.collapsed) return this
    val selected = document.selected(selection)
    val parts = selected.parts
    if (parts.isEmpty()) return this
    selected.cells?.let { return emptyCells(it) }
    val first = parts.first()
    val last = parts.last()
    if (parts.size == 1 && first.block is Paragraph) {
        val paragraph = first.block as Paragraph
        if (first.start == first.end) return at(paragraph.id, first.start)
        val removed = paragraph.slice(first.start, first.end)
        val kept = paragraph.replaceRange(first.start, first.end, "", CharFormat.Plain)
        // What is typed next looks like what was taken away, as long as nothing else happens first.
        val typing = paragraph.formatAt(first.start).withoutObjects().copy(link = null, comment = null)
        return caretAt(document.withBlock(first.at, kept), paragraph.id, first.start)
            .copy(pending = typing.takeIf { !it.isPlain && kept.typingFormat(first.start) != it }).pruned(listOf(removed))
    }
    // An end at the very edge of an object covers nothing of it.
    val from = if (first.block !is Paragraph && first.start == 1) first.at.index + 1 else first.at.index
    val until = if (last.block !is Paragraph && last.end == 0) last.at.index else last.at.index + 1
    val head = (first.block as? Paragraph)?.slice(0, first.start)
    val tail = (last.block as? Paragraph)?.takeIf { last !== first }?.slice(last.end, (last.block as Paragraph).text.length)
    val joined = when {
        head != null && tail != null -> if (head.text.isEmpty()) tail.copy(id = head.id) else head.plus(tail)
        else -> head ?: tail
    }
    val items = document.contents(first.at.container)
    val removed = parts.filter { it.block is Paragraph }.map { (it.block as Paragraph).slice(it.start, it.end) } +
        items.subList(from, maxOf(from, until)).filterIsInstance<TableBlock>().flatMap { listOf<Block>(it).paragraphsOnly() }
    var remaining = items.splice(from, maxOf(from, until), listOfNotNull(joined))
    if (joined != null) {
        if (remaining.last() !is Paragraph) remaining = remaining + Paragraph()
        return caretAt(document.withContents(first.at.container, remaining), joined.id, head?.text?.length ?: 0).pruned(removed)
    }
    // Only objects went: the caret goes to the words after them, or before them.
    if (remaining.lastOrNull() !is Paragraph) remaining = remaining + Paragraph()
    val document = document.withContents(first.at.container, remaining)
    val next = remaining.getOrNull(from)
    val position = when {
        next is Paragraph -> DocPosition(next.id, 0)
        from > 0 && remaining[from - 1] is Paragraph -> (remaining[from - 1] as Paragraph).let { DocPosition(it.id, it.text.length) }
        else -> {
            val line = Paragraph()
            return caretAt(document.withContents(first.at.container, remaining.splice(from, from, listOf(line))), line.id, 0).pruned(removed)
        }
    }
    return EditState(document, DocSelection(position)).pruned(removed)
}

/** Notes and comments whose mark was deleted go too; undo has the document that still held them. */
internal fun EditState.pruned(removed: List<Paragraph>): EditState {
    if (document.footnotes.isEmpty() && document.comments.isEmpty()) return this
    if (removed.none { p -> p.spans.any { it.format.footnote != null || it.format.comment != null } }) return this
    val notes = HashSet<String>()
    val comments = HashSet<String>()
    document.forEachParagraph { _, _, p ->
        for (span in p.spans) { span.format.footnote?.let(notes::add); span.format.comment?.let(comments::add) }
    }
    return copy(document = document.copy(footnotes = document.footnotes.filterKeys { it in notes }, comments = document.comments.filterKeys { it in comments }))
}
