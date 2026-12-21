package com.example.fucknotes.document.edit

import com.example.fucknotes.document.Block
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.Comment
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.newBlockId

/**
 * Puts a block that is not text at the caret, in the body: words around the caret part, and an empty
 * line gives its place. From a cell it goes under the table, as cells and page margins hold only text.
 */
fun EditState.insertBlock(block: Block): EditState {
    val state = if (selection.collapsed) this else deleteSelection()
    val at = state.document.locate(state.caret.block) ?: return this
    val blocks = state.document.blocks
    val (from, to, around) = when (val container = at.container) {
        Container.Body -> {
            val paragraph = at.block as? Paragraph
            when {
                paragraph == null -> Triple(at.index + 1, at.index + 1, listOf(block))
                paragraph.text.isEmpty() && at.index < blocks.size - 1 && blocks[at.index + 1] is Paragraph -> Triple(at.index, at.index + 1, listOf(block))
                paragraph.text.isEmpty() -> Triple(at.index, at.index, listOf(block))
                state.caret.offset == 0 -> Triple(at.index, at.index, listOf(block))
                state.caret.offset == paragraph.text.length -> Triple(at.index + 1, at.index + 1, listOf(block))
                else -> Triple(at.index, at.index + 1, listOf(paragraph.slice(0, state.caret.offset), block,
                    paragraph.slice(state.caret.offset, paragraph.text.length).copy(id = newBlockId())))
            }
        }
        is Container.Cell -> Triple(container.table + 1, container.table + 1, listOf(block))
        else -> Triple(blocks.size, blocks.size, listOf(block))
    }
    var items = blocks.splice(from, to, around)
    val index = items.indexOfFirst { it === block }
    if (items.getOrNull(index + 1) !is Paragraph) items = items.splice(index + 1, index + 1, listOf(Paragraph()))
    return EditState(state.document.copy(blocks = items), DocSelection(DocPosition(items[index + 1].id, 0)))
}

private const val POINTS_PER_PIXEL = 0.75f

/** At its natural size, or as large as the text column allows. */
fun EditState.insertImage(sha256: String, extension: String, pixelWidth: Int, pixelHeight: Int): EditState {
    val width = pixelWidth.coerceAtLeast(1) * POINTS_PER_PIXEL
    val height = pixelHeight.coerceAtLeast(1) * POINTS_PER_PIXEL
    val scale = minOf(1f, document.setup.contentWidth / width, document.setup.contentHeight * 0.9f / height)
    return insertBlock(ImageBlock(sha256 = sha256, extension = extension, width = width * scale, height = height * scale))
}

/** Moves a picture or another block to stand in front of what is at [index] now. */
fun EditState.moveBlock(id: String, index: Int): EditState {
    val from = document.blocks.indexOfFirst { it.id == id }
    if (from < 0 || index == from || index == from + 1) return this
    val block = document.blocks[from]
    val without = document.blocks.toMutableList().apply { removeAt(from) }
    without.add((if (index > from) index - 1 else index).coerceIn(0, without.size), block)
    if (without.last() !is Paragraph) without += Paragraph()
    return EditState(document.copy(blocks = without), selectBlock(block).selection)
}

fun EditState.updateImage(image: ImageBlock): EditState {
    val at = document.locate(image.id)?.takeIf { it.block is ImageBlock } ?: return this
    return copy(document = document.withBlock(at, image))
}

/** Inserts one inline object: an equation, a note's mark, a field. */
fun EditState.insertObject(format: CharFormat): EditState {
    val state = ready()
    val paragraph = state.document.locate(state.caret.block)?.block as? Paragraph ?: return this
    val look = (state.pending ?: paragraph.typingFormat(state.caret.offset)).copy(link = null, script = null)
    return state.copy(pending = null).insertText(CharFormat.OBJECT.toString(), look.with(format))
}

fun EditState.insertFootnote(text: String): EditState {
    val at = document.locate(caret.block) ?: return this
    if (at.container !is Container.Body && at.container !is Container.Cell) return this
    // The mark goes after the selected words, which stay.
    val end = copy(selection = DocSelection(document.ordered(selection).second), pending = null)
    val id = newBlockId()
    val note = Paragraph(text = text)
    val marked = end.insertObject(CharFormat(footnote = id))
    val document = marked.document.copy(footnotes = marked.document.footnotes + (id to listOf(note)))
    return if (text.isEmpty()) EditState(document, DocSelection(DocPosition(note.id, 0))) else marked.copy(document = document)
}

