package com.example.fucknotes.ui.editor.ink

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * The editor's own icons, drawn as one hand: a single round-ended line of even weight, with a
 * breath of tone inside the shapes that hold something. They sit over a page of handwriting all
 * day, so they are light, and alike enough that only the tool in hand stands out.
 */
internal object InkIcons {
    val Back by icon("M14.5 5.5L8 12L14.5 18.5")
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
    val MovePage by icon("M12 3.8V20.2M9.2 6.6L12 3.8L14.8 6.6M9.2 17.4L12 20.2L14.8 17.4M3.8 12H20.2M6.6 9.2L3.8 12L6.6 14.8M17.4 9.2L20.2 12L17.4 14.8")
    val FingerDraw by icon("M4 15.5c2.5 -7 5 -8.5 6 -6.5s-2.5 6.5 0 7s3.5 -5 5.5 -5s0.5 4 4.5 3.5")
    val PenOnly by icon(
        "M15.3 4.9a2.1 2.1 0 0 1 3 0l0.8 0.8a2.1 2.1 0 0 1 0 3L9 18.8L4.6 19.4L5.2 15ZM13.2 7L17 10.8", tone = "M13.2 7L17 10.8L9 18.8L4.6 19.4L5.2 15Z")
    val Tools by icon("M4.5 8H13M17.4 8H19.5M4.5 16H6.6M11 16H19.5" + dot(15.2f, 8f, 2.2f) + dot(8.8f, 16f, 2.2f))
    val Lock by icon(BODY + "M8.5 10.5V8a3.5 3.5 0 0 1 7 0V10.5M12 14.3V16.2", tone = BODY)
    val LockOpen by icon(BODY + "M8.5 10.5V7.6a3.5 3.5 0 0 1 6.8 -1.1M12 14.3V16.2")
    val Plus by icon("M12 5.5V18.5M5.5 12H18.5")
    val Close by icon("M7.5 7.5L16.5 16.5M16.5 7.5L7.5 16.5")
    val Previous by icon("M14 7L9 12L14 17")
    val Next by icon("M10 7L15 12L10 17")
    val Down by icon("M7 10L12 15L17 10")
    val Show by icon("M3 12c2.4 -4.2 5.4 -6.3 9 -6.3s6.6 2.1 9 6.3c-2.4 4.2 -5.4 6.3 -9 6.3s-6.6 -2.1 -9 -6.3Z" + dot(12f, 12f, 2.7f), tone = dot(12f, 12f, 2.7f))
    val Copy by icon(box(8.5f, 8.5f, 11.5f, 11.5f, 2.6f) +
        "M15.5 5.6a2.4 2.4 0 0 0 -2.2 -1.6H6.6A2.6 2.6 0 0 0 4 6.6V13.3a2.4 2.4 0 0 0 1.6 2.2", tone = box(8.5f, 8.5f, 11.5f, 11.5f, 2.6f))
    val Trash by icon("M4.5 7H19.5M9.5 7V5.2a1.2 1.2 0 0 1 1.2 -1.2h2.6a1.2 1.2 0 0 1 1.2 1.2V7" +
        "M6.5 7L7.3 18a2 2 0 0 0 2 1.9h5.4a2 2 0 0 0 2 -1.9L17.5 7M10.3 11V16M13.7 11V16")

    val Crop by icon("M7 3.5V14.8a2.2 2.2 0 0 0 2.2 2.2H20.5M3.5 7H14.8a2.2 2.2 0 0 1 2.2 2.2V20.5", tone = box(7f, 7f, 10f, 10f, 2.2f))
    val Turn by icon("M18.9 13.2a7 7 0 1 1 -2.1 -5.9L18.8 9.2M18.9 5V9.3H14.6")
    val FitPage by icon("M4 5V19M20 5V19M7.4 12H16.6M10 9.4L7.4 12L10 14.6M14 9.4L16.6 12L14 14.6")
    val Done by icon("M5.5 12.6L10 17L18.5 7.6")

    private const val BODY = "M8.3 10.5h7.4a2.8 2.8 0 0 1 2.8 2.8v3.9a2.8 2.8 0 0 1 -2.8 2.8h-7.4a2.8 2.8 0 0 1 -2.8 -2.8v-3.9a2.8 2.8 0 0 1 2.8 -2.8Z"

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
