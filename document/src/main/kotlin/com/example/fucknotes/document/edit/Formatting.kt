package com.example.fucknotes.document.edit

import com.example.fucknotes.document.Align
import com.example.fucknotes.document.BuiltInStyles
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.NamedStyle
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphBorder
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.Script
import com.example.fucknotes.document.Underline

/** [change] over every selected paragraph; the paragraph of the caret when nothing is selected. */
fun EditState.changeParagraphs(change: (Paragraph, Container) -> Paragraph): EditState =
    changeParts(document.selected(selection).paragraphs()) { part -> change(part.block as Paragraph, part.at.container) }

/** Replaces the paragraphs of [parts] in one go, however many lists they are in. */
internal fun EditState.changeParts(parts: List<Part>, change: (Part) -> Paragraph): EditState {
    var next = document
    for ((container, group) in parts.groupBy { it.at.container }) {
        val changed = group.mapNotNull { part -> change(part).takeIf { it !== part.block }?.let { part.at.index to it } }
        if (changed.isEmpty()) continue
        val items = ArrayList(next.contents(container))
        for ((index, paragraph) in changed) items[index] = paragraph
        next = next.withContents(container, items)
    }
    return if (next === document) this else copy(document = next)
}

/**
 * [change] gets what the text looks like now, fully resolved, and says what it should look like. With
 * nothing selected it applies to the word around the caret as in Word, or else to what is typed next.
 */
fun EditState.changeText(change: (CharFormat) -> CharFormat): EditState {
    if (selection.collapsed) {
        val at = document.locate(caret.block) ?: return this
        val paragraph = at.block as? Paragraph ?: return this
        val base = document.shownChar(paragraph, at.container)
        if (pending == null && insideWord(paragraph.text, caret.offset)) {
            val word = wordAround(paragraph.text, caret.offset)
            return copy(document = document.withBlock(at, paragraph.mapFormat(word.first, word.last + 1) { change(base.with(it)).relativeTo(base) }))
        }
        val now = pending ?: paragraph.typingFormat(caret.offset)
        return copy(pending = change(base.with(now)).relativeTo(base))
    }
    return changeParts(document.selected(selection).paragraphs()) { part ->
        val paragraph = part.block as Paragraph
        val base = document.shownChar(paragraph, part.at.container)
        paragraph.mapFormat(part.start, part.end) { change(base.with(it)).relativeTo(base) }
    }
}

fun EditState.format(over: CharFormat): EditState = changeText { it.with(over) }
fun EditState.toggleBold(): EditState { val on = commonChar().bold != true; return changeText { it.copy(bold = on) } }
fun EditState.toggleItalic(): EditState { val on = commonChar().italic != true; return changeText { it.copy(italic = on) } }
fun EditState.toggleStrike(): EditState { val on = commonChar().strike != true; return changeText { it.copy(strike = on) } }
fun EditState.toggleUnderline(): EditState {
    val on = commonChar().underline.let { it == null || it == Underline.NONE }
    return changeText { it.copy(underline = if (on) Underline.SINGLE else Underline.NONE) }
}
fun EditState.toggleScript(script: Script): EditState {
    val on = commonChar().script != script
    return changeText { it.copy(script = if (on) script else Script.NORMAL) }
}

/** The colour the style gives, or no highlight. */
fun EditState.clearColor(highlight: Boolean): EditState = changeTextOverBase { now, base ->
    if (highlight) now.copy(highlight = base.highlight) else now.copy(color = base.color)
}

private fun EditState.changeTextOverBase(change: (CharFormat, CharFormat) -> CharFormat): EditState {
    val at = document.locate(caret.block)
    if (selection.collapsed) {
        val paragraph = at?.block as? Paragraph ?: return this
        val base = document.shownChar(paragraph, at.container)
        return changeText { change(it, base) }
    }
    return changeParts(document.selected(selection).paragraphs()) { part ->
        val paragraph = part.block as Paragraph
        val base = document.shownChar(paragraph, part.at.container)
        paragraph.mapFormat(part.start, part.end) { change(base.with(it), base).relativeTo(base) }
    }
}

