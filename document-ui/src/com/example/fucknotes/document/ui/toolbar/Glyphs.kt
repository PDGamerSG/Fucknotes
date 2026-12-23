package com.example.fucknotes.document.ui.toolbar

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * The editor's icons, one hand: a 20-unit grid, one line weight, round ends.
 *
 * Path data is parsed when an icon is first shown, so opening a document pays for the visible ones only.
 */
internal object Glyphs {
    private const val LINE = 1.45f
    private const val LINES = "M3 4.5H17M3 15.5H17"
    private const val SHEET = "M4.5 3H15.5V17H4.5Z"
    private const val FRAME = "M3 4H17V16H3Z"

    private fun icon(name: String, vararg strokes: String, width: Float = LINE, fill: String? = null, dots: String? = null) = lazy {
        ImageVector.Builder(name, 20.dp, 20.dp, 20f, 20f).apply {
            val ink = SolidColor(Color.Black)
            fill?.let { addPath(PathParser().parsePathString(it).toNodes(), fill = ink) }
            for (stroke in strokes) addPath(PathParser().parsePathString(stroke).toNodes(), stroke = ink,
                strokeLineWidth = width, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
            dots?.let { addPath(PathParser().parsePathString(it).toNodes(), stroke = ink,
                strokeLineWidth = 2.3f, strokeLineCap = StrokeCap.Round) }
        }.build()
    }

    val undo by icon("undo", "M7 4L3.5 7.5L7 11M3.5 7.5H12A4.25 4.25 0 0 1 12 16H8")
    val redo by icon("redo", "M13 4L16.5 7.5L13 11M16.5 7.5H8A4.25 4.25 0 0 0 8 16H12")
    val more by icon("more", dots = "M4.5 10h.01M10 10h.01M15.5 10h.01")
    val down by icon("down", "M5.5 8L10 12.5L14.5 8")
    val up by icon("up", "M5.5 12L10 7.5L14.5 12")
    val left by icon("left", "M12 5.5L7.5 10L12 14.5")
    val right by icon("right", "M8 5.5L12.5 10L8 14.5")
    val close by icon("close", "M5 5L15 15M15 5L5 15")
    val check by icon("check", "M4 10.5L8 14.5L16 6")
    val plus by icon("plus", "M10 4V16M4 10H16")
    val minus by icon("minus", "M4 10H16")
    val trash by icon("trash", "M3.5 5.5H16.5M7.5 5.5V3.5H12.5V5.5M5 5.5L5.8 16.5H14.2L15 5.5M8.4 8.5V13.5M11.6 8.5V13.5")
    val pencil by icon("pencil", "M4 16L4.8 12.4L13 4.2L15.8 7L7.6 15.2ZM11.2 6L14 8.8")
    val open by icon("open", "M8 4.5H4V16H15.5V12M11 3.5H16.5V9M16.5 3.5L9 11")

    val bold by icon("bold", "M6 4H10.8A3 3 0 0 1 10.8 10H6ZM6 10H11.6A3 3 0 0 1 11.6 16H6Z", width = 2f)
    val italic by icon("italic", "M9 4H14.5M5.5 16H11M12 4L8 16")
    val underline by icon("underline", "M6 3.5V9A4 4 0 0 0 14 9V3.5M5 17H15")
    val strike by icon("strike", "M14 6.2C13.5 4.6 12 3.8 10 3.8C7.6 3.8 6 5 6 6.8C6 7.6 6.3 8.2 6.9 8.7M3.5 10.2H16.5M13.2 11.8C13.9 12.3 14.2 12.8 14.2 13.5C14.2 15.2 12.5 16.3 10.1 16.3C7.8 16.3 6.2 15.3 5.7 13.6")
    val superscript by icon("superscript", "M3.5 7L11 16M11 7L3.5 16M13.7 4.6A1.6 1.6 0 0 1 16.8 5C16.8 6.2 15 7 13.7 8.4H17")
    val subscript by icon("subscript", "M3.5 4L11 13M11 4L3.5 13M13.7 13.2A1.6 1.6 0 0 1 16.8 13.6C16.8 14.8 15 15.6 13.7 17H17")
    /** The colour itself is drawn under these two, so they leave the lowest fifth free. */
    val textColor by icon("textColor", "M5.5 13L10 2.8L14.5 13M7.1 9.4H12.9")
    val highlight by icon("highlight", "M12.2 2.8L16.2 6.8L9.8 12.4L6.6 9.2ZM6.6 9.2L5 12.4L6.4 13.8L9.8 12.4M5 12.4L3.6 13.8H6.4")
    val clear by icon("clear", "M4.5 4H14.5M9.5 4L7.6 12M4.5 16H8.5M12 11.5L17 16.5M17 11.5L12 16.5")
    val painter by icon("painter", "M4 3.5H14.5V8H4ZM14.5 5.7H17V10.5H10V12.6M8.7 12.6H11.3V17H8.7Z")
    val case by icon("case", "M2.2 15L6.2 5L10.2 15M3.6 11.7H8.8M12.2 12.2A2.5 2.8 0 1 0 17.2 12.2A2.5 2.8 0 1 0 12.2 12.2M17.2 9.4V15")
    val letters by icon("letters", "M2.2 15L6.2 5L10.2 15M3.6 11.7H8.8M12.2 12.2A2.5 2.8 0 1 0 17.2 12.2A2.5 2.8 0 1 0 12.2 12.2M17.2 9.4V15", width = 1.7f)

    val bullets by icon("bullets", "M8 5H17M8 10H17M8 15H17", dots = "M4 5h.01M4 10h.01M4 15h.01")
    val numbers by icon("numbers", "M8.5 5H17M8.5 10H17M8.5 15H17M3 3.9L4.4 3V7.2M2.9 13.4A1.3 1.3 0 0 1 5.4 13.8C5.4 14.8 4 15.6 2.9 17H5.6")
    val checklist by icon("checklist", "M9 5.5H17M9 14.5H17M2.6 5.5L4.1 7L6.6 4M2.6 14.5L4.1 16L6.6 13")
    val outdent by icon("outdent", "$LINES M9.5 8.2H17M9.5 11.8H17M6 7.5L3.5 10L6 12.5")
    val indent by icon("indent", "$LINES M9.5 8.2H17M9.5 11.8H17M3.5 7.5L6 10L3.5 12.5")
    val alignStart by icon("alignStart", "M3 4.5H17M3 8.2H11.5M3 11.8H17M3 15.5H11.5")
    val alignCenter by icon("alignCenter", "M3 4.5H17M5.7 8.2H14.3M3 11.8H17M5.7 15.5H14.3")
    val alignEnd by icon("alignEnd", "M3 4.5H17M8.5 8.2H17M3 11.8H17M8.5 15.5H17")
    val justify by icon("justify", "M3 4.5H17M3 8.2H17M3 11.8H17M3 15.5H17")
    val spacing by icon("spacing", "M9.5 4.5H17M9.5 10H17M9.5 15.5H17M4.7 4V16M2.7 6L4.7 4L6.7 6M2.7 14L4.7 16L6.7 14")
    val borders by icon("borders", "M3.5 3.5H16.5V16.5H3.5ZM10 3.5V16.5M3.5 10H16.5")
    val bucket by icon("bucket", "M8.6 3L15 9.4L9.2 15.2L3 9ZM3 9.2H14.8M17 12C17.9 13.4 18.2 14 18.2 14.6A1.2 1.2 0 0 1 15.8 14.6C15.8 14 16.1 13.4 17 12Z")
    val sort by icon("sort", "M5.5 4V16M3 13.5L5.5 16L8 13.5M11 8.5L13.5 3L16 8.5M11.9 6.6H15.1M11.3 11.5H15.7L11.3 17H15.7")
    val pilcrow by icon("pilcrow", "M13.5 16.5V3.5M10.3 16.5V3.5H15.5M10.3 3.5H8A3.4 3.4 0 0 0 8 10.3H10.3")

    val table by icon("table", "$FRAME M3 8H17M3 12H17M8 8V16M12.5 8V16")
    val picture by icon("picture", "$FRAME M3.5 14L7.5 9.8L10.8 13.2L13 11.2L16.6 14.6", dots = "M13 7.4h.01")
    val camera by icon("camera", "M3 6.5H6.2L7.5 4.5H12.5L13.8 6.5H17V15.5H3ZM7.3 10.8A2.7 2.7 0 1 0 12.7 10.8A2.7 2.7 0 1 0 7.3 10.8")
    val link by icon("link", "M8.4 11.6A3 3 0 0 0 12.7 11.6L15.6 8.7A3 3 0 0 0 11.3 4.4L10.2 5.5M11.6 8.4A3 3 0 0 0 7.3 8.4L4.4 11.3A3 3 0 0 0 8.7 15.6L9.8 14.5")
    val equation by icon("equation", "M2.5 10.5H4.4L6.8 16L9.4 4H17M11.2 8L15.6 14M15.6 8L11.2 14")
    val footnote by icon("footnote", "M3 5H11M3 8.5H11M3 12H8M3 16H9M13.6 4.9L15.4 3.7V9")
    val comment by icon("comment", "M3 4H17V13.5H9.8L6.3 16.8V13.5H3Z")
    val commentAdd by icon("commentAdd", "M3 4H17V13.5H9.8L6.3 16.8V13.5H3ZM10 6.5V11M7.75 8.75H12.25")
    val pageBreak by icon("pageBreak", "M5 7V3H15V7M5 13V17H15V13M2.5 10H4.5M7.2 10H9.2M11.8 10H13.8M16.2 10H17.5")
    val code by icon("code", "M7 6L3 10L7 14M13 6L17 10L13 14M11.3 4.5L8.7 15.5")
    val divider by icon("divider", "M3 10H17M6 5.5H14M6 14.5H14")
    val contents by icon("contents", "M3 5H12.5M5.5 10H12.5M5.5 15H12.5", dots = "M16.2 5h.01M16.2 10h.01M16.2 15h.01")
    val date by icon("date", "M3 5H17V16.5H3ZM3 8.8H17M6.7 3V6.5M13.3 3V6.5", dots = "M7 12.6h.01M10 12.6h.01")
    val symbol by icon("symbol", "M4 16H8V14.2C6 13 5 11.3 5 9.2A5 5 0 0 1 15 9.2C15 11.3 14 13 12 14.2V16H16")
    val header by icon("header", "$SHEET M4.5 7.2H15.5M7 5.1H13")
    val footer by icon("footer", "$SHEET M4.5 12.8H15.5M7 14.9H13")
    val pageNumber by icon("pageNumber", "$SHEET M8.8 7.2L8 12.8M12 7.2L11.2 12.8M7.2 9H13M7 11H12.8")

    val pageSize by icon("pageSize", "M5 3H11.8L15.5 6.7V17H5ZM11.8 3V6.7H15.5")
    val orientation by icon("orientation", "M3 3.5H10V12.5H3ZM12.5 8.5H17V16.5H6V15")
    val margins by icon("margins", "M4 3H16V17H4ZM7 5.5V7.5M7 9.5V11M7 13V14.8M13 5.5V7.5M13 9.5V11M13 13V14.8")
    val find by icon("find", "M3.6 8.8A5.2 5.2 0 1 0 14 8.8A5.2 5.2 0 1 0 3.6 8.8M12.6 12.6L16.8 16.8")
    val replace by icon("replace", "M4 7H15.5L12.8 4.3M16 13H4.5L7.2 15.7")
    val outline by icon("outline", "$FRAME M8 4V16M5 7.2H5.9M5 10H5.9M5 12.8H5.9")
    val focus by icon("focus", "M3.5 7V3.5H7M13 3.5H16.5V7M16.5 13V16.5H13M7 16.5H3.5V13")
    val unfocus by icon("unfocus", "M7 3.5V7H3.5M16.5 7H13V3.5M13 16.5V13H16.5M3.5 13H7V16.5")
    val count by icon("count", "M3 5H17M3 9H17M3 13H8.5M12 11.5L11.2 17M15.6 11.5L14.8 17M10.6 13.2H16.8M10.2 15.4H16.4", width = 1.3f)
    val fitWidth by icon("fitWidth", "M3 4V16M17 4V16M5.5 10H14.5M7.5 8L5.5 10L7.5 12M12.5 8L14.5 10L12.5 12")

    val rowAbove by icon("rowAbove", "M3 9.5H17V16.5H3ZM10 9.5V16.5M10 2.5V7M7.8 4.7H12.2")
    val rowBelow by icon("rowBelow", "M3 3.5H17V10.5H3ZM10 3.5V10.5M10 13V17.5M7.8 15.3H12.2")
    val columnBefore by icon("columnBefore", "M9.5 3H16.5V17H9.5ZM9.5 10H16.5M2.5 10H7M4.7 7.8V12.2")
    val columnAfter by icon("columnAfter", "M3.5 3H10.5V17H3.5ZM3.5 10H10.5M13 10H17.5M15.3 7.8V12.2")
    val deleteRow by icon("deleteRow", "M11 7H2.5V13H11M13.2 8L17.2 12M17.2 8L13.2 12")
    val deleteColumn by icon("deleteColumn", "M7 11V2.5H13V11M8 13.2L12 17.2M12 13.2L8 17.2")
    val deleteTable by icon("deleteTable", "M16.5 9V3.5H3V15.5H9M3 7.7H16.5M8.5 3.5V15.5M12.3 12.3L17 17M17 12.3L12.3 17")
    val merge by icon("merge", "$FRAME M5 10H8.6M7.1 8.3L8.8 10L7.1 11.7M15 10H11.4M12.9 8.3L11.2 10L12.9 11.7")
    val split by icon("split", "$FRAME M10 4V6.4M10 8.8V11.2M10 13.6V16M8 10H5M6.4 8.6L5 10L6.4 11.4M12 10H15M13.6 8.6L15 10L13.6 11.4")
    val headerRow by icon("headerRow", "$FRAME M3 12H17M10 8V16", fill = "M3 4H17V8H3Z")
    val evenColumns by icon("evenColumns", "M3 4V16M10 4V16M17 4V16M5.2 10H7.8M12.2 10H14.8")
    val bordersOff by icon("bordersOff", "M3.5 3.5h.01M6.7 3.5h.01M10 3.5h.01M13.3 3.5h.01M16.5 3.5h.01M3.5 6.7h.01M10 6.7h.01M16.5 6.7h.01M3.5 10h.01M6.7 10h.01M10 10h.01M13.3 10h.01M16.5 10h.01M3.5 13.3h.01M10 13.3h.01M16.5 13.3h.01M3.5 16.5h.01M6.7 16.5h.01M10 16.5h.01M13.3 16.5h.01M16.5 16.5h.01", width = 1.6f)

    val wrapBlock by icon("wrapBlock", "M6 6.5H14V13.5H6ZM3 3.5H17M3 16.5H17")
    val wrapStart by icon("wrapStart", "M3 6.5H9V13.5H3ZM11.7 7H17M11.7 10H17M11.7 13H17M3 3.5H17M3 16.5H17")
    val wrapEnd by icon("wrapEnd", "M11 6.5H17V13.5H11ZM3 7H8.3M3 10H8.3M3 13H8.3M3 3.5H17M3 16.5H17")
    val crop by icon("crop", "M6 2.5V14H17.5M2.5 6H14V17.5")
    val rotateLeft by icon("rotateLeft", "M3.8 3.8V7.8H7.8M4.1 7.8A6.2 6.2 0 1 1 3.8 11.5")
    val rotateRight by icon("rotateRight", "M16.2 3.8V7.8H12.2M15.9 7.8A6.2 6.2 0 1 0 16.2 11.5")
    val frame by icon("frame", "M4 4H16V16H4Z", width = 2f)
    val corners by icon("corners", "M4 16V10A6 6 0 0 1 10 4H16")
    val altText by icon("altText", "M2.5 4.5H17.5V15.5H2.5ZM4.8 12.6L6.6 7.4L8.4 12.6M5.4 11H7.8M10.2 7.4V12.6H12.2M12.6 7.4H15.6M14.1 7.4V12.6", width = 1.25f)
    val caption by icon("caption", "M4 3.5H16V11H4ZM5.5 14H14.5M7.5 17H12.5")
    val size by icon("size", "M3.5 8V3.5H8M3.5 3.5L9 9M16.5 12V16.5H12M16.5 16.5L11 11")
    val lock by icon("lock", "M5 9H15V16.5H5ZM7 9V6.5A3 3 0 0 1 13 6.5V9")
    val unlock by icon("unlock", "M5 9H15V16.5H5ZM7 9V6.5A3 3 0 0 1 12.8 5.6")
}
