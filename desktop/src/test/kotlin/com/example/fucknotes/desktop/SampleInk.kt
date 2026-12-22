package com.example.fucknotes.desktop

import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/** Handwriting for screenshots: strokes a person could have drawn, made from points. */
private val lettering = mapOf(
    '1' to "1,2 3,0 3,10|0,10 6,10", 'K' to "0,0 0,10|6,0 0,6 6,10",
    'A' to "0,10 3,0 6,10|1,6 5,6", 'D' to "0,10 0,0 3,0 6,3 6,7 3,10 0,10",
    'E' to "6,0 0,0 0,10 6,10|0,5 5,5", 'F' to "6,0 0,0 0,10|0,5 5,5",
    'G' to "6,2 4,0 1,1 0,4 0,8 2,10 5,10 6,8 6,6 3,6",
    'H' to "0,0 0,10|6,0 6,10|0,5 6,5", 'I' to "0,0 6,0|3,0 3,10|0,10 6,10",
    'L' to "0,0 0,10 6,10", 'M' to "0,10 0,0 3,6 6,0 6,10",
    'N' to "0,10 0,0 6,10 6,0", 'O' to "3,0 1,1 0,3 0,8 2,10 5,10 6,7 6,2 4,0 3,0",
    'P' to "0,10 0,0 5,0 6,2 5,5 0,5", 'R' to "0,10 0,0 5,0 6,2 5,5 0,5|3,5 6,10",
    'S' to "6,1 4,0 1,1 0,3 2,5 5,6 6,8 5,10 2,10 0,9", 'T' to "0,0 6,0|3,0 3,10",
    'U' to "0,0 0,7 1,10 5,10 6,7 6,0", 'W' to "0,0 1,10 3,5 5,10 6,0",
    'Y' to "0,0 3,5 6,0|3,5 3,10", '0' to "1,0 5,0 6,2 6,8 5,10 1,10 0,8 0,2 1,0",
    '6' to "6,0 4,0 1,3 0,7 1,10 5,10 6,8 6,6 4,5 1,6",
    '9' to "6,4 4,5 1,5 0,3 1,0 5,0 6,2 6,7 4,10 1,10",
    '2' to "0,2 1,0 5,0 6,2 5,4 0,10 6,10",
)

internal fun tideStudy(top: Int): List<StoredStroke> = buildList {
    val black = 0xff171B23.toInt()
    val blue = 0xff2386DC.toInt()
    val magenta = 0xffC75AA4.toInt()
    val green = 0xff299B62.toInt()
    fun stroke(points: List<Pair<Int, Int>>, tool: String = "PEN", color: Int = black, size: Float = 2f, shape: String? = null) {
        add(StoredStroke(codedFixture(points.map { it.first }.toIntArray(), points.map { it.second + top }.toIntArray(),
            IntArray(points.size) { i -> 78 + (20 * sin(i * 0.77).let { (it + 1) / 2 }).roundToInt() }),
            tool, color, size, 0.18f, shape))
    }
    fun lettering(text: String, x: Int, y: Int, scale: Float, color: Int = black, weight: Float = 1.9f) {
        for ((index, ch) in text.withIndex()) {
            val lines = lettering[ch]?.split('|').orEmpty()
            for (line in lines) {
                val points = line.split(' ').map {
                    val (a, b) = it.split(',').map(String::toInt)
                    (x + (a * scale + index * scale * 8 + 0.13f * b).roundToInt()) to
                        (y + (b * scale + sin(index * 2.0) * 1.25).roundToInt())
                }
                stroke(points, color = color, size = weight)
            }
        }
    }
    lettering("FIELD NOTES", 62, 56, 1.05f, blue, 1.5f)
    stroke(listOf(56 to 112, 180 to 111, 304 to 114, 100 to 114, 196 to 116), "HIGHLIGHTER", 0xffFFDF43.toInt(), 31f)
    lettering("TIDE STUDY", 62, 94, 3.0f, black, 3.1f)
    lettering("WEST SHORE", 64, 152, 1.5f, black, 1.8f)
    stroke(listOf(56 to 183, 226 to 185, 399 to 181, 531 to 182), "MARKER", blue, 2.5f)

    lettering("HIGH WATER", 102, 224, 1.15f, blue, 1.6f)
    stroke(listOf(100 to 250, 100 to 398, 522 to 398), "MARKER", black, 2.8f, "POLYLINE")
    stroke(listOf(100 to 309, 522 to 309), "DASHED", magenta, 3.1f)
    stroke((0..120).map { i ->
        (106 + i * 3) to (327 - 64 * sin(i / 120.0 * 2 * PI - 0.78) - 7 * sin(i / 120.0 * 3 * PI)).roundToInt()
    }, "PEN", blue, 4.5f)
    stroke(listOf(302 to 258, 374 to 258, 374 to 284, 302 to 284, 302 to 258), "MARKER", green, 2.25f, "RECTANGLE")
    stroke(listOf(303 to 272, 284 to 272, 271 to 288, 274 to 278, 271 to 288, 282 to 285),
        "MARKER", green, 2f, "ARROW")
    lettering("PEAK", 315, 265, 1.2f, green, 1.6f)
    lettering("0600", 103, 411, 1.05f)
    lettering("0900", 284, 411, 1.05f)
    lettering("1200", 470, 411, 1.05f)
    stroke(listOf(62 to 485, 213 to 485, 210 to 490, 74 to 488), "HIGHLIGHTER", 0xff9ADD70.toInt(), 24f)
    lettering("LOW WATER", 65, 477, 1.5f, black, 1.9f)
    stroke(listOf(66 to 518, 169 to 520, 264 to 518, 365 to 521, 424 to 518), "PEN", blue, 2.3f)
}
