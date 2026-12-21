package com.example.fucknotes.document.edit

import com.example.fucknotes.document.DividerBlock
import com.example.fucknotes.document.ListItem
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.newBlockId

private val webAddress = Regex("(?:https?://|www\\.)[^\\s<>\"]+[^\\s<>\".,;:!?)\\]]$")
private val mailAddress = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,}$")
private val numberStart = Regex("^(\\d{1,3})([.)])$")

/**
 * What Word turns typed text into, looked at right after [typed] was put in front of the caret. Null
 * when there is nothing to do. It is a step of its own, so one Undo gives back what was typed.
 */
fun EditState.autoformatted(typed: Char): EditState? {
    if (!selection.collapsed) return null
    val at = document.locate(caret.block) ?: return null
    val paragraph = at.block as? Paragraph ?: return null
    val offset = caret.offset
    if (offset == 0 || paragraph.text.getOrNull(offset - 1) != typed || paragraph.format.style == CODE) return null
    return when (typed) {
        ' ' -> startOfLine(at, paragraph, offset) ?: dashBetweenSpaces(at, paragraph, offset) ?: linked(at, paragraph, offset - 1)
        '"', '\'' -> curlyQuote(at, paragraph, offset, typed)
        else -> if (typed.isLetterOrDigit()) dashBetweenLetters(at, paragraph, offset) else null
    }
}

private const val CODE = "Code"

private fun EditState.startOfLine(at: Location, paragraph: Paragraph, offset: Int): EditState? {
    val mark = paragraph.text.substring(0, offset - 1)
    if (mark.isEmpty() || mark.length > 7) return null
    val rest = paragraph.slice(offset, paragraph.text.length)
    fun become(format: ParagraphFormat) = caretAt(document.withBlock(at, rest.copy(format = format)), paragraph.id, 0)
    if (mark.all { it == '#' } && mark.length <= 6 && paragraph.format.list == null) return become(ParagraphFormat("Heading ${mark.length}"))
    if (paragraph.format.list != null) return null
    val number = numberStart.find(mark)
    val item = when {
        mark == "-" || mark == "*" || mark == "\u2022" -> ListItem(ListKind.BULLET, marker = if (mark == "-") "dash" else null)
        mark == "[]" || mark == "[ ]" -> ListItem(ListKind.CHECK)
        mark.equals("[x]", ignoreCase = true) -> ListItem(ListKind.CHECK, checked = true)
        number != null -> ListItem(ListKind.NUMBER, marker = "1" + number.groupValues[2], startAt = number.groupValues[1].toInt().takeIf { it != 1 })
        mark == "a." || mark == "a)" -> ListItem(ListKind.NUMBER, marker = mark)
        mark == ">" -> return become(ParagraphFormat("Quote"))
        else -> return null
    }
    val plain = become(paragraph.format)
    // Written out, "1." begins a list; it goes on with the one right above only if the number fits.
    val above = (document.contents(at.container).getOrNull(at.index - 1) as? Paragraph)?.format?.list
    val fresh = if (above == null && item.kind == ListKind.NUMBER) item.copy(listId = newBlockId()) else item
    return plain.setList(fresh)
}

private fun EditState.curlyQuote(at: Location, paragraph: Paragraph, offset: Int, typed: Char): EditState {
    val before = paragraph.text.getOrNull(offset - 2)
    val opens = before == null || before.isWhitespace() || before in "([{\u201C\u2018\u2014\u2013/"
    val quote = if (typed == '"') if (opens) '\u201C' else '\u201D' else if (opens) '\u2018' else '\u2019'
    return replaced(at, paragraph, offset - 1, offset, quote.toString(), offset)
}

/** "a--b" */
private fun EditState.dashBetweenLetters(at: Location, paragraph: Paragraph, offset: Int): EditState? {
    val text = paragraph.text
    if (offset < 4 || text[offset - 2] != '-' || text[offset - 3] != '-' || !text[offset - 4].isLetterOrDigit()) return null
    return replaced(at, paragraph, offset - 3, offset - 1, "\u2014", offset - 1)
}

/** "a - b" and "a -- b", once the word after it is done */
private fun EditState.dashBetweenSpaces(at: Location, paragraph: Paragraph, offset: Int): EditState? {
    val text = paragraph.text
    var word = offset - 1
    while (word > 0 && !text[word - 1].isWhitespace()) word--
    if (word == offset - 1 || word < 3) return null
    val dashes = text.substring(0, word - 1).takeLastWhile { it == '-' }.length
    val start = word - 1 - dashes
    if (dashes !in 1..2 || start < 2 || text[start - 1] != ' ' || !text[start - 2].isLetterOrDigit() || text[word - 1] != ' ' || !text[word].isLetterOrDigit()) return null
    // "5 - 3" is a sum.
    if (dashes == 1 && text[word].isDigit()) return null
    return replaced(at, paragraph, start, start + dashes, "\u2013", offset - dashes + 1)
}

private fun EditState.replaced(at: Location, paragraph: Paragraph, start: Int, end: Int, with: String, caret: Int) =
    caretAt(document.withBlock(at, paragraph.replaceRange(start, end, with, paragraph.formatAt(start))), paragraph.id, caret)

/** An address becomes a link once a space or Enter ends it at [end]. */
private fun EditState.linked(at: Location, paragraph: Paragraph, end: Int): EditState? {
    val word = paragraph.text.substring(0, end).takeLastWhile { !it.isWhitespace() }.trimEnd('.', ',', ';', ':', '!', '?', ')', ']')
    val stop = paragraph.text.substring(0, end).trimEnd('.', ',', ';', ':', '!', '?', ')', ']').length
    val match = webAddress.find(word) ?: mailAddress.find(word) ?: return null
    val start = stop - match.value.length
    if (start < 0 || paragraph.formatAt(start).link != null) return null
    return copy(document = document.withBlock(at, paragraph.mapFormat(start, stop) { it.copy(link = fullAddress(match.value)) }))
}

/** What Enter does before it starts the new paragraph: a line of dashes is a rule, an address a link. */
fun EditState.autoformattedBeforeEnter(): EditState? {
    if (!selection.collapsed) return null
    val at = document.locate(caret.block) ?: return null
    val paragraph = at.block as? Paragraph ?: return null
    if (paragraph.format.style == CODE || caret.offset != paragraph.text.length) return null
    return linked(at, paragraph, caret.offset)
}

/** "---" and Enter. */
fun EditState.dashesToRule(): EditState? {
    val at = document.locate(caret.block) ?: return null
    val paragraph = at.block as? Paragraph ?: return null
    if (at.container != Container.Body || paragraph.format.style == CODE || paragraph.text.length < 3 || caret.offset != paragraph.text.length) return null
    if (paragraph.text.any { it != '-' } && paragraph.text.any { it != '_' } && paragraph.text.any { it != '*' }) return null
    val below = Paragraph()
    return caretAt(replaceBlocks(Container.Body, at.index, at.index + 1, listOf(DividerBlock(), below)), below.id, 0)
}
