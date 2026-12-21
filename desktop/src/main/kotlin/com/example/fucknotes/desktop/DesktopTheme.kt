package com.example.fucknotes.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class DesktopColors(
    val dark: Boolean,
    val accent: Color,
    val rail: Color,
    val shelf: Color,
    val chrome: Color,
    val desk: Color,
    val line: Color,
    val text: Color,
    val muted: Color,
    val selected: Color,
)

internal val LocalColors = staticCompositionLocalOf { colors(false) }

private fun colors(dark: Boolean) = if (dark) DesktopColors(true,
    Color(0xff9D9DE8), Color(0xff1B1829), Color(0xff211D2E), Color(0xff1A1724), Color(0xff15131D),
    Color(0xff353043), Color(0xffEDEAF6), Color(0xffB6AECC), Color(0xff383251),
) else DesktopColors(false,
    Color(0xff5757CD), Color(0xffEEEDF9), Color(0xffF0F4F8), Color(0xffF8FAFD), Color(0xffE4EAF1),
    Color(0xffDBDFEB), Color(0xff29263C), Color(0xff625F78), Color(0xffE6E6F9),
)

@Composable
internal fun DesktopTheme(dark: Boolean, content: @Composable () -> Unit) {
    val c = colors(dark)
    val scheme = if (dark) darkColorScheme(
        primary = c.accent, onPrimary = Color(0xff16121F), surface = c.chrome, onSurface = c.text,
        onSurfaceVariant = c.muted, outline = c.line, background = c.shelf,
    ) else lightColorScheme(
        primary = c.accent, onPrimary = Color.White, surface = c.chrome, onSurface = c.text,
        onSurfaceVariant = c.muted, outline = c.line, background = c.shelf,
    )
    val sans = FontFamily.SansSerif
    val type = Typography(
        headlineSmall = TextStyle(fontFamily = sans, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
        titleLarge = TextStyle(fontFamily = sans, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
        titleMedium = TextStyle(fontFamily = sans, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
        bodyLarge = TextStyle(fontFamily = sans, fontSize = 15.sp, lineHeight = 22.sp),
        bodyMedium = TextStyle(fontFamily = sans, fontSize = 14.sp, lineHeight = 20.sp),
        bodySmall = TextStyle(fontFamily = sans, fontSize = 12.sp, lineHeight = 16.sp),
        labelLarge = TextStyle(fontFamily = sans, fontSize = 14.sp, fontWeight = FontWeight.Medium),
        labelSmall = TextStyle(fontFamily = sans, fontSize = 11.sp, fontWeight = FontWeight.Medium),
    )
    CompositionLocalProvider(LocalColors provides c) { MaterialTheme(colorScheme = scheme, typography = type, content = content) }
}

internal enum class Glyph { LIBRARY, FOLDER, ARCHIVE, TRASH, SEARCH, LOCK, NOTE, CHECK, ANDROID, MAC, WINDOWS, LINUX, LAPTOP, HEADPHONES, MINUS, PLUS, RIGHT, DOWN }

@Composable
internal fun GlyphIcon(glyph: Glyph, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(18.dp)) {
        scale(size.width / 20, size.height / 20, Offset.Zero) {
            val width = 1.45f
            val stroke = Stroke(width, cap = StrokeCap.Round)
            fun line(vararg xy: Int) {
                val path = Path().apply {
                    moveTo(xy[0].toFloat(), xy[1].toFloat())
                    for (i in 2 until xy.size step 2) lineTo(xy[i].toFloat(), xy[i + 1].toFloat())
                }
                drawPath(path, color, style = stroke)
            }
            fun box(x: Int, y: Int, w: Int, h: Int, r: Float = 1.5f) = drawRoundRect(
                color, Offset(x.toFloat(), y.toFloat()), Size(w.toFloat(), h.toFloat()), CornerRadius(r), style = stroke,
            )
            when (glyph) {
                Glyph.LIBRARY -> { box(2, 4, 16, 12); line(3, 8, 17, 8); line(6, 12, 9, 12) }
                Glyph.FOLDER -> line(2, 15, 2, 5, 8, 5, 10, 7, 18, 7, 18, 16, 2, 16, 2, 15)
                Glyph.ARCHIVE -> { box(2, 4, 16, 4); line(4, 8, 4, 16, 16, 16, 16, 8); line(8, 11, 12, 11) }
                Glyph.TRASH -> { line(3, 5, 17, 5); line(7, 5, 7, 3, 13, 3, 13, 5); line(5, 6, 6, 17, 14, 17, 15, 6) }
                Glyph.SEARCH -> { drawCircle(color, 5f, Offset(8f, 8f), style = stroke); line(12, 12, 17, 17) }
                Glyph.LOCK -> { box(4, 9, 12, 8); line(7, 9, 7, 5, 9, 3, 11, 3, 13, 5, 13, 9); line(10, 12, 10, 14) }
                Glyph.NOTE -> { box(4, 2, 12, 16); line(7, 7, 13, 7); line(7, 10, 13, 10); line(7, 13, 11, 13) }
                Glyph.CHECK -> line(4, 10, 8, 14, 16, 6)
                Glyph.ANDROID -> {
                    box(4, 7, 12, 8, 3f)
                    line(6, 5, 4, 3)
                    line(14, 5, 16, 3)
                    drawCircle(color, 0.8f, Offset(7f, 11f))
                    drawCircle(color, 0.8f, Offset(13f, 11f))
                }
                Glyph.MAC -> {
                    box(2, 3, 16, 11)
                    line(8, 17, 12, 17)
                    line(10, 14, 10, 17)
                }
                Glyph.WINDOWS -> { box(3, 3, 14, 14, 0f); line(10, 3, 10, 17); line(3, 10, 17, 10) }
                Glyph.LINUX -> {
                    box(2, 3, 16, 14, 2f)
                    line(6, 7, 9, 10, 6, 13)
                    line(11, 13, 14, 13)
                }
                Glyph.LAPTOP -> { box(3, 4, 14, 10); line(1, 16, 19, 16) }
                Glyph.HEADPHONES -> { line(3, 13, 3, 8, 5, 4, 10, 2, 15, 4, 17, 8, 17, 13); box(3, 10, 4, 6); box(13, 10, 4, 6) }
                Glyph.MINUS -> line(4, 10, 16, 10)
                Glyph.PLUS -> { line(4, 10, 16, 10); line(10, 4, 10, 16) }
                Glyph.RIGHT -> line(7, 4, 13, 10, 7, 16)
                Glyph.DOWN -> line(4, 7, 10, 13, 16, 7)
            }
        }
    }
}