/** The numbers of the notes, in the order their marks appear. */
fun RichDocument.footnoteNumbers(): Map<String, Int> {
    if (footnotes.isEmpty()) return emptyMap()
    val numbers = LinkedHashMap<String, Int>()
    forEachParagraph { _, _, paragraph ->
        for (span in paragraph.spans) span.format.footnote?.let { if (it in footnotes) numbers.getOrPut(it) { numbers.size + 1 } }
    }
    return numbers
}

/** A comment on the selection, or on the word at the caret. */
fun EditState.addComment(text: String, author: String, now: Long): EditState {
    val state = overWord() ?: return this
    val id = newBlockId()
    val marked = state.changeParts(document.selected(state.selection).paragraphs()) { part ->
        (part.block as Paragraph).mapFormat(part.start, part.end) { it.copy(comment = id) }
    }
    if (marked.document === document) return this
    return copy(document = marked.document.copy(comments = document.comments + (id to Comment(author, text, now))), pending = null)
}

/** Resolving again opens it again. */
fun EditState.resolveComment(id: String, delete: Boolean): EditState {
    val comment = document.comments[id] ?: return this
    if (!delete) return copy(document = document.copy(comments = document.comments + (id to comment.copy(resolved = !comment.resolved))))
    val parts = ArrayList<Part>()
    document.forEachParagraph { container, i, p -> if (p.spans.any { it.format.comment == id }) parts += Part(Location(container, i, p), 0, p.text.length) }
    val cleared = changeParts(parts) { part ->
        (part.block as Paragraph).mapFormat(0, part.end) { if (it.comment == id) it.copy(comment = null) else it }
    }
    return cleared.copy(document = cleared.document.copy(comments = document.comments - id), pending = null)
}

/** The selection, or the word at the caret as one; null where there is no word. */
private fun EditState.overWord(): EditState? {
    if (!selection.collapsed) return this
    val paragraph = document.locate(caret.block)?.block as? Paragraph ?: return null
    val word = wordAround(paragraph.text, caret.offset)
    if (word.isEmpty() || paragraph.text.substring(word).isBlank()) return null
    return copy(selection = DocSelection(DocPosition(paragraph.id, word.first), DocPosition(paragraph.id, word.last + 1)))
}

/** The whole link the caret touches. */
fun EditState.linkRange(): DocSelection? {
    val paragraph = document.locate(caret.block)?.block as? Paragraph ?: return null
    val offset = caret.offset
    val link = (if (offset < paragraph.text.length) paragraph.formatAt(offset).link else null) ?: (if (offset > 0) paragraph.formatAt(offset - 1).link else null) ?: return null
    var start = offset
    var end = offset
    while (start > 0 && paragraph.formatAt(start - 1).link == link) start--
    while (end < paragraph.text.length && paragraph.formatAt(end).link == link) end++
    return DocSelection(DocPosition(paragraph.id, start), DocPosition(paragraph.id, end))
}

/** Links the selection, the link at the caret, or new words; no address takes the link away. */
fun EditState.setLink(address: String?, text: String?): EditState {
    val target = if (address.isNullOrBlank()) null else fullAddress(address)
    val state = if (selection.collapsed) linkRange()?.let { copy(selection = it, pending = null) } ?: this else this
    if (state.selection.collapsed) {
        if (target == null) return this
        val words = text?.ifBlank { null } ?: address!!
        val paragraph = state.ready().let { s -> s.document.locate(s.caret.block)?.block as? Paragraph } ?: return this
        val look = (pending ?: paragraph.typingFormat(caret.offset)).copy(link = target)
        return insertText(words, look)
    }
    if (!text.isNullOrEmpty() && target != null && text != state.selectedText()) {
        val part = document.selected(state.selection).paragraphs().firstOrNull() ?: return this
        return state.insertText(text, (part.block as Paragraph).formatAt(part.start).withoutObjects().copy(link = target))
    }
    val linked = state.changeParts(document.selected(state.selection).paragraphs()) { part ->
        (part.block as Paragraph).mapFormat(part.start, part.end) { it.copy(link = target) }
    }
    return linked.copy(selection = if (selection.collapsed) DocSelection(caret) else selection)
}

/** "example.com" is meant as a web page, "a@b.c" as an address to write to. */
fun fullAddress(address: String): String {
    val trimmed = address.trim()
    return when {
        trimmed.startsWith("#") || Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(trimmed) -> trimmed
        Regex("^[^\\s@/]+@[^\\s@/]+\\.[^\\s@/]+$").matches(trimmed) -> "mailto:$trimmed"
        else -> "https://$trimmed"
    }
}