private val ladder = floatArrayOf(8f, 9f, 10f, 11f, 12f, 14f, 16f, 18f, 20f, 22f, 24f, 26f, 28f, 36f, 48f, 72f)

fun steppedSize(size: Float, by: Int): Float = when {
    by > 0 -> ladder.firstOrNull { it > size } ?: minOf(400f, (size.toInt() / 10 + 1) * 10f)
    size > 80f -> ((kotlin.math.ceil(size / 10f) - 1) * 10f)
    size > 72f -> 72f
    else -> ladder.lastOrNull { it < size } ?: maxOf(1f, size - 1f)
}

/** Each stretch steps from its own size, so mixed sizes stay apart. */
fun EditState.stepSize(by: Int): EditState = changeText { it.copy(size = steppedSize(it.size ?: 11f, by)) }

/** Words back to their style; whole paragraphs back to Normal as well. Links, notes and comments stay. */
fun EditState.clearFormatting(): EditState {
    fun bare(f: CharFormat) = CharFormat(link = f.link, footnote = f.footnote, comment = f.comment, equation = f.equation, field = f.field)
    val parts = document.selected(selection).paragraphs()
    val whole = selection.collapsed || parts.size > 1 || parts.any { it.whole }
    return changeParts(parts) { part ->
        val paragraph = part.block as Paragraph
        val cleared = if (selection.collapsed) paragraph.mapFormat(0, paragraph.text.length, ::bare) else paragraph.mapFormat(part.start, part.end, ::bare)
        if (whole && paragraph.format != ParagraphFormat()) cleared.copy(format = ParagraphFormat()) else cleared
    }.copy(pending = null)
}

/**
 * The paragraph takes the style with nothing of its own on top except its list. Direct formatting
 * most of the words have goes too; a few bold words stay bold, as in Word.
 */
fun EditState.applyStyle(name: String): EditState = changeParagraphs { paragraph, _ ->
    val format = ParagraphFormat(name, list = paragraph.format.list, pageBreakBefore = paragraph.format.pageBreakBefore,
        code = paragraph.format.code.takeIf { name == BuiltInStyles.CODE })
    val total = paragraph.text.length
    fun mostly(has: (CharFormat) -> Boolean) = paragraph.spans.filter { has(it.format) }.sumOf { it.end - it.start } * 2 > total
    val font = mostly { it.font != null }
    val size = mostly { it.size != null }
    val color = mostly { it.color != null }
    val bold = mostly { it.bold != null }
    val italic = mostly { it.italic != null }
    val spacing = mostly { it.letterSpacing != null }
    paragraph.mapFormat(0, total) {
        it.copy(font = if (font) null else it.font, size = if (size) null else it.size, color = if (color) null else it.color,
            bold = if (bold) null else it.bold, italic = if (italic) null else it.italic, letterSpacing = if (spacing) null else it.letterSpacing)
    }.let { if (it.format == format) it else it.copy(format = format) }
}.copy(pending = null)

fun EditState.defineStyle(style: NamedStyle): EditState = copy(document = document.copy(styles = document.styles + (style.name to style)))

fun EditState.align(align: Align): EditState {
    val cells = changeParagraphs { p, _ -> p.withFormat(p.format.copy(align = align)) }
    val only = document.selected(selection).parts.singleOrNull() ?: return cells
    val image = only.block as? ImageBlock ?: return cells
    return copy(document = document.withBlock(only.at, image.copy(align = if (align == Align.JUSTIFY) Align.START else align)))
}

fun EditState.formatParagraph(over: ParagraphFormat): EditState =
    changeParagraphs { p, _ -> p.withFormat(p.format.with(over).copy(style = p.format.style)) }

