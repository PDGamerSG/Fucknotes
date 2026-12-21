package com.example.fucknotes.desktop.ink

import kotlinx.serialization.Serializable

/** The tools of the tablet's pen bar, by the names it stores strokes and pens under. */
@Serializable
internal enum class InkTool {
    PEN, MARKER, HIGHLIGHTER, DASHED,

    /** Removes whole strokes it passes over. */
    ERASER,

    /** The hand: moves the page. */
    PAN,

    /** Picks strokes and pictures: a click takes one, a loop takes what it circles. */
    LASSO,
    SHAPE,

    /** Temporary red highlight. It fades, and is never part of the note. */
    LASER;

    val isBrush: Boolean get() = this == PEN || this == MARKER || this == HIGHLIGHTER || this == DASHED
}

@Serializable
internal enum class InkShape(val label: String) {
    LINE("Line"), ARROW("Arrow"), RECTANGLE("Rectangle"), CIRCLE("Circle")
}

/** One slot of the pen tray: it keeps its own colour and nib. */
@Serializable
internal data class PenPreset(val tool: InkTool, val colorArgb: Int, val widthDp: Float) {
    val widthRange: ClosedFloatingPointRange<Float> get() = if (tool == InkTool.HIGHLIGHTER) 8f..36f else 1f..16f
    val label: String get() = when (tool) {
        InkTool.MARKER -> "Marker"
        InkTool.HIGHLIGHTER -> "Highlighter"
        InkTool.DASHED -> "Dashed pen"
        else -> "Pen"
    }
}

// The tray, inks and papers are the tablet's, so a note looks at home on both.
internal val DefaultPenTray: List<PenPreset> = listOf(
    PenPreset(InkTool.PEN, 0xFF171B23.toInt(), 2.5f),
    PenPreset(InkTool.PEN, 0xFF7B818A.toInt(), 2.5f),
    PenPreset(InkTool.PEN, 0xFF2386DC.toInt(), 2.5f),
    PenPreset(InkTool.PEN, 0xFFE84158.toInt(), 2.5f),
    PenPreset(InkTool.PEN, 0xFF299B62.toInt(), 2.5f),
    PenPreset(InkTool.PEN, 0xFFF18432.toInt(), 2.5f),
    PenPreset(InkTool.HIGHLIGHTER, 0xFFFFDF43.toInt(), 18f),
    PenPreset(InkTool.HIGHLIGHTER, 0xFF9ADD70.toInt(), 18f),
    PenPreset(InkTool.MARKER, 0xFF9C5B31.toInt(), 6f),
    PenPreset(InkTool.DASHED, 0xFFC75AA4.toInt(), 3f),
)

internal val InkColors: List<Int> = listOf(
    0xFF171B23.toInt(), 0xFF7B818A.toInt(), 0xFFD1D5DB.toInt(), 0xFFFFFFFF.toInt(),
    0xFF2386DC.toInt(), 0xFFE84158.toInt(), 0xFF299B62.toInt(), 0xFFFFDF43.toInt(),
    0xFFF18432.toInt(), 0xFFC75AA4.toInt(), 0xFF9C5B31.toInt(), 0xFFFFBC7E.toInt(),
    0xFF9ADD70.toInt(), 0xFF44BF42.toInt(), 0xFF7954A1.toInt(), 0xFF279DA8.toInt(),
)

internal val PaperColors: List<Int> = listOf(
    0xFFF1F5FA.toInt(), 0xFFFFFFFF.toInt(), 0xFFFBF3DE.toInt(), 0xFFEDF3EC.toInt(),
)

internal val LineColors: List<Int> = listOf(
    0xFF8795AA.toInt(), 0xFFA9C8F0.toInt(), 0xFFE58A8A.toInt(), 0xFF6C4CE0.toInt(),
)

internal const val DEFAULT_RULE_SPACING = 24
internal val RuleSpacingRange = 8..48
internal val EraserRadiusRange = 2..36
