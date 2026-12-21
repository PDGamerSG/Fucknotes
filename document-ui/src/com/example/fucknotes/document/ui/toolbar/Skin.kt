package com.example.fucknotes.document.ui.toolbar

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Colours and sizes of everything around the page.
 *
 * The two apps name their surfaces differently, so this takes only what both themes set (the accent,
 * the surface and the two text colours) and mixes the rest from them. A control is then the same
 * material in either app and follows its accent and its night mode.
 */
@Immutable
internal class Skin(
    /** Fingers get larger targets than a mouse pointer. */
    val touch: Boolean,
    val dark: Boolean,
    val accent: Color,
    val onAccent: Color,
    val bar: Color,
    val text: Color,
    val muted: Color,
    private val body: TextStyle,
) {
    /** Menus and dialogs sit one step nearer than the bars. */
    val panel: Color = if (dark) text.copy(alpha = 0.055f).compositeOver(bar) else Color.White.copy(alpha = 0.72f).compositeOver(bar)
    val line: Color = text.copy(alpha = if (dark) 0.13f else 0.11f)
    val hover: Color = text.copy(alpha = 0.06f)
    val press: Color = text.copy(alpha = 0.11f)
    val selected: Color = accent.copy(alpha = if (dark) 0.24f else 0.13f)
    val field: Color = text.copy(alpha = if (dark) 0.08f else 0.05f)
    val scrim: Color = Color.Black.copy(alpha = if (dark) 0.5f else 0.28f)

    val target: Dp = if (touch) 48.dp else 32.dp
    /** The painted part of a control. The rest of the target is air. */
    val control: Dp = if (touch) 40.dp else 28.dp
    val icon: Dp = if (touch) 22.dp else 18.dp
    val row: Dp = if (touch) 48.dp else 30.dp

    val label: TextStyle = body.copy(fontSize = if (touch) 14.sp else 13.sp, lineHeight = if (touch) 20.sp else 18.sp, letterSpacing = 0.sp)
    val strong: TextStyle = label.copy(fontWeight = FontWeight.SemiBold)
    val small: TextStyle = body.copy(fontSize = if (touch) 12.sp else 11.5.sp, lineHeight = 16.sp, letterSpacing = 0.sp)
    val heading: TextStyle = small.copy(fontWeight = FontWeight.SemiBold)

    companion object {
        val control = RoundedCornerShape(7.dp)
        val panel = RoundedCornerShape(12.dp)
        val sheet = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
    }
}

internal val LocalSkin = staticCompositionLocalOf<Skin> { error("No editor skin") }

@Composable
internal fun rememberSkin(touch: Boolean): Skin {
    val scheme = MaterialTheme.colorScheme
    val body = MaterialTheme.typography.bodyMedium
    return remember(scheme, body, touch) {
        Skin(touch, scheme.surface.luminance() < 0.4f, scheme.primary, scheme.onPrimary, scheme.surface,
            scheme.onSurface, scheme.onSurfaceVariant, body)
    }
}

/** A document colour as it can be read on a menu: black text would vanish on a dark one. */
internal fun legible(color: Color, on: Color, fallback: Color): Color {
    val a = color.luminance() + 0.05f
    val b = on.luminance() + 0.05f
    return if (maxOf(a, b) / minOf(a, b) >= 2.6f) color else fallback
}
