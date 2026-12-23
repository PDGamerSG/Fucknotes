package com.example.fucknotes.document.ui.engine

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Paragraph as TextParagraph
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.example.fucknotes.document.Align
import com.example.fucknotes.document.BuiltInStyles
import com.example.fucknotes.document.Caps
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.Field
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.Script
import com.example.fucknotes.document.code.CodeColors
import com.example.fucknotes.document.code.CodeLine
import com.example.fucknotes.document.code.scan
import com.example.fucknotes.document.edit.forEachRun
import com.example.fucknotes.document.edit.format
import com.example.fucknotes.document.edit.formatAt
import com.example.fucknotes.document.edit.isCode
import com.example.fucknotes.document.edit.length
import com.example.fucknotes.document.edit.shown
import com.example.fucknotes.document.edit.shownChar

private const val SCRIPT_SIZE = 0.65f
private const val SMALL_CAPS = 0.8f
private const val TAB = 36f
/** The width of a letter of the font of code, for a size of 1. */
private const val CODE_LETTER = 0.6f
private const val MARKER_GAP = 4f
private const val MIN_WIDTH = 24f
internal const val LINK_COLOR = 0xFF467886.toInt()

/** What a field shows; null where the page is not known yet. */
internal data class FieldValues(val page: Int?, val pages: Int?)

/** Shapes paragraphs. Knows nothing of pages. */
internal class ParagraphShaping(private val shaper: Shaper) {

    /** A stretch with everything resolved, in display order. */
    private class Run(val start: Int, val end: Int, val look: CharFormat, val size: Float)

