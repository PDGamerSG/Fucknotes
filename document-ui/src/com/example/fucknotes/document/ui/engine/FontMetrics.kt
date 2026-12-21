package com.example.fucknotes.document.ui.engine

/** Above and below the baseline, as parts of the font size; together the line height Word uses. */
internal class FontMetrics(val ascent: Float, val descent: Float) {
    val line: Float get() = ascent + descent
}

/**
 * Line heights must be the same on every device, but each platform reads a font's own differently:
 * Android leaves out the line gap, Skia rounds. So the ones of the fonts we ship are written down here
 * (hhea ascent, descent plus gap), under their own names and the names they stand in for.
 */
private val bundled: Map<String, FontMetrics> = buildMap {
    fun add(ascent: Float, descent: Float, vararg names: String) { val m = FontMetrics(ascent, descent); for (name in names) put(name, m) }
    add(0.9521f, 0.2686f, "carlito", "calibri")
    add(0.9000f, 0.2500f, "caladea", "cambria")
    add(0.9053f, 0.2446f, "arimo", "arial", "helvetica")
    add(0.8911f, 0.2588f, "tinos", "times new roman", "times")
    add(0.8325f, 0.3003f, "cousine", "courier new", "courier")
    add(0.9277f, 0.3418f, "gelasio", "georgia")
    add(0.9688f, 0.2412f, "inter", "aptos", "segoe ui")
    add(1.0547f, 0.3403f, "comic relief", "comic sans ms")
    add(0.9500f, 0.2500f, "figtree")
    add(1.0500f, 0.4500f, "poppins")
    add(1.0060f, 0.2740f, "lora")
    add(1.0200f, 0.3000f, "jetbrains mono", "consolas")
    add(0.9840f, 0.3160f, "atkinson hyperlegible next")
    add(0.9600f, 0.3000f, "caveat")
    add(1.0420f, 0.3120f, "patrick hand")
    add(1.0630f, 0.5310f, "kalam")
    add(0.8960f, 0.4080f, "noto sans devanagari")
    add(0.9300f, 0.6250f, "noto serif devanagari")
    add(1.0820f, 0.2510f, "playfair display")
    add(0.9200f, 0.2800f, "dancing script")
    add(1.0580f, 0.2910f, "abril fatface")
    add(0.9863f, 0.4033f, "architects daughter")
    add(0.9000f, 0.3000f, "bebas neue")
    add(0.9760f, 0.3720f, "cinzel")
    add(1.0360f, 0.3350f, "dm serif display")
    add(0.9700f, 0.2700f, "libre baskerville", "baskerville")
    add(1.1930f, 0.2890f, "oswald")
    add(1.1094f, 0.3477f, "permanent marker")
    add(1.0000f, 0.2500f, "quicksand")
    add(0.7031f, 0.2969f, "special elite")
}

internal fun knownMetrics(font: String): FontMetrics? = bundled[font.lowercase()]
