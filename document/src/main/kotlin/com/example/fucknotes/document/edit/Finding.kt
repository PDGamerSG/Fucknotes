package com.example.fucknotes.document.edit

import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import java.util.WeakHashMap

data class Match(val block: String, val start: Int, val end: Int) {
    val selection: DocSelection get() = DocSelection(DocPosition(block, start), DocPosition(block, end))
}

/** The places of [query] in one paragraph. */
fun String.matches(query: String, matchCase: Boolean, wholeWord: Boolean): List<Int> {
    if (query.isEmpty()) return emptyList()
    var at = indexOf(query, ignoreCase = !matchCase)
    if (at < 0) return emptyList()
    val found = ArrayList<Int>()
    while (at >= 0) {
        val end = at + query.length
        val whole = !wholeWord || (at == 0 || !this[at - 1].isLetterOrDigit()) && (end == length || !this[end].isLetterOrDigit())
        if (whole) found += at
        at = indexOf(query, if (whole) end else at + 1, ignoreCase = !matchCase)
    }
    return found
}

/** All matches in reading order. Paragraphs that did not change since the last search are not read again. */
class Finder {
    private data class Terms(val query: String, val matchCase: Boolean, val wholeWord: Boolean)
    private var terms: Terms? = null
    // By the words, which edits share; an entry goes when no version of the document has them.
    private var known = WeakHashMap<String, List<Int>>()

    fun find(document: RichDocument, query: String, matchCase: Boolean, wholeWord: Boolean): List<Match> {
        val asked = Terms(query, matchCase, wholeWord)
        if (asked != terms) { terms = asked; known = WeakHashMap() }
        if (query.isEmpty()) return emptyList()
        val matches = ArrayList<Match>()
        document.forEachParagraph { _, _, paragraph ->
            if (paragraph.text.length >= query.length) {
                for (start in known.getOrPut(paragraph.text) { paragraph.text.matches(query, matchCase, wholeWord) }) matches += Match(paragraph.id, start, start + query.length)
            }
        }
        return matches
    }
}

/** Every match becomes [with], each keeping the look of its first letter. */
fun EditState.replaceAll(matches: List<Match>, with: String): EditState {
    if (matches.isEmpty()) return this
    val byBlock = matches.groupBy { it.block }
    val parts = ArrayList<Part>()
    document.forEachParagraph { container, i, p -> if (p.id in byBlock) parts += Part(Location(container, i, p), 0, p.text.length) }
    val changed = changeParts(parts) { part ->
        byBlock.getValue(part.block.id).sortedByDescending { it.start }.fold(part.block as Paragraph) { p, match ->
            p.replaceRange(match.start, match.end, with, p.formatAt(match.start).withoutObjects())
        }
    }
    val caret = changed.document.locate(caret.block)?.block
    return EditState(changed.document, DocSelection(DocPosition(this.caret.block, this.caret.offset.coerceAtMost(caret?.length ?: 0))))
}
