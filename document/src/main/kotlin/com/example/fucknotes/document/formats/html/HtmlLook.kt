package com.example.fucknotes.document.formats.html

import com.example.fucknotes.document.Align
import com.example.fucknotes.document.Caps
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.Script
import com.example.fucknotes.document.Underline
import com.example.fucknotes.document.formats.FontNames

/** Formatting of text as a page states it, and how much of that a document needs to repeat. */
internal object HtmlLook {
    private val FONT_SIZES = mapOf(
        "xx-small" to 7f, "x-small" to 7.5f, "small" to 10f, "medium" to 12f, "large" to 13.5f, "x-large" to 18f, "xx-large" to 24f,
    )
    private val OLD_SIZES = floatArrayOf(7.5f, 10f, 12f, 13.5f, 18f, 24f, 36f)
    private val NO_FONTS = setOf("serif", "sans-serif", "monospace", "cursive", "fantasy", "system-ui", "ui-sans-serif", "ui-serif", "ui-monospace",
        "-apple-system", "blinkmacsystemfont", "inherit", "initial", "unset", "+mn-lt", "+mj-lt", "-webkit-standard", ".applesystemuifont")
    const val CODE_FONT = "Cousine"

    /** What the tag alone means. */
    fun ofTag(node: HtmlNode, inPre: Boolean): CharFormat = when (node.tag) {
        "b", "strong", "th" -> CharFormat(bold = true)
        "i", "em", "cite", "var", "dfn", "address" -> CharFormat(italic = true)
        "u", "ins" -> CharFormat(underline = Underline.SINGLE)
        "s", "strike", "del" -> CharFormat(strike = true)
        "sup" -> CharFormat(script = Script.SUPER)
        "sub" -> CharFormat(script = Script.SUB)
        "mark" -> CharFormat(highlight = 0xFFFFFF00.toInt())
        "code", "kbd", "samp", "tt" -> if (inPre) CharFormat.Plain else CharFormat(font = CODE_FONT)
        "font" -> CharFormat(
            font = font(node.attr("face")), color = Css.color(node.attr("color"))?.takeIf { it != 0 },
            size = node.attr("size")?.let { s -> s.toIntOrNull()?.let { if (s[0] == '+' || s[0] == '-') 3 + it else it } }?.let { OLD_SIZES[it.coerceIn(1, 7) - 1] },
        )
        else -> CharFormat.Plain
    }

    fun ofStyle(css: Map<String, String>, under: CharFormat, block: Boolean): CharFormat {
        if (css.isEmpty()) return CharFormat.Plain
        var line: Underline? = null
        var strike: Boolean? = null
        for (value in listOfNotNull(css["text-decoration"], css["text-decoration-line"])) {
            if ("underline" in value) line = Underline.SINGLE
            if ("line-through" in value) strike = true
        }
        if (line != null) {
            val style = (css["text-decoration-style"] ?: "") + " " + (css["text-decoration"] ?: "") + " " + (css["text-underline"] ?: "")
            line = when {
                "double" in style -> Underline.DOUBLE
                "dotted" in style -> Underline.DOTTED
                "dash" in style -> Underline.DASHED
                "wav" in style -> Underline.WAVY
                else -> line
            }
        }
        // A background behind a block is the paragraph's, not its text's.
        val back = if (block) null else Css.color(css["background-color"] ?: css["background"]) ?: css["mso-highlight"]?.let(Css::color)
        return CharFormat(
            bold = css["font-weight"]?.let { w -> w.toIntOrNull()?.let { it >= 600 } ?: when (w.lowercase()) { "bold", "bolder" -> true; "normal", "lighter" -> false; else -> null } },
            italic = css["font-style"]?.let { it.startsWith("italic") || it.startsWith("oblique") },
            underline = line, strike = strike,
            font = font(css["font-family"]),
            size = css["font-size"]?.let { FONT_SIZES[it.lowercase()] ?: Css.length(it, under.size ?: 11f) }?.takeIf { it in 1f..400f }?.let { Math.round(it * 2f) / 2f },
            color = Css.color(css["color"])?.takeIf { it != 0 },
            highlight = back?.takeIf { it != 0 && it != -1 },
            script = when (css["vertical-align"]) { "super" -> Script.SUPER; "sub" -> Script.SUB; "baseline" -> if (under.script != null) Script.NORMAL else null; else -> null },
            letterSpacing = css["letter-spacing"]?.let { Css.length(it, under.size ?: 11f) }?.takeIf { kotlin.math.abs(it) >= 0.05f },
            caps = if (css["text-transform"] == "uppercase") Caps.ALL else if (css["font-variant"]?.contains("small-caps") == true || css["font-variant-caps"] == "small-caps") Caps.SMALL else null,
        )
    }

    fun font(list: String?): String? = list?.split(',')?.map { it.trim().trim('"', '\'').trim() }
        ?.firstOrNull { it.isNotEmpty() && it.length <= 64 && it.lowercase() !in NO_FONTS && !it.startsWith("var(") }

    fun align(css: Map<String, String>, node: HtmlNode): Align? = when ((css["text-align"] ?: node.attr("align"))?.lowercase()) {
        "center", "-webkit-center" -> Align.CENTER
        "right", "end", "-webkit-right" -> Align.END
        "justify" -> Align.JUSTIFY
        "left", "start" -> Align.START
        else -> null
    }

    /** Only what differs from [base], the look the paragraph's style gives anyway. Pages repeat everything everywhere. */
    fun needed(format: CharFormat, base: CharFormat): CharFormat {
        val linked = format.link != null
        return format.copy(
            bold = format.bold.takeIf { it != (base.bold ?: false) }, italic = format.italic.takeIf { it != (base.italic ?: false) },
            strike = format.strike.takeIf { it != (base.strike ?: false) },
            // Links have their own look on the page.
            underline = format.underline.takeIf { it != (base.underline ?: Underline.NONE) && !(linked && it == Underline.SINGLE) },
            color = format.color.takeIf { it != base.color && !(linked && it in LINK_COLORS) },
            font = format.font.takeIf { !FontNames.same(it, base.font) },
            size = format.size.takeIf { it == null || kotlin.math.abs(it - (base.size ?: 11f)) > 0.26f },
            script = format.script.takeIf { it != (base.script ?: Script.NORMAL) }, caps = format.caps.takeIf { it != (base.caps ?: Caps.NONE) },
            letterSpacing = format.letterSpacing.takeIf { it != base.letterSpacing },
        )
    }

    private val LINK_COLORS = setOf(0x0000EE, 0x0000FF, 0x1155CC, 0x0563C1, 0x467886, 0x551A8B, 0x954F72, 0x96607D, 0x0A66C2, 0x1A0DAB, 0x0969DA)
        .map { it or 0xFF000000.toInt() }.toSet()
}
