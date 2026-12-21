package com.example.fucknotes.media.docx

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.style.MetricAffectingSpan
import android.text.style.ReplacementSpan
import com.example.fucknotes.media.pptx.XmlNode

/** Word properties from the most general source to the most specific; the last one to speak wins. */
internal class Props(val layers: List<XmlNode>) {
    fun node(name: String): XmlNode? = layers.lastOrNull { it.child(name) != null }?.child(name)
    fun attr(name: String, attribute: String = "w:val"): String? =
        layers.lastOrNull { it.child(name)?.attr(attribute) != null }?.child(name)?.attr(attribute)
    /** On/off properties are on when present without a value. */
    fun on(name: String): Boolean = node(name)?.let { it.attr("w:val")?.let { v -> v !in OFF } ?: true } ?: false
    fun points(name: String, vararg attributes: String): Float? =
        attributes.firstNotNullOfOrNull { attr(name, it)?.toFloatOrNull() }?.div(20f)
    operator fun plus(more: List<XmlNode?>) = Props(layers + more.filterNotNull())

    private companion object { val OFF = setOf("0", "false", "off", "none") }
}

/** Fonts Android does not ship are drawn in the nearest family, squeezed to the same line lengths. */
internal class Face(val typeface: Typeface, val scaleX: Float) {
    companion object {
        fun of(name: String?, bold: Boolean, italic: Boolean): Face {
            val font = name.orEmpty().lowercase()
            val (family, scale) = when {
                listOf("courier", "consol", "mono", "menlo", "lucida console").any { it in font } -> "monospace" to 0.99f
                listOf("times", "liberation serif", "garamond").any { it in font } -> "serif" to 0.88f
                listOf("cambria", "georgia", "serif", "book antiqua", "palatino", "century", "roman").any { it in font } && "sans" !in font -> "serif" to 0.94f
                listOf("calibri", "carlito", "aptos", "candara", "corbel").any { it in font } -> "sans-serif" to 0.92f
                "narrow" in font -> "sans-serif-condensed" to 0.95f
                else -> "sans-serif" to 1f
            }
            val style = (if (bold) Typeface.BOLD else 0) or (if (italic) Typeface.ITALIC else 0)
            return Face(Typeface.create(family, style), scale)
        }
    }
}

internal class RunSpan(
    val size: Float, val face: Face, val color: Int, val underline: Boolean, val strike: Boolean,
    val spacing: Float, val shift: Float,
) : MetricAffectingSpan() {
    override fun updateMeasureState(paint: TextPaint) = apply(paint)
    override fun updateDrawState(paint: TextPaint) = apply(paint)
    fun apply(paint: TextPaint) {
        paint.textSize = size
        paint.typeface = face.typeface
        paint.textScaleX = face.scaleX
        paint.color = color
        paint.isUnderlineText = underline
        paint.isStrikeThruText = strike
        paint.letterSpacing = if (size > 0f) spacing / size else 0f
        paint.baselineShift += shift.toInt()
    }
}

/** A picture that sits on the line like a letter. */
internal class PictureSpan(val bitmap: Bitmap?, val width: Float, val height: Float) : ReplacementSpan() {
    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        fm?.apply { ascent = -kotlin.math.ceil(height).toInt(); top = ascent; descent = 0; bottom = 0 }
        return kotlin.math.ceil(width).toInt()
    }
    override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) =
        drawPicture(canvas, bitmap, RectF(x, y - height, x + width, y.toFloat()))
}

/** A tab that pushes what follows it against a right or centre stop, with an optional dotted leader. */
internal class AlignedTabSpan(private val width: Float, private val leader: Boolean) : ReplacementSpan() {
    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        fm?.let { paint.getFontMetricsInt(it) }
        return width.toInt()
    }
    override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        if (!leader) return
        val step = paint.measureText(".") * 1.6f
        var at = x + step
        while (step > 0f && at < x + width.toInt() - step) { canvas.drawText(".", at, y.toFloat(), paint); at += step }
    }
}

private val pictures = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
private val missing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.LTGRAY; strokeWidth = 0.75f }

/** A format Android cannot read still leaves its outline, so the gap explains itself. */
internal fun drawPicture(canvas: Canvas, bitmap: Bitmap?, at: RectF) {
    if (bitmap != null) canvas.drawBitmap(bitmap, null, at, pictures)
    else {
        canvas.drawRect(at, missing)
        canvas.drawLine(at.left, at.top, at.right, at.bottom, missing)
        canvas.drawLine(at.left, at.bottom, at.right, at.top, missing)
    }
}

internal fun highlightColor(name: String?): Int? = when (name) {
    null, "none" -> null
    "yellow" -> 0xFFFFFF00; "green" -> 0xFF00FF00; "cyan" -> 0xFF00FFFF; "magenta" -> 0xFFFF00FF
    "blue" -> 0xFF0000FF; "red" -> 0xFFFF0000; "darkBlue" -> 0xFF000080; "darkCyan" -> 0xFF008080
    "darkGreen" -> 0xFF008000; "darkMagenta" -> 0xFF800080; "darkRed" -> 0xFF800000; "darkYellow" -> 0xFF808000
    "darkGray" -> 0xFF808080; "lightGray" -> 0xFFC0C0C0; "black" -> 0xFF000000
    else -> null
}?.toInt()

/** The number or bullet of a list item, as Word writes it. */
internal object ListMarker {
    fun number(value: Int, format: String): String = when (format) {
        "lowerLetter" -> letters(value).lowercase()
        "upperLetter" -> letters(value)
        "lowerRoman" -> roman(value).lowercase()
        "upperRoman" -> roman(value)
        "decimalZero" -> value.toString().padStart(2, '0')
        "none" -> ""
        else -> value.toString()
    }

    /** Symbol fonts keep their bullets in the private use area, where no other font has a glyph. */
    fun bullet(text: String, font: String?): String {
        val c = text.firstOrNull() ?: return ""
        if (c == 'o' && font.orEmpty().contains("Courier", true)) return "○"
        val code = c.code and 0xFF
        val symbolic = c.code in 0xF000..0xF0FF || font.orEmpty().contains("Wingdings", true) || font.orEmpty().contains("Symbol", true)
        if (!symbolic || c.code in 0x2000..0x2FFF) return text
        return when (code) {
            0xA7, 0x6E -> "▪"; 0xD8 -> "➢"; 0xFC -> "✓"; 0x71 -> "❑"; 0x76 -> "❖"; 0x2D -> "-"; 0xE0 -> "→"
            else -> "•"
        }
    }

    private fun letters(value: Int): String = if (value < 1) "" else ('A' + (value - 1) % 26).toString().repeat((value - 1) / 26 + 1)

    private fun roman(value: Int): String {
        var left = value
        return buildString {
            for ((n, s) in listOf(1000 to "M", 900 to "CM", 500 to "D", 400 to "CD", 100 to "C", 90 to "XC", 50 to "L",
                40 to "XL", 10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I")) while (left >= n) { append(s); left -= n }
        }
    }
}
