package com.example.fucknotes.ui.editor.ink

import androidx.compose.ui.graphics.Color
import androidx.ink.brush.Brush
import androidx.ink.strokes.Stroke
import com.example.fucknotes.data.ink.InkStroke
import com.example.fucknotes.data.model.DefaultPenTray
import com.example.fucknotes.data.model.InkColors
import com.example.fucknotes.data.model.InkTool
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Night colours for pages, display-only.
 *
 * Nothing here touches what is stored or exported: the note keeps the colours it was written in,
 * and every reader — the page, its thumbnails, imported PDF and slide images, the attachment
 * strip — repaints through these rules when dark mode is on.
 *
 * The rules invert *lightness* and keep *hue*, so black ink reads as off-white, white paper as
 * black, and blue stays blue rather than turning orange the way a raw RGB inversion does.
 * Lightness is capped short of pure white and saturation eased a little, which is what keeps a
 * page of text from glaring in a dark room.
 */
object NightPalette {
    /** The sheet: true black, the one dark mode there is. */
    val paper: Color = Color.Black

    /** Rules, grid and dots on the dark sheet. */
    val rule: Color = Color(0xFF4A5566)

    /** The outline of a sheet, so a black page still reads as a page on the black desk. */
    val edge: Color = Color(0xFF2C323D)

    /** Brightest an inverted colour may become; pure white glares. */
    const val MAX_LIGHTNESS = 0.88f

    /** How much saturation is kept; a touch less reads softer on a dark ground. */
    const val SATURATION = 0.92f

    /** A highlight must stay light to read as a highlight over dark paper. */
    const val MIN_HIGHLIGHT_LIGHTNESS = 0.60f

    /**
     * A 4x5 colour matrix (Android layout, offsets in 0–255) for bitmaps: invert, then rotate hue
     * by a half turn so hues survive, then scale down so white paper lands on [paper] — black —
     * and black text on a soft off-white instead of pure white.
     */
    val imageMatrix: FloatArray = run {
        // Hue-preserving inversion: invert followed by a 180° hue rotation.
        val a = 0.333f
        val b = -0.667f
        // Ease: v' = SCALE * v, so the brightest an inverted pixel gets is short of white.
        val scale = 0.86f
        floatArrayOf(
            a * scale, b * scale, b * scale, 0f, 255f * scale,
            b * scale, a * scale, b * scale, 0f, 255f * scale,
            b * scale, b * scale, a * scale, 0f, 255f * scale,
            0f, 0f, 0f, 1f, 0f,
        )
    }

    /** Applies [imageMatrix] to one pixel; pure Kotlin so the matrix can be checked on the JVM. */
    fun applyImageMatrix(argb: Int): Int {
        val m = imageMatrix
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val bl = argb and 0xFF
        fun row(i: Int) = (m[i * 5] * r + m[i * 5 + 1] * g + m[i * 5 + 2] * bl + m[i * 5 + 4])
            .toInt().coerceIn(0, 255)
        return (argb and 0xFF000000.toInt()) or (row(0) shl 16) or (row(1) shl 8) or row(2)
    }
}

/**
 * The night version of one ink colour.
 *
 * Lightness is inverted and capped, hue kept, saturation eased. A highlighter is the exception:
 * it is already a light, translucent wash and inverting it would leave a dark smear, so it keeps
 * its colour and is only lifted if it was dark.
 */
internal fun darkReaderArgb(argb: Int, tool: InkTool = InkTool.PEN): Int {
    val alpha = argb ushr 24
    val (h, s, l) = rgbToHsl(argb)
    val lightness = if (tool == InkTool.HIGHLIGHTER) max(l, NightPalette.MIN_HIGHLIGHT_LIGHTNESS)
    else min(NightPalette.MAX_LIGHTNESS, 1f - l)
    val rgb = hslToRgb(h, s * NightPalette.SATURATION, lightness)
    return (alpha shl 24) or rgb
}

/**
 * Wet ink is drawn in night colour so it matches the page while the pen is down, but what is
 * stored must be the colour the user chose. Each night brush remembers the daylight brush it was
 * made from, and a finished stroke is handed back in that brush before it reaches the note —
 * otherwise the saved colour was already inverted, the dry layer inverted it again, and the
 * stroke changed shade the moment the pen lifted.
 *
 * This map holds its keys strongly, on purpose. It was a weak map once, and brushes compare by
 * value: the second stroke with the same pen made a brush equal to the first, the map kept the
 * *first* brush object as the key, that object had nothing left holding it, and the collector
 * dropped the entry while the second stroke was still being written. The lookup then missed,
 * the night colour was stored, and the stroke changed shade on pen lift — now and then, whenever
 * a collection fell in between. A night-to-day mapping is a pure function of the pen, so a small
 * bounded cache keyed by value is both correct and enough.
 */
private val daylightBrushes: MutableMap<Brush, Brush> = Collections.synchronizedMap(
    object : LinkedHashMap<Brush, Brush>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Brush, Brush>?): Boolean = size > 512
    }
)

/** This brush in night colour, remembering [this] as the colour to store. */
internal fun Brush.forNight(tool: InkTool): Brush {
    val night = copyWithColorIntArgb(darkReaderArgb(colorIntArgb, tool))
    daylightBrushes[night] = this
    return night
}

/** A stroke drawn with a night brush, back in the brush it stands for; any other stroke as is. */
internal fun Stroke.daylight(): Stroke {
    val real = daylightBrushes[brush] ?: return this
    return copy(real)
}

/**
 * Re-tessellating a stroke every frame is what made the old inversion stutter; the night copy is
 * built once per stroke and dropped with it.
 */
