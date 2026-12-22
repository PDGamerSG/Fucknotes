package com.example.fucknotes.document.ui.engine

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Night colours of a document, for the screen only. The same rule as the app's dark pages: lightness
 * is turned around and hue kept, short of pure white and a little paler, so blue stays blue and a
 * page of text does not glare.
 */
internal fun nightColor(argb: Int): Int = turned(argb, least = 0f, most = 0.88f)

/** Text colours: like the rest, but never too dark to read on black. */
internal fun nightText(argb: Int): Int = turned(argb, least = 0.45f, most = 0.88f)

/** Colours behind words stay dark, as the words on them become light. */
internal fun nightBackground(argb: Int): Int = turned(argb, least = 0.12f, most = 0.30f)

private fun turned(argb: Int, least: Float, most: Float): Int {
    val r = ((argb ushr 16) and 0xFF) / 255f
    val g = ((argb ushr 8) and 0xFF) / 255f
    val b = (argb and 0xFF) / 255f
    val high = max(r, max(g, b))
    val low = min(r, min(g, b))
    val lightness = (high + low) / 2f
    val spread = high - low
    val saturation = if (spread == 0f) 0f else spread / (1f - abs(2f * lightness - 1f))
    val hue = when {
        spread == 0f -> 0f
        high == r -> ((g - b) / spread).mod(6f)
        high == g -> (b - r) / spread + 2f
        else -> (r - g) / spread + 4f
    }
    return (argb and 0xFF000000.toInt()) or rgb(hue, saturation * 0.92f, (1f - lightness).coerceIn(least, most))
}

private fun rgb(hue: Float, saturation: Float, lightness: Float): Int {
    val chroma = (1f - abs(2f * lightness - 1f)) * saturation
    val second = chroma * (1f - abs(hue.mod(2f) - 1f))
    val (r, g, b) = when (hue.toInt()) {
        0 -> Triple(chroma, second, 0f)
        1 -> Triple(second, chroma, 0f)
        2 -> Triple(0f, chroma, second)
        3 -> Triple(0f, second, chroma)
        4 -> Triple(second, 0f, chroma)
        else -> Triple(chroma, 0f, second)
    }
    val lift = lightness - chroma / 2f
    fun channel(v: Float) = ((v + lift) * 255f + 0.5f).toInt().coerceIn(0, 255)
    return (channel(r) shl 16) or (channel(g) shl 8) or channel(b)
}

internal object NightPage {
    const val PAPER = 0xFF000000.toInt()
    /** The outline of a sheet, so a black page still reads as a page on a dark desk. */
    const val EDGE = 0xFF2C323D.toInt()
    const val DESK = 0xFF14171C.toInt()
}
internal object DayPage {
    const val PAPER = 0xFFFFFFFF.toInt()
    const val EDGE = 0xFFD9DEE6.toInt()
    const val DESK = 0xFFE9ECF1.toInt()
}
