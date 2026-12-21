package com.example.fucknotes.document.formats.docx

import com.example.fucknotes.document.Align
import com.example.fucknotes.document.Caps
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ParagraphBorder
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.Script
import com.example.fucknotes.document.Underline
import com.example.fucknotes.document.formats.XmlNode
import com.example.fucknotes.document.formats.hundredths

/** `<w:b/>`, `<w:b w:val="0"/>` and their like. */
internal fun XmlNode.on(): Boolean = attr("w:val").let { it == null || it == "1" || it == "true" || it == "on" }

internal fun XmlNode.int(name: String): Int? = attr(name)?.toFloatOrNull()?.takeIf { it.isFinite() }?.toInt()

/** A length in twentieths of a point; the strict edition may also write "12pt" or "1in". */
internal fun twips(text: String?): Float? {
    val value = text?.trim() ?: return null
    value.toFloatOrNull()?.let { return hundredths(it / 20f) }
    val number = value.dropLast(2).toFloatOrNull() ?: return null
    return when (value.takeLast(2)) {
        "pt" -> number
        "in" -> number * 72f
        "cm" -> number * 72f / 2.54f
        "mm" -> number * 72f / 25.4f
        "pc", "pi" -> number * 12f
        else -> return null
    }.let(::hundredths)
}

internal object Highlights {
    val byName = mapOf(
        "yellow" to 0xFFFFFF00, "green" to 0xFF00FF00, "cyan" to 0xFF00FFFF, "magenta" to 0xFFFF00FF,
        "blue" to 0xFF0000FF, "red" to 0xFFFF0000, "darkBlue" to 0xFF000080, "darkCyan" to 0xFF008080,
        "darkGreen" to 0xFF008000, "darkMagenta" to 0xFF800080, "darkRed" to 0xFF800000, "darkYellow" to 0xFF808000,
        "darkGray" to 0xFF808080, "lightGray" to 0xFFC0C0C0, "black" to 0xFF000000, "white" to 0xFFFFFFFF,
    ).mapValues { it.value.toInt() }
    val byColor = byName.entries.associate { it.value to it.key }
}

/** Reads what `w:rPr` and `w:pPr` state themselves; styles are laid under it by [DocxStyles]. */
internal class DocxFormats(private val theme: DocxTheme) {
    fun char(rPr: XmlNode?): CharFormat {
        val children = rPr?.children
        if (children.isNullOrEmpty()) return CharFormat.Plain
        var bold: Boolean? = null
        var italic: Boolean? = null
        var underline: Underline? = null
        var strike: Boolean? = null
        var font: String? = null
        var size: Float? = null
        var color: Int? = null
        var highlight: Int? = null
        var shade: Int? = null
        var script: Script? = null
        var spacing: Float? = null
        var caps: Boolean? = null
        var small: Boolean? = null
        for (i in children.indices) {
            val node = children[i]
            when (node.name) {
                "w:b" -> bold = node.on()
                "w:i" -> italic = node.on()
                "w:u" -> underline = underline(node.attr("w:val"))
                "w:strike", "w:dstrike" -> strike = node.on() || strike == true
                "w:rFonts" -> font = font(node)
                "w:sz" -> size = node.attr("w:val")?.let { it.toFloatOrNull()?.div(2f) ?: twips(it) }?.takeIf { it in 0.5f..1638f }
                "w:color" -> color = color(node, "w:val", "w:themeColor", "w:themeTint", "w:themeShade")
                "w:highlight" -> highlight = node.attr("w:val").let { if (it == "none") 0 else Highlights.byName[it] }
                "w:shd" -> shade = shading(node)
                "w:vertAlign" -> script = when (node.attr("w:val")) {
                    "superscript" -> Script.SUPER
                    "subscript" -> Script.SUB
                    else -> Script.NORMAL
                }
                "w:spacing" -> spacing = twips(node.attr("w:val"))
                "w:caps" -> caps = node.on()
                "w:smallCaps" -> small = node.on()
            }
        }
        return CharFormat(
            bold, italic, underline, strike, font, size, color,
            // Shading behind a run is how arbitrary highlight colours are written.
            highlight?.takeIf { it != 0 } ?: shade ?: highlight,
            script, spacing,
            when {
                caps == true -> Caps.ALL
                small == true -> Caps.SMALL
                caps == null && small == null -> null
                else -> Caps.NONE
            },
        )
    }

    fun font(node: XmlNode): String? =
        (node.attr("w:asciiTheme") ?: node.attr("w:hAnsiTheme"))?.let(theme::font)
            ?: node.attr("w:ascii")?.ifBlank { null } ?: node.attr("w:hAnsi")?.ifBlank { null }

    private fun color(node: XmlNode, value: String, themed: String, tint: String, shade: String): Int? =
        parseHex(node.attr(value))
            ?: theme.color(node.attr(themed), node.attr(tint), node.attr(shade))
            ?: if (node.attr(value) == "auto") 0xFF000000.toInt() else null

