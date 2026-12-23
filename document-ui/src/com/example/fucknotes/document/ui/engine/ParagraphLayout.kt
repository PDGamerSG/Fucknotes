package com.example.fucknotes.document.ui.engine

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.Paragraph as TextParagraph
import androidx.compose.ui.text.style.ResolvedTextDirection
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.Underline
import com.example.fucknotes.document.code.CodeLine
import com.example.fucknotes.document.edit.Container
import com.example.fucknotes.document.edit.forEachRun
import com.example.fucknotes.document.edit.length

/** Lines beside a picture are shorter until they are past it. In points. */
internal data class Beside(val start: Float, val end: Float, val height: Float)

/** What a paragraph's layout depends on besides the paragraph itself. */
internal data class LayoutKey(
    val width: Float, val container: Container, val label: String?, val beside: Beside?,
    /** Numbers of the notes in it, and what its fields say. */
    val marks: List<String>,
    /** How a line of code is coloured. */
    val code: CodeLine? = null,
)

/** Text on part of the column, shaped in one go. The first line used may not be its first. */
internal class Segment(
    val shaped: TextParagraph, /** Where its text starts in the paragraph. */ val offset: Int,
    val x: Float, val width: Float, private val recolor: () -> TextParagraph,
) {
    private var nightly: TextParagraph? = null
    /** The same lines in night colours, shaped when they are first drawn. */
    fun night(): TextParagraph = nightly ?: recolor().also { nightly = it }
}

/** An equation, a note's mark or a field: a box standing in the line. */
internal class InlineBox(val offset: Int, val width: Float, val ascent: Float, val descent: Float, val format: CharFormat, val words: String?, val math: MathBox?)

/** A stretch of one look on one line, for what is drawn around letters. */
internal class Stretch(val line: Int, val left: Float, val right: Float, val format: CharFormat)

/**
 * A paragraph in lines, in points, from its top without the space before it. Line heights are ours, so
 * they are the same everywhere; the platform only breaks lines and places letters along them.
 */
internal class ParagraphLayout(
    val paragraph: Paragraph, val format: ParagraphFormat, val base: CharFormat, val key: LayoutKey, val text: String,
    val segments: List<Segment>, private val segmentOf: IntArray, private val lineIn: IntArray,
    /** One more than there are lines: the last is the bottom. */
    val tops: FloatArray, val baselines: FloatArray, val boxes: List<InlineBox>, private val emptyX: Float,
) {
    val lineCount: Int get() = baselines.size
    val height: Float get() = tops[lineCount]
    /** The line each note of this paragraph is marked on. */
    val notes: List<Pair<Int, String>> = boxes.mapNotNull { box -> box.format.footnote?.let { lineOf(box.offset) to it } }

    fun lineStart(line: Int): Int = segments[segmentOf[line]].let { it.offset + it.shaped.getLineStart(lineIn[line]) }
    fun lineEnd(line: Int): Int = if (line + 1 < lineCount) lineStart(line + 1) else text.length
    /** Before the space or line break the line ends with. */
    fun visibleEnd(line: Int): Int {
        val end = lineEnd(line)
        return if (line + 1 < lineCount && end > lineStart(line) && text[end - 1].isWhitespace()) end - 1 else end
    }

    fun segment(line: Int): Segment = segments[segmentOf[line]]
    fun lineInSegment(line: Int): Int = lineIn[line]

    fun lineOf(offset: Int): Int {
        var low = 0
        var high = lineCount - 1
        while (low < high) {
            val middle = (low + high + 1) ushr 1
            if (lineStart(middle) <= offset) low = middle else high = middle - 1
        }
        return low
    }

    fun lineAt(y: Float): Int {
        var line = 0
        while (line + 1 < lineCount && tops[line + 1] <= y) line++
        return line
    }

    /** The left edge of the character at [offset], on the line it is on. */
    fun x(offset: Int, line: Int = lineOf(offset)): Float {
        if (text.isEmpty()) return emptyX
        val segment = segment(line)
        val local = offset - segment.offset
        // At a line's end the platform would answer for the start of the next.
        if (offset == lineEnd(line) && offset > lineStart(line) && line + 1 < lineCount)
            return segment.x + segment.shaped.getLineRight(lineIn[line]) / UNITS
        return segment.x + segment.shaped.getHorizontalPosition(local, true) / UNITS
    }

    fun offsetAt(x: Float, line: Int): Int {
        if (text.isEmpty()) return 0
        val segment = segment(line)
        val inner = lineIn[line]
        val middle = (segment.shaped.getLineTop(inner) + segment.shaped.getLineBottom(inner)) / 2
        val offset = segment.offset + segment.shaped.getOffsetForPosition(Offset((x - segment.x) * UNITS, middle))
        return offset.coerceIn(lineStart(line), visibleEnd(line))
    }

    /** Where `[start, end)` is on [line], left to right; more than one piece where directions mix. */
    inline fun forEachPiece(line: Int, start: Int, end: Int, action: (Float, Float) -> Unit) {
        val from = maxOf(start, lineStart(line))
        val to = minOf(end, lineEnd(line))
        if (from >= to) return
        val segment = segment(line)
        val shaped = segment.shaped
        val plain = shaped.getBidiRunDirection(from - segment.offset) == ResolvedTextDirection.Ltr && shaped.getBidiRunDirection(to - 1 - segment.offset) == ResolvedTextDirection.Ltr
        if (plain) { action(x(from, line), x(to, line)); return }
        val boxes = shaped.getPathForRange(from - segment.offset, to - segment.offset).getBounds()
        action(segment.x + boxes.left / UNITS, segment.x + boxes.right / UNITS)
    }

    /** Highlights, underlines, strikes, links and comments by line. */
    val stretches: List<Stretch> by lazy(LazyThreadSafetyMode.NONE) {
        val found = ArrayList<Stretch>()
        val plain = !base.isDecorated()
        paragraph.forEachRun { start, end, own ->
            if (plain && !own.isDecorated()) return@forEachRun
            val look = base.with(own)
            for (line in lineOf(start)..lineOf(maxOf(end - 1, start))) forEachPiece(line, start, minOf(end, maxOf(visibleEnd(line), start))) { a, b -> found += Stretch(line, a, b, look) }
        }
        found
    }
}

private fun CharFormat.isDecorated() = highlight != null || underline != null && underline != Underline.NONE || strike == true || link != null || comment != null
