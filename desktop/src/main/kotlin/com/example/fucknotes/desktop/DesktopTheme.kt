package com.example.fucknotes.desktop

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.SystemFont
import androidx.compose.ui.unit.sp
import org.jetbrains.skia.FontMgr

internal data class DesktopColors(
    val dark: Boolean,
    val accent: Color,
    /** Sidebar and title bar. */
    val rail: Color,
    /** The list of notes. */
    val shelf: Color,
    /** Bars, menus, dialogs, fields. */
    val chrome: Color,
    /** What pages lie on. */
    val desk: Color,
    val line: Color,
    val text: Color,
    val muted: Color,
    val selected: Color,
    val onAccent: Color,
    /** Placeholders and quiet icons; never the only carrier of a message. */
    val faint: Color,
    val hover: Color,
    val pressed: Color,
    val danger: Color,
    val good: Color,
    val warn: Color,
    val shadow: Color,
)

internal val LocalColors = staticCompositionLocalOf { colors(false, Accent.INDIGO) }

/** The same presets, under the same names, as on Android. */
internal enum class Accent(val label: String, val light: Color, val dark: Color) {
    INDIGO("Indigo", Color(0xff5757CD), Color(0xffA3A3F0)),
    MACARON("Macaron", Color(0xffB4517A), Color(0xffEBA3BA)),
    MATCHA("Matcha", Color(0xff3F7F47), Color(0xff94CB99)),
    MORANDI("Morandi", Color(0xff7B6C58), Color(0xffCBBBA5)),
    SUNLIT("Sunlit green", Color(0xff5B7D2C), Color(0xffB3D696)),
    OCEAN("Ocean", Color(0xff2C6CA3), Color(0xff87BDEB)),
    AMBER("Amber", Color(0xffA8620D), Color(0xffF0B469)),
}

internal fun colors(dark: Boolean, accent: Accent): DesktopColors {
    val hue = if (dark) accent.dark else accent.light
    // The greys carry a trace of the accent, so the window reads as one material.
    fun tint(color: Long, by: Float = 0.02f) = lerp(Color(color), hue, by)
    return if (dark) DesktopColors(
        true, hue, rail = tint(0xff1B1B21), shelf = tint(0xff212128), chrome = tint(0xff292931), desk = tint(0xff16161B),
        line = tint(0xff35353F), text = Color(0xffECEBF2), muted = tint(0xffA6A4B4, 0.06f),
        selected = hue.copy(alpha = 0.22f).compositeOver(Color(0xff212128)), onAccent = Color(0xff15131D), faint = Color(0xff7D7A8C),
        hover = Color.White.copy(alpha = 0.055f), pressed = Color.White.copy(alpha = 0.10f), danger = Color(0xffF28B94),
        good = Color(0xff6CC394), warn = Color(0xffE3AC62), shadow = Color.Black.copy(alpha = 0.55f),
    ) else DesktopColors(
        false, hue, rail = tint(0xffF1F1F5), shelf = tint(0xffFAFAFC, 0.012f), chrome = Color.White, desk = tint(0xffE9EAF0),
        line = tint(0xffE1E1EA), text = Color(0xff1F1D2B), muted = tint(0xff66637A, 0.06f),
        selected = hue.copy(alpha = 0.13f).compositeOver(Color(0xffFAFAFC)), onAccent = Color.White, faint = Color(0xff8F8CA1),
        hover = Color(0xff1F1D2B).copy(alpha = 0.045f), pressed = Color(0xff1F1D2B).copy(alpha = 0.09f), danger = Color(0xffC23A4B),
        good = Color(0xff2F8A62), warn = Color(0xffA2691F), shadow = Color(0xff232038).copy(alpha = 0.22f),
    )
}

/** Short, and only where something moves or appears; nothing when the user asked for less motion. */
internal class Motion(private val reduced: Boolean) {
    fun <T> quick(): AnimationSpec<T> = if (reduced) snap() else tween(140, easing = EaseOut)
    fun <T> move(): AnimationSpec<T> = if (reduced) snap() else tween(200, easing = EaseOut)
    val still: Boolean get() = reduced

