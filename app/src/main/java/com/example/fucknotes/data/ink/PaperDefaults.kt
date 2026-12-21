package com.example.fucknotes.data.ink

/**
 * What a page falls back to when the note has stored nothing of its own.
 *
 * A zero in the note's paper columns means "unset", and both the editor and the exporter resolve it
 * here, so a page and its PDF are ruled identically.
 */
const val DEFAULT_RULE_SPACING_DP = 24f

/** The range the New Notebook sheet offers, in points between rules. */
val RuleSpacingRange = 8f..48f

/** Dots are a guide for the hand, not lines to write on: they stand wider than rules set the same. */
private const val DOT_SPREAD = 1.77f

/** Closer together than this on screen, dots turn into a grey haze over the writing. */
private const val CLOSEST_DOTS_PX = 18f

/**
 * Distance between rules or dots for a stored [spacing], in points. Dots divide the page evenly,
 * fourteen across an A4 sheet at the default, so both margins match whatever the page size.
 */
fun paperPitch(style: com.example.fucknotes.data.model.PaperStyle, spacing: Float, pageWidth: Float = 0f): Float {
    if (style != com.example.fucknotes.data.model.PaperStyle.DOTTED) return spacing
    val pitch = spacing * DOT_SPREAD
    return if (pageWidth <= pitch) pitch else pageWidth / kotlin.math.round(pageWidth / pitch)
}

/** Where the first rule or dot sits, from the page's edge. */
fun paperStart(style: com.example.fucknotes.data.model.PaperStyle, pitch: Float): Float =
    if (style == com.example.fucknotes.data.model.PaperStyle.DOTTED) pitch / 2 else pitch

/** Zoomed far out, only every second, fourth… dot is drawn, on the same places as before. */
fun dotStride(style: com.example.fucknotes.data.model.PaperStyle, pitchPx: Float): Float {
    if (style != com.example.fucknotes.data.model.PaperStyle.DOTTED || pitchPx <= 0f) return pitchPx
    var step = pitchPx
    while (step < CLOSEST_DOTS_PX) step *= 2
    return step
}