    fun layOut(document: RichDocument, paragraph: Paragraph, key: LayoutKey, notes: Map<String, Int>, fields: FieldValues): ParagraphLayout {
        val format = document.shown(paragraph, key.container)
        val base = document.shownChar(paragraph, key.container)
        val text = paragraph.text
        val runs = runs(paragraph, base, key.code)
        val shown = display(text, runs)
        val boxes = boxes(shown, runs, notes, fields, base)

        val spacing = (format.lineSpacing ?: 1f).coerceIn(0.5f, 10f)
        val baseMetrics = shaper.metrics(base.font ?: BuiltInStyles.DEFAULT_FONT)
        val baseSize = base.size ?: 11f
        val mixed = boxes.any { it.math != null } || runs.any { it.size != runs[0].size || it.look.font != runs[0].look.font }
        val uniform = snap((if (!mixed) shaper.metrics(runs[0].look.font!!).line * runs[0].size else baseMetrics.line * baseSize) * spacing)
        // Shaped with room for the tallest letters on every line; the painter then takes each line out by itself, without a bit of its neighbours.
        val tallest = if (mixed) snap(runs.maxOf { shaper.metrics(it.look.font!!).line * it.size } * maxOf(spacing, 1f)) else uniform

        val start = (format.indentStart ?: 0f)
        val first = format.firstLine ?: 0f
        val left = start + minOf(first, 0f)
        var hang = maxOf(-first, 0f)
        var firstIndent = maxOf(first, 0f)
        if (paragraph.format.list != null) {
            // The marker stands in the hanging part; a wide one pushes the first line's words along.
            val marker = markerWidth(document, paragraph, key.label, base)
            if (first >= 0f) { firstIndent = first + marker + MARKER_GAP; hang = 0f }
            else firstIndent = if (marker + MARKER_GAP > hang) marker + MARKER_GAP else hang
        }
        val full = maxOf(key.width - left - (format.indentEnd ?: 0f), MIN_WIDTH)
        val align = when (format.align) {
            Align.CENTER -> TextAlign.Center
            Align.END -> TextAlign.End
            Align.JUSTIFY -> TextAlign.Justify
            else -> TextAlign.Start
        }

        fun shape(from: Int, width: Float, indentFirst: Float, indentRest: Float, color: (Int) -> Int = { it }): TextParagraph {
            val style = TextStyle(
                color = Color(color(runs[0].look.color ?: Shaper.BLACK)), fontSize = baseSize.sp, fontFamily = shaper.family(base.font ?: BuiltInStyles.DEFAULT_FONT),
                fontWeight = if (base.bold == true) FontWeight.Bold else FontWeight.Normal, fontStyle = if (base.italic == true) FontStyle.Italic else FontStyle.Normal,
                letterSpacing = (base.letterSpacing ?: 0f).sp, textAlign = align, textDirection = TextDirection.Content,
                textIndent = TextIndent(indentFirst.sp, indentRest.sp), lineHeight = tallest.sp,
                lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
                lineBreak = LineBreak.Simple, hyphens = Hyphens.None, fontFeatureSettings = Shaper.SINGLE_LETTERS, textMotion = TextMotion.Animated)
            val spans = ArrayList<AnnotatedString.Range<SpanStyle>>()
            for (run in runs) {
                if (run.end <= from) continue
                spanStyle(run, runs[0].look, base, baseSize, color)?.let { spans += AnnotatedString.Range(it, maxOf(run.start, from) - from, run.end - from) }
            }
            val px = Constraints(maxWidth = (width * UNITS).toInt().coerceAtLeast(1))
            var stands = boxes.filter { it.offset >= from }.map { it.offset - from to it.width }
            val tabs = (from until shown.length).filter { text[it] == '\t' }.map { it - from }
            fun build(): TextParagraph = TextParagraph(text = if (from == 0) shown else shown.substring(from), style = style, constraints = px, density = shapingDensity,
                fontFamilyResolver = shaper.resolver, spanStyles = spans,
                placeholders = stands.sortedBy { it.first }.map { (at, wide) ->
                    AnnotatedString.Range(Placeholder(maxOf(wide, 0.125f).sp, 1.sp, PlaceholderVerticalAlign.AboveBaseline), at, at + 1)
                })
            if (tabs.isEmpty()) return build()
            // A tab reaches to the next stop from wherever it starts, which is known only once what is before it is placed.
            val code = paragraph.isCode
            val step = if (code) baseSize * CODE_LETTER * 4 else TAB
            val origin = if (code) left else 0f
            stands = stands + tabs.map { it to step }
            var shaped = build()
            for (tab in tabs) {
                val x = shaped.getHorizontalPosition(tab, true) / UNITS + left - origin
                val stop = (kotlin.math.floor((x + 1f) / step) + 1) * step
                if (kotlin.math.abs(stop - x - step) < 0.2f) continue
                stands = stands.map { if (it.first == tab) tab to stop - x else it }
                shaped = build()
            }
            return shaped
        }

        val segments = ArrayList<Segment>(1)
        val segmentOf = ArrayList<Int>()
        val lineIn = ArrayList<Int>()
        fun add(segment: Segment, count: Int) {
            for (line in 0 until count) { segmentOf += segments.size; lineIn += line }
            segments += segment
        }
        var rest = 0
        val beside = key.beside
        if (beside != null) {
            val width = full - beside.start - beside.end
            if (width >= MIN_BESIDE) {
                val narrow = shape(0, width, firstIndent, hang)
                val fitting = if (mixed) heights(paragraph, narrow, 0, runs, boxes, spacing, uniform).let { h -> var y = 0f; h.indices.count { val inside = y < beside.height; y += h[it].total; inside } }
                    else kotlin.math.ceil(beside.height / uniform).toInt()
                val count = minOf(narrow.lineCount, maxOf(fitting, 1))
                add(Segment(narrow, 0, left + beside.start, width) { shape(0, width, firstIndent, hang, ::nightText) }, count)
                rest = if (count < narrow.lineCount) narrow.getLineStart(count) else -1
            }
        }
        if (rest >= 0) {
            val from = rest
            val indent = if (from == 0) firstIndent else hang
            val shaped = shape(from, full, indent, hang)
            add(Segment(shaped, from, left, full) { shape(from, full, indent, hang, ::nightText) }, shaped.lineCount)
        }

        val count = segmentOf.size
        val tops = FloatArray(count + 1)
        val baselines = FloatArray(count)
        val heights = if (mixed) segments.map { heights(paragraph, it.shaped, it.offset, runs, boxes, spacing, uniform) } else null
        val plainMetrics = shaper.metrics(runs[0].look.font!!)
        val plainSize = runs[0].size
        for (line in 0 until count) {
            val h = heights?.let { it[segmentOf[line]][lineIn[line]] }
            val total = h?.total ?: uniform
            val ascent = h?.ascent ?: (plainMetrics.ascent * plainSize)
            val descent = h?.descent ?: (plainMetrics.descent * plainSize)
            baselines[line] = tops[line] + (total - ascent - descent) / 2 + ascent
            tops[line + 1] = tops[line] + total
        }
        val emptyX = left + when (format.align) {
            Align.CENTER -> (full + firstIndent) / 2
            Align.END -> full
            else -> firstIndent
        }
        return ParagraphLayout(paragraph, format, base, key, text, segments, segmentOf.toIntArray(), lineIn.toIntArray(), tops, baselines, boxes, emptyX)
    }

