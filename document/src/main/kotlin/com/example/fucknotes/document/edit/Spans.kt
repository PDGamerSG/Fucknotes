package com.example.fucknotes.document.edit

import com.example.fucknotes.document.Caps
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.Script
import com.example.fucknotes.document.Span
import com.example.fucknotes.document.Underline

/** Sorted, clipped to the text, never overlapping (a later span wins), never plain, equal neighbours joined. */
fun normalised(length: Int, spans: List<Span>): List<Span> {
    if (spans.isEmpty()) return spans
    if (isNormal(length, spans)) return spans
    val edges = sortedSetOf<Int>()
    val clipped = spans.map { Span(it.start.coerceIn(0, length), it.end.coerceIn(0, length), it.format) }.filter { it.start < it.end }
    for (span in clipped) { edges += span.start; edges += span.end }
    val points = edges.toList()
    val result = ArrayList<Span>()
    for (i in 0 until points.size - 1) {
        val format = clipped.lastOrNull { it.start <= points[i] && it.end >= points[i + 1] }?.format ?: continue
        result.addSpan(points[i], points[i + 1], format)
    }
    return result
}

private fun isNormal(length: Int, spans: List<Span>): Boolean {
    var end = 0
    var last: Span? = null
    for (span in spans) {
        if (span.start < end || span.end <= span.start || span.end > length || span.format.isPlain) return false
        if (last != null && last.end == span.start && last.format == span.format) return false
        end = span.end
        last = span
    }
    return true
}

/** Appends a stretch, joining it to the one before when they are the same. */
internal fun MutableList<Span>.addSpan(start: Int, end: Int, format: CharFormat) {
    if (start >= end || format.isPlain) return
    val last = lastOrNull()
    if (last != null && last.end == start && last.format == format) this[size - 1] = last.copy(end = end)
    else add(Span(start, end, format))
}

/** The formatting the character at [index] states itself. */
fun Paragraph.formatAt(index: Int): CharFormat {
    var low = 0
    var high = spans.size - 1
    while (low <= high) {
        val middle = (low + high) ushr 1
        val span = spans[middle]
        if (index < span.start) high = middle - 1 else if (index >= span.end) low = middle + 1 else return span.format
    }
    return CharFormat.Plain
}

/** Calls [block] for every stretch of `[start, end)` with one formatting, plain ones included. */
inline fun Paragraph.forEachRun(start: Int = 0, end: Int = text.length, block: (Int, Int, CharFormat) -> Unit) {
    var at = start
    for (span in spans) {
        if (span.end <= at) continue
        if (span.start >= end) break
        if (span.start > at) { block(at, span.start, CharFormat.Plain); at = span.start }
        val stop = minOf(span.end, end)
        block(at, stop, span.format)
        at = stop
    }
    if (at < end) block(at, end, CharFormat.Plain)
}

/** The part `[start, end)` as a paragraph with the same id and format. */
fun Paragraph.slice(start: Int, end: Int): Paragraph {
    if (start == 0 && end == text.length) return this
    val kept = ArrayList<Span>()
    for (span in spans) kept.addSpan(maxOf(span.start, start) - start, minOf(span.end, end) - start, span.format)
    return copy(text = text.substring(start, end), spans = kept)
}

/** This paragraph with the words of [other] after its own. */
fun Paragraph.plus(other: Paragraph): Paragraph {
    if (other.text.isEmpty()) return this
    val joined = ArrayList<Span>(spans)
    for (span in other.spans) joined.addSpan(span.start + text.length, span.end + text.length, span.format)
    return copy(text = text + other.text, spans = joined)
}

fun Paragraph.replaceRange(start: Int, end: Int, with: String, format: CharFormat): Paragraph {
    val shift = with.length - (end - start)
    val result = ArrayList<Span>(spans.size + 2)
    var placed = false
    fun place() { if (!placed) { result.addSpan(start, start + with.length, format); placed = true } }
    for (span in spans) {
        if (span.start < start) result.addSpan(span.start, minOf(span.end, start), span.format)
        if (span.end > end) {
            place()
            result.addSpan(maxOf(span.start, end) + shift, span.end + shift, span.format)
        }
    }
    place()
    val words = StringBuilder(text.length + shift).append(text, 0, start).append(with).append(text, end, text.length)
    return copy(text = words.toString(), spans = result)
}

/** [change] applied to every stretch of `[start, end)`. The same object when nothing changed. */
fun Paragraph.mapFormat(start: Int, end: Int, change: (CharFormat) -> CharFormat): Paragraph {
    if (start >= end) return this
    val result = ArrayList<Span>(spans.size + 2)
    for (span in spans) if (span.start < start) result.addSpan(span.start, minOf(span.end, start), span.format)
    forEachRun(start, end) { from, to, format -> result.addSpan(from, to, change(format)) }
    for (span in spans) if (span.end > end) result.addSpan(maxOf(span.start, end), span.end, span.format)
    return if (result == spans) this else copy(spans = result)
}

/** Marks that belong to one character or one place, which typing beside them must not pick up. */
fun CharFormat.withoutObjects() = if (footnote == null && equation == null && field == null) this
    else copy(footnote = null, equation = null, field = null)

/** What a character typed at [offset] looks like: as the one before it, but never carrying on a link's end. */
fun Paragraph.typingFormat(offset: Int): CharFormat {
    if (text.isEmpty()) return CharFormat.Plain
    val before = if (offset > 0) formatAt(offset - 1) else formatAt(0).copy(link = null, comment = null)
    val after = if (offset < text.length) formatAt(offset) else CharFormat.Plain
    var format = before.withoutObjects()
    if (format.link != null && (offset == 0 || after.link != format.link)) format = format.copy(link = null)
    if (format.comment != null && (offset == 0 || after.comment != format.comment)) format = format.copy(comment = null)
    return format
}

/**
 * This formatting, which states everything, as what text over [base] must state itself: nothing where
 * they agree, so that text which looks as its style says carries no formatting of its own.
 */
fun CharFormat.relativeTo(base: CharFormat): CharFormat {
    fun <T> over(value: T?, under: T?, none: T): T? = (value ?: none).takeIf { it != (under ?: none) }
    return CharFormat(
        over(bold, base.bold, false), over(italic, base.italic, false), over(underline, base.underline, Underline.NONE),
        over(strike, base.strike, false), font.takeIf { it != base.font }, size.takeIf { it != base.size },
        color.takeIf { it != base.color }, over(highlight, base.highlight, NO_COLOR), over(script, base.script, Script.NORMAL),
        over(letterSpacing, base.letterSpacing, 0f), over(caps, base.caps, Caps.NONE), link, footnote, comment, equation, field,
    )
}

/** A highlight or shading that takes away what the style gives. */
const val NO_COLOR = 0

/** What both state alike; anything they disagree on is null. */
internal fun CharFormat.common(other: CharFormat) = if (this == other) this else CharFormat(
    bold.takeIf { it == other.bold }, italic.takeIf { it == other.italic }, underline.takeIf { it == other.underline },
    strike.takeIf { it == other.strike }, font.takeIf { it == other.font }, size.takeIf { it == other.size },
    color.takeIf { it == other.color }, highlight.takeIf { it == other.highlight }, script.takeIf { it == other.script },
    letterSpacing.takeIf { it == other.letterSpacing }, caps.takeIf { it == other.caps }, link.takeIf { it == other.link },
    footnote.takeIf { it == other.footnote }, comment.takeIf { it == other.comment },
    equation.takeIf { it == other.equation }, field.takeIf { it == other.field },
)