fun EditState.setBorder(border: ParagraphBorder?): EditState = changeParagraphs { p, _ ->
    val styled = document.style(p.format.style).paragraph.border
    // A border of no width takes away the one a style brings.
    p.withFormat(p.format.copy(border = border ?: styled?.let { ParagraphBorder(it.color, 0f) }))
}

fun EditState.setShading(color: Int?): EditState = changeParagraphs { p, _ ->
    p.withFormat(p.format.copy(shading = color ?: document.style(p.format.style).paragraph.shading?.let { NO_COLOR }))
}

internal fun Paragraph.withFormat(format: ParagraphFormat) = if (format == this.format) this else copy(format = format)

/** [transform] keeps the length, so formatting stays on its letters. */
fun EditState.changeCase(transform: (String) -> String): EditState {
    val state = if (!selection.collapsed) this else {
        val paragraph = document.locate(caret.block)?.block as? Paragraph ?: return this
        val word = wordAround(paragraph.text, caret.offset)
        if (word.isEmpty()) return this
        copy(selection = DocSelection(DocPosition(paragraph.id, word.first), DocPosition(paragraph.id, word.last + 1)))
    }
    return state.changeParts(document.selected(state.selection).paragraphs()) { part ->
        val paragraph = part.block as Paragraph
        val words = transform(paragraph.text.substring(part.start, part.end))
        check(words.length == part.end - part.start)
        val text = paragraph.text.replaceRange(part.start, part.end, words)
        if (text == paragraph.text) paragraph else paragraph.copy(text = text)
    }.copy(selection = selection)
}

object Cases {
    fun lower(text: String) = text.map(Char::lowercaseChar).toChars()
    fun upper(text: String) = text.map(Char::uppercaseChar).toChars()
    fun toggle(text: String) = text.map { if (it.isUpperCase()) it.lowercaseChar() else it.uppercaseChar() }.toChars()

    fun title(text: String): String = text.mapIndexed { i, c ->
        if (i == 0 || text[i - 1].isWhitespace() || text[i - 1] in "-([\"\u201C") c.uppercaseChar() else c.lowercaseChar()
    }.toChars()

    fun sentence(text: String): String {
        var start = true
        return text.map { c ->
            val next = if (start && c.isLetter()) c.uppercaseChar() else c.lowercaseChar()
            if (c in ".!?\n") start = true else if (c.isLetterOrDigit()) start = false
            next
        }.toChars()
    }

    private fun List<Char>.toChars() = String(toCharArray())
}

/** What a format painter carries from one place to another, fully resolved. */
data class PaintedFormat(val char: CharFormat, val paragraph: ParagraphFormat)

fun EditState.pickUpFormat(): PaintedFormat? {
    val part = document.selected(selection).paragraphs().firstOrNull() ?: return null
    val paragraph = part.block as Paragraph
    val own = if (selection.collapsed) paragraph.typingFormat(caret.offset) else paragraph.formatAt(part.start)
    val char = document.shownChar(paragraph, part.at.container).with(own).withoutObjects().copy(link = null, comment = null)
    return PaintedFormat(char, paragraph.format.copy(pageBreakBefore = null, list = paragraph.format.list?.copy(startAt = null, checked = false)))
}

/** Over whole paragraphs the paragraph format goes along; over some words only how the letters look. */
fun EditState.paint(format: PaintedFormat): EditState {
    val parts = document.selected(selection).paragraphs()
    val whole = selection.collapsed || parts.size > 1 || parts.any { it.whole }
    return changeParts(parts) { part ->
        val old = part.block as Paragraph
        val paragraph = if (whole) old.withFormat(format.paragraph) else old
        val base = document.shownChar(paragraph, part.at.container)
        val from = if (selection.collapsed) 0 else part.start
        val to = if (selection.collapsed) old.text.length else part.end
        paragraph.mapFormat(from, to) {
            format.char.relativeTo(base).copy(link = it.link, footnote = it.footnote, comment = it.comment, equation = it.equation, field = it.field)
        }
    }
}