    /** 0 where the file says "no shading". */
    fun shading(node: XmlNode): Int? {
        val fill = parseHex(node.attr("w:fill")) ?: theme.color(node.attr("w:themeFill"), node.attr("w:themeFillTint"), node.attr("w:themeFillShade"))
        val pattern = node.attr("w:val")
        if (pattern == "solid") parseHex(node.attr("w:color"))?.let { return it }
        // A percentage pattern: so much of the pattern colour over the fill.
        val share = pattern?.removePrefix("pct")?.toIntOrNull()?.takeIf { pattern.startsWith("pct") }
        if (share != null) return blend(fill ?: -1, parseHex(node.attr("w:color")) ?: 0xFF000000.toInt(), share / 100f)
        return fill ?: 0
    }

    private fun blend(under: Int, over: Int, share: Float): Int {
        fun channel(shift: Int) = ((under shr shift and 255) * (1 - share) + (over shr shift and 255) * share).toInt().coerceIn(0, 255) shl shift
        return 0xFF000000.toInt() or channel(16) or channel(8) or channel(0)
    }

    private fun underline(value: String?): Underline = when {
        value == null || value == "single" || value == "words" || value == "thick" -> Underline.SINGLE
        value == "none" -> Underline.NONE
        value == "double" || value == "wavyDouble" -> Underline.DOUBLE
        value.startsWith("dotted") -> Underline.DOTTED
        value.startsWith("dash") || value.startsWith("dot") -> Underline.DASHED
        value.startsWith("wav") -> Underline.WAVY
        else -> Underline.SINGLE
    }

    /** Without style and list. [fontSize] turns exact line heights into multiples. */
    fun paragraph(pPr: XmlNode?, fontSize: () -> Float): ParagraphFormat {
        val children = pPr?.children
        if (children.isNullOrEmpty()) return ParagraphFormat()
        var out = ParagraphFormat()
        for (i in children.indices) {
            val node = children[i]
            when (node.name) {
                "w:keepNext" -> out = out.copy(keepWithNext = node.on())
                "w:pageBreakBefore" -> out = out.copy(pageBreakBefore = node.on())
                "w:jc" -> out = out.copy(align = align(node.attr("w:val")))
                "w:shd" -> out = out.copy(shading = shading(node))
                "w:pBdr" -> out = out.copy(border = border(node))
                "w:spacing" -> {
                    fun space(length: String, automatic: String): Float? = when (node.attr(automatic)) {
                        "1", "true", "on" -> WEB_SPACE
                        else -> twips(node.attr(length))
                    }
                    out = out.copy(
                        spaceBefore = space("w:before", "w:beforeAutospacing"),
                        spaceAfter = space("w:after", "w:afterAutospacing"),
                        lineSpacing = node.attr("w:line")?.let { line ->
                            when (node.attr("w:lineRule")) {
                                "exact" -> twips(line)?.let { it / (fontSize() * LINE_HEIGHT) }
                                "atLeast" -> twips(line)?.let { maxOf(1f, it / (fontSize() * LINE_HEIGHT)) }
                                else -> line.toFloatOrNull()?.div(240f) ?: twips(line)?.div(12f)
                            }?.takeIf { it > 0f && it.isFinite() }?.let { Math.round(it * 1000f) / 1000f }
                        },
                    )
                }
                "w:ind" -> {
                    val hanging = twips(node.attr("w:hanging"))?.takeIf { it != 0f }
                    out = out.copy(
                        indentStart = twips(node.attr("w:start") ?: node.attr("w:left")),
                        indentEnd = twips(node.attr("w:end") ?: node.attr("w:right")),
                        firstLine = hanging?.let { -it } ?: twips(node.attr("w:firstLine")) ?: node.attr("w:hanging")?.let { 0f },
                    )
                }
            }
        }
        return out
    }

    /** Word lets every side differ; the document has one line for all. */
    private fun border(node: XmlNode): ParagraphBorder {
        fun side(vararg names: String) = names.firstNotNullOfOrNull(node::child)?.takeIf(::drawn)
        val top = side("w:top")
        val bottom = side("w:bottom")
        val start = side("w:left", "w:start")
        val end = side("w:right", "w:end")
        val line = listOfNotNull(top, bottom, start, end).firstOrNull() ?: return NO_BORDER
        return ParagraphBorder(lineColor(line), lineWidth(line), top != null, bottom != null, start != null, end != null)
    }

    fun drawn(line: XmlNode): Boolean = line.attr("w:val").let { it != null && it != "nil" && it != "none" }
    fun lineColor(line: XmlNode): Int = color(line, "w:color", "w:themeColor", "w:themeTint", "w:themeShade") ?: 0xFF000000.toInt()
    fun lineWidth(line: XmlNode): Float = ((line.attr("w:sz")?.toFloatOrNull() ?: 4f) / 8f).coerceIn(0.25f, 12f)

    companion object {
        /** What "automatic" spacing around web paragraphs comes to. */
        private const val WEB_SPACE = 14f
        /** Line height of the usual text fonts, as a multiple of their size. */
        private const val LINE_HEIGHT = 1.2f
        /** Said outright, where the style has a border: none on this paragraph. */
        val NO_BORDER = ParagraphBorder(0, 0f)

        fun align(value: String?): Align? = when (value) {
            "left", "start" -> Align.START
            "center" -> Align.CENTER
            "right", "end" -> Align.END
            null -> null
            else -> Align.JUSTIFY
        }
    }
}
