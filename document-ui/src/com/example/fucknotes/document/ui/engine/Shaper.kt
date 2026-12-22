package com.example.fucknotes.document.ui.engine

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.Paragraph as TextParagraph
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import com.example.fucknotes.document.BuiltInStyles
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ui.DocumentFonts
import java.util.concurrent.ConcurrentHashMap

/**
 * Pixels for each point while text is shaped. It is the same everywhere and never the screen's: line
 * breaks then do not depend on the device or the zoom, which only scales the drawing. It is large so
 * that rounding to whole pixels, which Android does, stays below a tenth of a point.
 */
internal const val UNITS = 8f
internal val shapingDensity = Density(UNITS, 1f)

/** A few words on one line, for markers, numbers and equations. Measured in points. */
internal class ShapedWords(val paragraph: TextParagraph, val width: Float, val baseline: Float, private val recolor: (Int) -> TextParagraph) {
    /** The same words in their night colour, made when night asks for them. */
    var night: TextParagraph? = null
    fun recolored(color: Int): TextParagraph = recolor(nightText(color))
}

/** Everything shaping needs from the app. Safe to use from the layout thread and the main thread. */
internal class Shaper(val resolver: FontFamily.Resolver, private val fonts: DocumentFonts, val title: () -> String) {
    private val measured = ConcurrentHashMap<String, FontMetrics>()
    private val families = ConcurrentHashMap<String, FontFamily>()
    private val words = ConcurrentHashMap<WordsKey, ShapedWords>()
    private val equations = ConcurrentHashMap<EquationKey, MathBox>()

    private data class WordsKey(val text: String, val format: CharFormat, val size: Float)
    private data class EquationKey(val latex: String, val size: Float, val color: Int)

    /** Measures the least there is, for what the first text of a program sets up. */
    fun warmUp() { TextParagraph(text = " ", style = TextStyle(), constraints = Constraints(), density = shapingDensity, fontFamilyResolver = resolver) }

    fun family(name: String): FontFamily = families.getOrPut(name) { fonts.family(name) }

    fun metrics(font: String): FontMetrics = knownMetrics(font) ?: measured.getOrPut(font) {
        val probe = TextParagraph(text = "Hg", style = TextStyle(fontFamily = family(font), fontSize = 100.sp), constraints = Constraints(),
            density = Density(1f, 1f), fontFamilyResolver = resolver)
        FontMetrics(probe.firstBaseline / 100f, (probe.height - probe.firstBaseline) / 100f)
    }

    fun words(text: String, format: CharFormat, size: Float = format.size ?: 11f): ShapedWords {
        if (words.size > 4000) words.clear()
        return words.getOrPut(WordsKey(text, format, size)) {
            val paragraph = shapeWords(text, format, size, format.color ?: BLACK)
            ShapedWords(paragraph, paragraph.getLineRight(0) / UNITS, paragraph.firstBaseline / UNITS) { shapeWords(text, format, size, it) }
        }
    }

    fun shapeWords(text: String, format: CharFormat, size: Float, color: Int): TextParagraph {
        val style = TextStyle(color = Color(color), fontSize = size.sp, fontFamily = family(format.font ?: BuiltInStyles.DEFAULT_FONT),
            fontWeight = if (format.bold == true) FontWeight.Bold else FontWeight.Normal, fontStyle = if (format.italic == true) FontStyle.Italic else FontStyle.Normal,
            letterSpacing = (format.letterSpacing ?: 0f).sp, fontFeatureSettings = SINGLE_LETTERS, textMotion = TextMotion.Animated)
        // Wide enough never to break, and no wider than shaping can take.
        return TextParagraph(text = text, style = style, constraints = Constraints(maxWidth = MAX_WIDTH), density = shapingDensity,
            fontFamilyResolver = resolver, maxLines = 1)
    }

    fun equation(latex: String, size: Float, color: Int): MathBox {
        if (equations.size > 1000) equations.clear()
        return equations.getOrPut(EquationKey(latex, size, color)) {
            EquationLayout { text, points, italic, bold ->
                words(text, CharFormat(font = if (text.all { it.code < 0x250 || it in '\u0391'..'\u03C9' }) "Tinos" else "Noto Sans Math", size = points, color = color,
                    italic = italic.takeIf { it }, bold = bold.takeIf { it }))
            }.layOut(latex, size)
        }
    }

    companion object {
        /**
         * Letters are not joined, as "ti" and "tt" would be in some fonts. Word does not join them either, so
         * lines break in the same places, and a PDF can hold every letter for searching and copying.
         * Written without quotes, which Android would allow and the desktop would not.
         */
        const val SINGLE_LETTERS = "liga 0, clig 0, calt 0"

        const val BLACK = 0xFF000000.toInt()
        private const val MAX_WIDTH = 60_000
    }
}
