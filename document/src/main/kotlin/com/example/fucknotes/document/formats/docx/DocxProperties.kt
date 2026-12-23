package com.example.fucknotes.document.formats.docx

import com.example.fucknotes.document.Align
import com.example.fucknotes.document.Caps
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ParagraphBorder
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.Script
import com.example.fucknotes.document.Underline
import com.example.fucknotes.document.formats.FontNames
import com.example.fucknotes.document.formats.escaped

/** Twentieths of a point. */
internal fun twips(points: Float): Int = if (points.isFinite()) Math.round(points.coerceIn(-1584f, 5000f) * 20f) else 0

/** What goes inside `w:rPr`, in the order the standard fixes. */
internal fun StringBuilder.runProperties(format: CharFormat, characterStyle: String? = null): StringBuilder {
    fun switch(name: String, on: Boolean?) {
        if (on != null) append("<w:").append(name).append(if (on) "/>" else " w:val=\"0\"/>")
    }
    characterStyle?.let { append("<w:rStyle w:val=\"").append(it).append("\"/>") }
    format.font?.let {
        val name = escape(FontNames.outside(it))
        append("<w:rFonts w:ascii=\"$name\" w:eastAsia=\"$name\" w:hAnsi=\"$name\" w:cs=\"$name\"/>")
    }
    switch("b", format.bold); switch("bCs", format.bold)
    switch("i", format.italic); switch("iCs", format.italic)
    format.caps?.let { switch("caps", it == Caps.ALL); switch("smallCaps", it == Caps.SMALL) }
    switch("strike", format.strike)
    format.color?.let { append("<w:color w:val=\"").append(hex(it)).append("\"/>") }
    format.letterSpacing?.let { append("<w:spacing w:val=\"").append(twips(it)).append("\"/>") }
    format.size?.let { size ->
        val half = Math.round(size.coerceIn(1f, 1638f) * 2f)
        append("<w:sz w:val=\"$half\"/><w:szCs w:val=\"$half\"/>")
    }
    val named = format.highlight?.let(Highlights.byColor::get)
    if (named != null) append("<w:highlight w:val=\"$named\"/>") else if (format.highlight == 0) append("<w:highlight w:val=\"none\"/>")
    format.underline?.let {
        val value = when (it) {
            Underline.NONE -> "none"
            Underline.SINGLE -> "single"
            Underline.DOUBLE -> "double"
            Underline.DOTTED -> "dotted"
            Underline.DASHED -> "dash"
            Underline.WAVY -> "wave"
        }
        append("<w:u w:val=\"$value\"/>")
    }
    // Word's marker pen has sixteen colours; any other is shading behind the run.
    format.highlight?.let { if (named == null) shading(it) }
    format.script?.let {
        append("<w:vertAlign w:val=\"").append(when (it) { Script.NORMAL -> "baseline"; Script.SUPER -> "superscript"; Script.SUB -> "subscript" }).append("\"/>")
    }
    return this
}

private fun escape(text: String) = com.example.fucknotes.document.formats.escape(text)

private fun StringBuilder.shading(color: Int) {
    append("<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"").append(if (color == 0) "auto" else hex(color)).append("\"/>")
}

/**
 * What goes inside `w:pPr`, in the order the standard fixes. [numbering], [tabs] and [closing] are
 * finished elements for their places in that order.
 */
internal fun StringBuilder.paragraphProperties(
    format: ParagraphFormat, styleId: String? = null, numbering: String = "", tabs: String = "", closing: String = "",
    /** The box around a block of code: borders as far from the text as its padding, and space only around the block. */
    codeBox: Boolean = false,
): StringBuilder {
    styleId?.let { append("<w:pStyle w:val=\"").append(it).append("\"/>") }
    format.keepWithNext?.let { append(if (it) "<w:keepNext/>" else "<w:keepNext w:val=\"0\"/>") }
    format.pageBreakBefore?.let { append(if (it) "<w:pageBreakBefore/>" else "<w:pageBreakBefore w:val=\"0\"/>") }
    append(numbering)
    format.border?.let { borders(it, codeBox) }
    format.shading?.let(::shading)
    append(tabs)
    if (format.spaceBefore != null || format.spaceAfter != null || format.lineSpacing != null) {
        append("<w:spacing")
        format.spaceBefore?.let { append(" w:before=\"").append(twips(it).coerceAtLeast(0)).append('"') }
        format.spaceAfter?.let { append(" w:after=\"").append(twips(it).coerceAtLeast(0)).append('"') }
        format.lineSpacing?.let { append(" w:line=\"").append(Math.round(it.coerceIn(0.1f, 100f) * 240f)).append("\" w:lineRule=\"auto\"") }
        append("/>")
    }
    if (format.indentStart != null || format.indentEnd != null || format.firstLine != null) {
        append("<w:ind")
        format.indentStart?.let { append(" w:left=\"").append(twips(it)).append('"') }
        format.indentEnd?.let { append(" w:right=\"").append(twips(it)).append('"') }
        format.firstLine?.let { if (it < 0f) append(" w:hanging=\"").append(twips(-it)).append('"') else append(" w:firstLine=\"").append(twips(it)).append('"') }
        append("/>")
    }
    if (codeBox) append("<w:contextualSpacing/>")
    format.align?.let { append("<w:jc w:val=\"").append(justification(it)).append("\"/>") }
    append(closing)
    return this
}

internal fun justification(align: Align): String = when (align) {
    Align.START -> "left"
    Align.CENTER -> "center"
    Align.END -> "right"
    Align.JUSTIFY -> "both"
}

private fun StringBuilder.borders(border: ParagraphBorder, wide: Boolean) {
    val upright = if (wide) 10 else 1
    val sideways = if (wide) 14 else 4
    val line = "w:val=\"single\" w:sz=\"${eighths(border.width)}\" w:color=\"${hex(border.color)}\""
    append("<w:pBdr>")
    fun side(name: String, on: Boolean, space: Int) {
        append("<w:").append(name).append(' ')
        if (on) append(line).append(" w:space=\"").append(space).append('"') else append("w:val=\"nil\"")
        append("/>")
    }
    side("top", border.top, upright); side("left", border.start, sideways); side("bottom", border.bottom, upright); side("right", border.end, sideways)
    append("</w:pBdr>")
}

/** Line widths come in eighths of a point, from a quarter to twelve points. */
internal fun eighths(points: Float): Int = Math.round(points * 8f).coerceIn(2, 96)