private val nightStrokes: MutableMap<Stroke, Stroke> = Collections.synchronizedMap(WeakHashMap())

internal fun InkStroke.forDarkReader(): Stroke = nightStrokes.getOrPut(stroke) {
    // Only the colour differs, so the copy shares the outline that was already built.
    stroke.copy(nightBrush())
}

private fun InkStroke.nightBrush() = brush.copyWithColorIntArgb(darkReaderArgb(brush.colorIntArgb, tool))

/** For a picture of a page nobody is reading: an outline that was not needed before is not kept. */
internal fun InkStroke.once(dark: Boolean): Stroke = when {
    built -> if (dark) forDarkReader() else stroke
    else -> outline(if (dark) nightBrush() else brush)
}

// ---- night colours that were stored by mistake ------------------------------

/** The pen colours of the first palette, still on the pages written with it. */
private val LegacyInks: List<Int> = listOf(
    0xFF1B1B1F.toInt(), 0xFF5A5A66.toInt(), 0xFF2F6FED.toInt(), 0xFF1B9AAA.toInt(),
    0xFF2E9E5B.toInt(), 0xFFE8A317.toInt(), 0xFFE23B3B.toInt(), 0xFF8E44AD.toInt(),
    0xFFFFE14D.toInt(), 0xFF7BE0A6.toInt(), 0xFFFFAFCC.toInt(), 0xFFFFFFFF.toInt(),
)

/** Every colour a pen has been able to hold: today's palette and tray, and the palette before it. */
internal val KnownInks: Set<Int> =
    (LegacyInks + InkColors + DefaultPenTray.map { it.colorArgb }).toSet()

/** Night colour to the pen it came from, by RGB; today's palette wins a tie with the old one. */
private fun nightToDay(tool: InkTool): Map<Int, Int> {
    val known = KnownInks.map { it and 0xFFFFFF }.toSet()
    return (LegacyInks + DefaultPenTray.map { it.colorArgb } + InkColors)
        .associateBy({ darkReaderArgb(it, tool) and 0xFFFFFF }, { it and 0xFFFFFF })
        // A colour a pen can really hold is never a slip, whatever it happens to be the night of.
        // Neither is black: it is the night form of the white pen, but it is also plain black
        // ink from outside the tray, and turning that white would erase it from a light page.
        .filter { (night, day) -> night != day && night !in known && night != BLACK_RGB }
}

private const val BLACK_RGB = 0x000000

private val penNightToDay: Map<Int, Int> by lazy { nightToDay(InkTool.PEN) }
private val highlighterNightToDay: Map<Int, Int> by lazy { nightToDay(InkTool.HIGHLIGHTER) }

/**
 * The pen colour a stored night colour stands for, or null when [argb] is an honest colour.
 *
 * While the night-to-day lookup above was a weak map, a stroke written on a dark page now and
 * then reached the note in the colour it was *drawn* in. Such a stroke is inverted a second time
 * on a dark page and is a pale ghost on a light one, so a line of writing changes shade partway
 * through. Pens only ever hold palette colours, and no palette colour is the night form of
 * another, so a stored colour that is exactly the night form of a palette pen can only be one of
 * those strokes — black excepted, which is left alone. Alpha is the stroke's own and is kept.
 */
internal fun daylightOfNightSlip(argb: Int, tool: InkTool): Int? {
    val table = if (tool == InkTool.HIGHLIGHTER) highlighterNightToDay else penNightToDay
    val day = table[argb and 0xFFFFFF] ?: return null
    return (argb and 0xFF000000.toInt()) or day
}

// ---- colour maths, dependency-free so it runs in JVM tests ----------------

internal fun rgbToHsl(argb: Int): Triple<Float, Float, Float> {
    val r = ((argb ushr 16) and 0xFF) / 255f
    val g = ((argb ushr 8) and 0xFF) / 255f
    val b = (argb and 0xFF) / 255f
    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    val l = (maxC + minC) / 2f
    if (maxC == minC) return Triple(0f, 0f, l)
    val d = maxC - minC
    val s = if (l > 0.5f) d / (2f - maxC - minC) else d / (maxC + minC)
    val h = when (maxC) {
        r -> ((g - b) / d + (if (g < b) 6f else 0f)) / 6f
        g -> ((b - r) / d + 2f) / 6f
        else -> ((r - g) / d + 4f) / 6f
    }
    return Triple(h, s, l)
}

internal fun hslToRgb(h: Float, s: Float, l: Float): Int {
    fun hue(p: Float, q: Float, t0: Float): Float {
        var t = t0
        if (t < 0f) t += 1f
        if (t > 1f) t -= 1f
        return when {
            t < 1f / 6f -> p + (q - p) * 6f * t
            t < 1f / 2f -> q
            t < 2f / 3f -> p + (q - p) * (2f / 3f - t) * 6f
            else -> p
        }
    }
    val r: Float; val g: Float; val b: Float
    if (s <= 0f) { r = l; g = l; b = l } else {
        val q = if (l < 0.5f) l * (1f + s) else l + s - l * s
        val p = 2f * l - q
        r = hue(p, q, h + 1f / 3f); g = hue(p, q, h); b = hue(p, q, h - 1f / 3f)
    }
    fun channel(v: Float) = (v * 255f + 0.5f).toInt().coerceIn(0, 255)
    return (channel(r) shl 16) or (channel(g) shl 8) or channel(b)
}

/** Hue distance on the colour wheel, for tests and tuning. */
internal fun hueDistance(a: Float, b: Float): Float {
    val d = abs(a - b)
    return min(d, 1f - d)
}