    private class LineHeight(val ascent: Float, val descent: Float, val total: Float)

    /** The tallest of what stands on each line. */
    private fun heights(paragraph: Paragraph, shaped: TextParagraph, offset: Int, runs: List<Run>, boxes: List<InlineBox>, spacing: Float, uniform: Float): List<LineHeight> {
        var next = 0
        return List(shaped.lineCount) { line ->
            val start = offset + shaped.getLineStart(line)
            val end = if (line + 1 < shaped.lineCount) offset + shaped.getLineStart(line + 1) else paragraph.text.length
            var ascent = 0f
            var descent = 0f
            while (next > 0 && runs[next].start > start) next--
            var i = next
            while (i < runs.size && (runs[i].start < end || i == next)) {
                val run = runs[i]
                if (run.end > start || run.end == start && start == end) {
                    val metrics = shaper.metrics(run.look.font!!)
                    ascent = maxOf(ascent, metrics.ascent * run.size)
                    descent = maxOf(descent, metrics.descent * run.size)
                    next = i
                }
                i++
            }
            for (box in boxes) if (box.math != null && box.offset in start until end) { ascent = maxOf(ascent, box.ascent + 1f); descent = maxOf(descent, box.descent + 1f) }
            LineHeight(ascent, descent, if (ascent == 0f) uniform else snap((ascent + descent) * spacing))
        }
    }

    /** Whole shaping pixels, so that the platform's own lines come out exactly as high as ours. */
    private fun snap(points: Float): Float = kotlin.math.ceil(points * UNITS - 0.01f) / UNITS

    private fun runs(paragraph: Paragraph, base: CharFormat, code: CodeLine?): List<Run> {
        val runs = ArrayList<Run>(paragraph.spans.size * 2 + 1)
        fun add(start: Int, end: Int, own: CharFormat) {
            val look = base.with(own).let { if (it.font == null) it.copy(font = BuiltInStyles.DEFAULT_FONT) else it }
            runs += Run(start, end, if (look.link != null && own.color == null) look.copy(color = LINK_COLOR) else look, look.size ?: 11f)
        }
        if (paragraph.text.isEmpty()) add(0, 0, CharFormat.Plain) else paragraph.forEachRun { a, b, own -> add(a, b, own) }
        return if (code == null) runs else colored(runs, paragraph, code)
    }

    /** The runs parted where the colour of the code changes. Text someone gave a colour keeps it. */
    private fun colored(runs: List<Run>, paragraph: Paragraph, code: CodeLine): List<Run> {
        val out = ArrayList<Run>(runs.size + 8)
        var next = 0
        /** The rest of the runs up to [end], in [color]. */
        var at = 0
        fun take(end: Int, color: Int?) {
            while (at < end) {
                val run = runs[next]
                val stop = minOf(run.end, end)
                val own = paragraph.formatAt(run.start)
                val look = if (color == null || own.color != null || own.link != null) run.look else run.look.copy(color = color)
                out += Run(at, stop, look, run.size)
                at = stop
                if (at == run.end) next++
            }
        }
        code.language.scan(paragraph.text, code.state) { start, end, token -> take(start, null); take(end, CodeColors.of(token)) }
        take(paragraph.text.length, null)
        return if (out.isEmpty()) runs else out
    }

    /** The letters as shown: capitals where asked for, tabs as stand-ins. Always as many as stored. */
    private fun display(text: String, runs: List<Run>): String {
        if (text.indexOf('\t') < 0 && runs.none { it.look.caps != null && it.look.caps != Caps.NONE }) return text
        val out = text.toCharArray()
        for (run in runs) if (run.look.caps == Caps.ALL || run.look.caps == Caps.SMALL) for (i in run.start until run.end) out[i] = out[i].uppercaseChar()
        for (i in out.indices) if (out[i] == '\t') out[i] = CharFormat.OBJECT
        return String(out)
    }

