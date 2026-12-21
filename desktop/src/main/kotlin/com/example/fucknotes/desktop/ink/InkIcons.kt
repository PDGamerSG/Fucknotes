package com.example.fucknotes.desktop.ink

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * The tablet's icons and a few the desktop adds, drawn as one hand: a single round-ended line of even weight, with a
 * breath of tone inside the shapes that hold something. They sit over a page of handwriting all
 * day, so they are light, and alike enough that only the tool in hand stands out.
 */
internal object InkIcons {
    val Pages by icon(box(4f, 4f, 6.6f, 6.6f, 2f) + box(13.4f, 4f, 6.6f, 6.6f, 2f) + box(4f, 13.4f, 6.6f, 6.6f, 2f) +
        box(13.4f, 13.4f, 6.6f, 6.6f, 2f), tone = box(4f, 4f, 6.6f, 6.6f, 2f) + box(13.4f, 13.4f, 6.6f, 6.6f, 2f))
    val Undo by icon("M8.5 5L4.5 9L8.5 13M4.5 9H14a5.25 5.25 0 0 1 0 10.5H9.5")
    val Redo by icon("M15.5 5L19.5 9L15.5 13M19.5 9H10a5.25 5.25 0 0 0 0 10.5H14.5")
    val AddPage by icon(box(5f, 3.5f, 14f, 17f, 3.2f) + "M12 8.75V15.25M8.75 12H15.25", tone = box(5f, 3.5f, 14f, 17f, 3.2f))
    val More by icon("", solid = dot(5.5f, 12f, 1.6f) + dot(12f, 12f, 1.6f) + dot(18.5f, 12f, 1.6f))
    val Eraser by icon(
        "M13.4 4.4a2.3 2.3 0 0 1 3.25 0l2.95 2.95a2.3 2.3 0 0 1 0 3.25L11.1 19.1a2.3 2.3 0 0 1 -3.25 0L4.9 16.15a2.3 2.3 0 0 1 0 -3.25Z" +
            "M9.15 8.65L15.35 14.85M15 20H20",
        tone = "M9.15 8.65L15.35 14.85L11.1 19.1a2.3 2.3 0 0 1 -3.25 0L4.9 16.15a2.3 2.3 0 0 1 0 -3.25Z",
    )
    val Lasso by icon(
        "M12 4.3c4.7 0 8.5 2.5 8.5 5.6s-3.8 5.6 -8.5 5.6s-8.5 -2.5 -8.5 -5.6S7.3 4.3 12 4.3Z" +
            "M6.3 14a1.9 1.9 0 1 0 2.4 1.5M8.7 15.6c0.4 1.9 -0.2 3.4 -1.9 4.6",
        tone = "M12 4.3c4.7 0 8.5 2.5 8.5 5.6s-3.8 5.6 -8.5 5.6s-8.5 -2.5 -8.5 -5.6S7.3 4.3 12 4.3Z",
    )
    val Shapes by icon(dot(16f, 8f, 4f) + box(4f, 11.4f, 8.6f, 8.6f, 2.2f), tone = box(4f, 11.4f, 8.6f, 8.6f, 2.2f))
    val Highlighter by icon(
        "M14.2 4.1L19.9 9.8L12.5 17.2L6.8 11.5ZM6.8 11.5L5.2 16.6L7.4 18.8L12.5 17.2M4 21H20", tone = "M6.8 11.5L5.2 16.6L7.4 18.8L12.5 17.2Z")
    val Plus by icon("M12 5.5V18.5M5.5 12H18.5")
    val Close by icon("M7.5 7.5L16.5 16.5M16.5 7.5L7.5 16.5")
    val Down by icon("M7 10L12 15L17 10")
    val Copy by icon(box(8.5f, 8.5f, 11.5f, 11.5f, 2.6f) +
        "M15.5 5.6a2.4 2.4 0 0 0 -2.2 -1.6H6.6A2.6 2.6 0 0 0 4 6.6V13.3a2.4 2.4 0 0 0 1.6 2.2", tone = box(8.5f, 8.5f, 11.5f, 11.5f, 2.6f))
    val Trash by icon("M4.5 7H19.5M9.5 7V5.2a1.2 1.2 0 0 1 1.2 -1.2h2.6a1.2 1.2 0 0 1 1.2 1.2V7" +
        "M6.5 7L7.3 18a2 2 0 0 0 2 1.9h5.4a2 2 0 0 0 2 -1.9L17.5 7M10.3 11V16M13.7 11V16")
    val Crop by icon("M7 3.5V14.8a2.2 2.2 0 0 0 2.2 2.2H20.5M3.5 7H14.8a2.2 2.2 0 0 1 2.2 2.2V20.5", tone = box(7f, 7f, 10f, 10f, 2.2f))
    val Turn by icon("M18.9 13.2a7 7 0 1 1 -2.1 -5.9L18.8 9.2M18.9 5V9.3H14.6")
    val FitPage by icon("M4 5V19M20 5V19M7.4 12H16.6M10 9.4L7.4 12L10 14.6M14 9.4L16.6 12L14 14.6")
    val Pen by icon("M15.3 4.9a2.1 2.1 0 0 1 3 0l0.8 0.8a2.1 2.1 0 0 1 0 3L9 18.8L4.6 19.4L5.2 15ZM13.2 7L17 10.8", tone = "M13.2 7L17 10.8L9 18.8L4.6 19.4L5.2 15Z")
    val Marker by icon("M9.2 4H14.8V12.4L16.4 15.4V20H7.6V15.4L9.2 12.4ZM9.2 12.4H14.8", tone = "M9.2 12.4H14.8L16.4 15.4V20H7.6V15.4Z")
    val Dashed by icon("M4 12H7.4M10.3 12H13.7M16.6 12H20")
    val Hand by icon("M8.2 12.6V6.6a1.45 1.45 0 0 1 2.9 0V11M11.1 10.6V5a1.45 1.45 0 0 1 2.9 0V10.8M14 11V6.4a1.45 1.45 0 0 1 2.9 0V13.6" +
        "a6.6 6.6 0 0 1 -6.6 6.6c-2.4 0 -3.9 -1.1 -5 -3.1L3.6 13.9a1.45 1.45 0 0 1 2.4 -1.6L8.2 14.9")
    val Picture by icon(box(3.8f, 5f, 16.4f, 14f, 3f) + "M4.4 16.2L8.9 11.9a1.5 1.5 0 0 1 2.1 0L16.8 17.8" + dot(15.4f, 9.4f, 1.4f),
        tone = "M4.4 16.2L8.9 11.9a1.5 1.5 0 0 1 2.1 0L17.8 19H6.8a2.4 2.4 0 0 1 -2.4 -2.8Z")
    val Paper by icon(box(5f, 3.5f, 14f, 17f, 3.2f) + "M8.5 8.6H15.5M8.5 12H15.5M8.5 15.4H15.5", tone = box(5f, 3.5f, 14f, 17f, 3.2f))
    val Colors by icon("M12 3.9C15 7.5 17.7 10.4 17.7 14a5.7 5.7 0 0 1 -11.4 0C6.3 10.4 9 7.5 12 3.9Z",
        tone = "M6.3 14H17.7a5.7 5.7 0 0 1 -11.4 0Z")
    val Duplicate by icon(box(8.5f, 8.5f, 11.5f, 11.5f, 2.6f) + "M14.25 11.6V16.9M11.6 14.25H16.9" +
        "M15.5 5.6a2.4 2.4 0 0 0 -2.2 -1.6H6.6A2.6 2.6 0 0 0 4 6.6V13.3a2.4 2.4 0 0 0 1.6 2.2")
    val Line by icon("M5.5 18.5L18.5 5.5")
    val Arrow by icon("M5.5 18.5L18.5 5.5M10.4 5.5H18.5V13.6")
    val Rectangle by icon(box(4f, 6f, 16f, 12f, 1.6f))
    val Circle by icon(dot(12f, 12f, 7.6f))
    val Sun by icon(dot(12f, 12f, 3.7f) + "M12 3.6V5.2M12 18.8V20.4M3.6 12H5.2M18.8 12H20.4M6.1 6.1L7.2 7.2M16.8 16.8L17.9 17.9M17.9 6.1L16.8 7.2M7.2 16.8L6.1 17.9", tone = dot(12f, 12f, 3.7f))
    val Moon by icon("M19.4 14.4A7.9 7.9 0 1 1 9.6 4.6a6.3 6.3 0 0 0 9.8 9.8Z", tone = "M19.4 14.4A7.9 7.9 0 1 1 9.6 4.6a6.3 6.3 0 0 0 9.8 9.8Z")
    val Done by icon("M5.5 12.6L10 17L18.5 7.6")

    private fun box(x: Float, y: Float, w: Float, h: Float, r: Float) =
        "M${x + r} ${y}h${w - 2 * r}a$r $r 0 0 1 $r ${r}v${h - 2 * r}a$r $r 0 0 1 ${-r} ${r}h${2 * r - w}a$r $r 0 0 1 ${-r} ${-r}v${2 * r - h}a$r $r 0 0 1 $r ${-r}Z"

    private fun dot(x: Float, y: Float, r: Float) = "M${x - r} ${y}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0Z"

    private fun icon(line: String, tone: String = "", solid: String = "") = lazy {
        val ink = SolidColor(Color.Black)
        ImageVector.Builder("Ink", 24.dp, 24.dp, 24f, 24f).apply {
            if (tone.isNotEmpty()) addPath(addPathNodes(tone), fill = ink, fillAlpha = 0.16f)
            if (solid.isNotEmpty()) addPath(addPathNodes(solid), fill = ink)
            if (line.isNotEmpty()) addPath(addPathNodes(line), stroke = ink, strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        }.build()
    }
}
