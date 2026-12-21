package com.example.fucknotes.document.formats

import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.Span

/** Puts a paragraph together run by run; neighbours with the same formatting become one span. */
internal class TextBuilder {
    private val text = StringBuilder()
    private val spans = ArrayList<Span>()

    val length: Int get() = text.length
    val isEmpty: Boolean get() = text.length == 0

    fun last(): Char? = if (isEmpty) null else text[text.length - 1]

    fun append(run: CharSequence, format: CharFormat) {
        if (run.length == 0) return
        val start = text.length
        text.append(run)
        if (format.isPlain) return
        val previous = spans.lastOrNull()
        if (previous != null && previous.end == start && previous.format == format && !format.isObject) {
            spans[spans.lastIndex] = previous.copy(end = text.length)
        } else {
            spans += Span(start, text.length, format)
        }
    }

    fun append(paragraph: Paragraph) = paragraph.runs { run, format -> append(run, format) }

    /** One inline object: a field, an equation or a footnote mark. */
    fun appendObject(format: CharFormat) = append(CharFormat.OBJECT.toString(), format)

    /** Lays [over] on the last character. False when there is none. */
    fun formatLast(over: CharFormat): Boolean {
        if (isEmpty) return false
        val at = text.length - 1
        val previous = spans.lastOrNull()
        if (previous == null || previous.end <= at) {
            spans += Span(at, at + 1, over)
        } else {
            spans.removeAt(spans.lastIndex)
            if (previous.start < at) spans += previous.copy(end = at)
            spans += Span(at, at + 1, previous.format.with(over))
        }
        return true
    }

    /** Drops the white space HTML and Markdown do not show at the end of a line. */
    fun trimEnd() {
        while (!isEmpty && text[text.length - 1] == ' ') cutLast()
    }

    fun cutLast() {
        text.setLength(text.length - 1)
        val previous = spans.lastOrNull() ?: return
        if (previous.end > text.length) {
            spans.removeAt(spans.lastIndex)
            if (previous.start < text.length) spans += previous.copy(end = text.length)
        }
    }

    fun build(format: ParagraphFormat = ParagraphFormat()): Paragraph =
        Paragraph(text = text.toString(), spans = spans.toList(), format = format)

    fun clear() {
        text.setLength(0)
        spans.clear()
    }
}

internal val CharFormat.isObject: Boolean get() = equation != null || field != null || footnote != null

/**
 * Every stretch of the paragraph with its formatting, in order. Objects come one character at a
 * time. Spans that a damaged document has out of place are cut to fit rather than trusted.
 */
internal inline fun Paragraph.runs(each: (text: String, format: CharFormat) -> Unit) {
    var at = 0
    for (span in spans) {
        val start = span.start.coerceIn(at, text.length)
        val end = span.end.coerceIn(start, text.length)
        if (start > at) each(text.substring(at, start), CharFormat.Plain)
        if (span.format.isObject) {
            for (i in start until end) each(text.substring(i, i + 1), span.format)
        } else if (end > start) {
            each(text.substring(start, end), span.format)
        }
        at = end
    }
    if (at < text.length) each(text.substring(at), CharFormat.Plain)
}

/** The space between a note's mark and its text belongs to the mark. */
internal fun Paragraph.withoutLeadingSpace(): Paragraph {
    if (text.isEmpty() || text[0] != ' ' && text[0] != '\t' && text[0] != '\u00A0') return this
    val spans = spans.mapNotNull { span -> span.copy(start = maxOf(0, span.start - 1), end = span.end - 1).takeIf { it.end > it.start } }
    return copy(text = text.substring(1), spans = spans)
}