    private fun boxes(shown: String, runs: List<Run>, notes: Map<String, Int>, fields: FieldValues, base: CharFormat): List<InlineBox> {
        if (shown.indexOf(CharFormat.OBJECT) < 0) return emptyList()
        val boxes = ArrayList<InlineBox>()
        for (run in runs) {
            val look = run.look
            if (look.equation == null && look.footnote == null && look.field == null) continue
            for (i in run.start until run.end) {
                if (shown[i] != CharFormat.OBJECT) continue
                val equation = look.equation
                if (equation != null) {
                    val math = shaper.equation(equation, run.size, look.color ?: Shaper.BLACK)
                    boxes += InlineBox(i, math.width + 1f, math.ascent, math.descent, look, null, math)
                    continue
                }
                val words = look.footnote?.let { notes[it]?.toString() ?: "?" } ?: fieldText(look.field!!, fields)
                val sized = if (look.footnote != null) look.copy(size = run.size * SCRIPT_SIZE, script = Script.SUPER, underline = null) else look.copy(script = null)
                val shaped = shaper.words(words, wordLook(sized), sized.size!!)
                boxes += InlineBox(i, shaped.width, 0f, 0f, sized, words, null)
            }
        }
        return boxes
    }

    private fun fieldText(field: Field, values: FieldValues): String = when (field) {
        Field.PAGE -> (values.page ?: 0).toString()
        Field.PAGES -> (values.pages ?: 0).toString()
        Field.DATE -> java.text.DateFormat.getDateInstance(java.text.DateFormat.LONG).format(java.util.Date())
        Field.TITLE -> shaper.title().ifBlank { " " }
    }

    private fun spanStyle(run: Run, first: CharFormat, base: CharFormat, baseSize: Float, color: (Int) -> Int): SpanStyle? {
        val look = run.look
        var size = run.size
        val shift = when (look.script) {
            Script.SUPER -> BaselineShift(0.4f)
            Script.SUB -> BaselineShift(-0.2f)
            else -> null
        }
        if (shift != null) size *= SCRIPT_SIZE
        if (look.caps == Caps.SMALL) size *= SMALL_CAPS
        val differs = size != baseSize || look.font != base.font || look.bold != base.bold || look.italic != base.italic || look.color != first.color ||
            shift != null || look.letterSpacing != base.letterSpacing
        if (!differs) return null
        return SpanStyle(
            color = Color(color(look.color ?: Shaper.BLACK)), fontSize = if (size != baseSize) size.sp else TextUnit.Unspecified,
            fontWeight = if (look.bold != base.bold) if (look.bold == true) FontWeight.Bold else FontWeight.Normal else null,
            fontStyle = if (look.italic != base.italic) if (look.italic == true) FontStyle.Italic else FontStyle.Normal else null,
            fontFamily = if (look.font != base.font) shaper.family(look.font!!) else null,
            letterSpacing = if (look.letterSpacing != base.letterSpacing) (look.letterSpacing ?: 0f).sp else TextUnit.Unspecified, baselineShift = shift)
    }

    private fun markerWidth(document: RichDocument, paragraph: Paragraph, label: String?, base: CharFormat): Float {
        val list = paragraph.format.list!!
        if (list.kind != ListKind.NUMBER) return (base.size ?: 11f) * 0.8f
        val look = markerLook(paragraph, base)
        return shaper.words(label ?: "", look).width
    }

    companion object {
        /** Beside a picture there must be room for a few words, or the text goes below it. */
        const val MIN_BESIDE = 72f

        /** A number looks like the first word it stands before, without its underline. */
        fun markerLook(paragraph: Paragraph, base: CharFormat): CharFormat =
            wordLook(base.with(if (paragraph.text.isEmpty()) CharFormat.Plain else paragraph.formatAt(0)))

        /** Only what changes the shape of letters, so that words are found again in the cache. */
        fun wordLook(look: CharFormat) = CharFormat(bold = look.bold.takeIf { it == true }, italic = look.italic.takeIf { it == true }, font = look.font, size = look.size,
            color = look.color, letterSpacing = look.letterSpacing.takeIf { it != 0f })
    }
}
