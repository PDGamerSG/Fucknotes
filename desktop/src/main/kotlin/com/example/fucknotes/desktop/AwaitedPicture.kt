package com.example.fucknotes.desktop

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.Paint
import org.jetbrains.skia.TextLine

private val face by lazy { FontMgr.default.matchFamilyStyle(if (platform == "windows") "Segoe UI" else "Helvetica Neue", FontStyle.NORMAL) ?: FontMgr.default.matchFamilyStyle(null, FontStyle.NORMAL) }

/** Stands where a picture will be, so that a page that is still coming is not taken for an empty one. */
internal fun DrawScope.awaitedPicture(rect: Rect, night: Boolean) {
    val ink = if (night) 0xFFFFFF else 0x1B1B2A
    drawRect(Color(ink or (0x0F shl 24)), rect.topLeft, rect.size)
    val size = minOf(16f, rect.width / 16f, rect.height / 5f)
    // A tall page is rarely seen whole, so it says so in its upper and in its lower half.
    for (place in if (rect.height > rect.width) listOf(0.2f, 0.7f) else listOf(0.5f)) {
        val y = rect.top + rect.height * place
        words("Not on this computer yet", size, rect.center.x, y - size * 0.2f, ink or (0xB0 shl 24))
        words("It downloads by itself when you are online", size * 0.75f, rect.center.x, y + size * 1.1f, ink or (0x80 shl 24))
    }
}

private fun DrawScope.words(text: String, size: Float, middle: Float, baseline: Float, argb: Int) {
    val line = TextLine.make(text, Font(face, size))
    Paint().use { paint ->
        paint.color = argb
        drawContext.canvas.nativeCanvas.drawTextLine(line, middle - line.width / 2, baseline, paint)
    }
}