    private companion object {
        val EaseOut = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)
    }
}

internal val LocalMotion = staticCompositionLocalOf { Motion(reduced = false) }

/** The system's own interface font, so the window looks at home on each. */
@OptIn(ExperimentalTextApi::class)
internal val interfaceFont: FontFamily by lazy {
    val names = when (platform) {
        "macos" -> listOf(".AppleSystemUIFont", "SF Pro Text", "Helvetica Neue")
        "windows" -> listOf("Segoe UI Variable Text", "Segoe UI")
        else -> listOf("Inter", "Cantarell", "Ubuntu", "Noto Sans")
    }
    val name = names.firstOrNull { name -> FontMgr.default.matchFamily(name).use { it.count() > 0 } }
    if (name == null) FontFamily.SansSerif
    else FontFamily(listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map { SystemFont(name, it) })
}

/** Every text size of the shell. Notes have their own. */
internal object Type {
    private fun style(size: Int, line: Int, weight: FontWeight = FontWeight.Normal, tracking: Float = 0f) =
        TextStyle(fontFamily = interfaceFont, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = tracking.sp)

    val hero = style(28, 34, FontWeight.Bold, -0.5f)
    val title = style(20, 26, FontWeight.SemiBold, -0.3f)
    val heading = style(15, 20, FontWeight.SemiBold, -0.1f)
    val strong = style(13, 18, FontWeight.SemiBold)
    val body = style(13, 18)
    val medium = style(13, 18, FontWeight.Medium)
    val small = style(12, 16)
    val label = style(11, 14, FontWeight.Medium)
}

@Composable
internal fun DesktopTheme(dark: Boolean, accent: Accent = Accent.INDIGO, reducedMotion: Boolean = false, content: @Composable () -> Unit) {
    val c = remember(dark, accent) { colors(dark, accent) }
    // The document toolbar is shared with Android and takes its colours and type from Material.
    val scheme = remember(c) {
        if (dark) darkColorScheme(
            primary = c.accent, onPrimary = c.onAccent, primaryContainer = c.selected, onPrimaryContainer = c.text,
            secondary = c.accent, onSecondary = c.onAccent, secondaryContainer = c.selected, onSecondaryContainer = c.text,
            surface = c.chrome, onSurface = c.text, surfaceVariant = c.shelf, onSurfaceVariant = c.muted, surfaceTint = c.chrome,
            surfaceContainerLowest = c.rail, surfaceContainerLow = c.shelf, surfaceContainer = c.chrome, surfaceContainerHigh = c.chrome,
            surfaceContainerHighest = c.chrome, outline = c.faint, outlineVariant = c.line, background = c.shelf, onBackground = c.text, error = c.danger,
        ) else lightColorScheme(
            primary = c.accent, onPrimary = c.onAccent, primaryContainer = c.selected, onPrimaryContainer = c.text,
            secondary = c.accent, onSecondary = c.onAccent, secondaryContainer = c.selected, onSecondaryContainer = c.text,
            surface = c.chrome, onSurface = c.text, surfaceVariant = c.shelf, onSurfaceVariant = c.muted, surfaceTint = c.chrome,
            surfaceContainerLowest = c.chrome, surfaceContainerLow = c.shelf, surfaceContainer = c.chrome, surfaceContainerHigh = c.chrome,
            surfaceContainerHighest = c.rail, outline = c.faint, outlineVariant = c.line, background = c.shelf, onBackground = c.text, error = c.danger,
        )
    }
    val type = remember {
        Typography(
            headlineSmall = Type.title, titleLarge = Type.title, titleMedium = Type.heading, titleSmall = Type.strong,
            bodyLarge = Type.body, bodyMedium = Type.body, bodySmall = Type.small,
            labelLarge = Type.medium, labelMedium = Type.small, labelSmall = Type.label,
        )
    }
    CompositionLocalProvider(LocalColors provides c, LocalMotion provides remember(reducedMotion) { Motion(reducedMotion) }) {
        MaterialTheme(colorScheme = scheme, typography = type, content = content)
    }
}
