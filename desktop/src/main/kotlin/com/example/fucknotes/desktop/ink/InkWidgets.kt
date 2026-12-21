package com.example.fucknotes.desktop.ink

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.example.fucknotes.desktop.LocalColors
import com.example.fucknotes.desktop.nightInk

/** The material of every bar and panel over the page. What is under it gets no clicks. */
@Composable
internal fun Modifier.floating(shape: Shape, height: Dp = 14.dp): Modifier {
    val c = LocalColors.current
    return shadow(height, shape, ambientColor = Color.Black.copy(alpha = 0.35f), spotColor = Color.Black.copy(alpha = 0.35f))
        .background(c.chrome, shape).border(1.dp, c.line, shape).clip(shape).pointerInput(Unit) {}
}

/** What a button is called, and the key that does the same. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Tip(label: String, key: String? = null, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val c = LocalColors.current
    TooltipArea(
        tooltip = {
            Row(Modifier.shadow(6.dp, RoundedCornerShape(8.dp)).background(if (c.dark) Color(0xff3A3547) else Color(0xff29263C), RoundedCornerShape(8.dp))
                .padding(horizontal = 9.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, color = Color.White, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                if (key != null) Text(key, Modifier.padding(start = 8.dp).background(Color.White.copy(alpha = 0.16f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 5.dp), color = Color.White, style = MaterialTheme.typography.bodySmall)
            }
        },
        modifier = modifier,
        delayMillis = 450,
        tooltipPlacement = TooltipPlacement.ComponentRect(Alignment.BottomCenter, Alignment.BottomCenter, DpOffset(0.dp, 6.dp)),
        content = content,
    )
}

/** Pressed things give a little; hovered ones light up. Shared by all buttons here. */
@Composable
internal fun Modifier.button(label: String, enabled: Boolean = true, on: Boolean = false, shape: Shape = CircleShape, onClick: () -> Unit): Modifier {
    val c = LocalColors.current
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val give by animateFloatAsState(if (pressed) 0.92f else 1f, spring(dampingRatio = 0.7f, stiffness = 900f))
    val back = when {
        on -> c.selected
        !enabled -> Color.Transparent
        pressed -> c.text.copy(alpha = 0.13f)
        hovered -> c.text.copy(alpha = 0.07f)
        else -> Color.Transparent
    }
    // The page keeps the keyboard, so that its shortcuts work right after a click on the bar.
    return focusProperties { canFocus = false }.scale(give).clip(shape).background(back)
        .clickable(source, null, enabled, role = Role.Button, onClick = onClick)
        .semantics { contentDescription = label; selected = on }
}

@Composable
internal fun ToolButton(
    icon: ImageVector, label: String, key: String? = null, on: Boolean = false, enabled: Boolean = true,
    size: Dp = 38.dp, tint: Color? = null, onClick: () -> Unit,
) {
    val c = LocalColors.current
    Tip(label, key) {
        Box(Modifier.size(size).padding(2.dp).button(label, enabled, on, onClick = onClick), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(21.dp).alpha(if (enabled) 1f else 0.35f), tint = tint ?: if (on) c.accent else c.text)
        }
    }
}

/** A pen of the tray: its colour, as it writes on this page. */
@Composable
internal fun PenButton(pen: PenPreset, on: Boolean, night: Boolean, size: Dp, key: String?, onClick: () -> Unit) {
    val c = LocalColors.current
    val color = shown(pen.colorArgb, pen.tool, night)
    val label = "${pen.label}, ${points(pen.widthDp)}"
    Tip(label, key) {
        Box(Modifier.size(size).button("${pen.label}, #${"%06x".format(pen.colorArgb and 0xffffff)}, ${points(pen.widthDp)}", onClick = onClick)
            .semantics { selected = on }, contentAlignment = Alignment.Center) {
            if (on) Box(Modifier.size(size - 6.dp).border(2.dp, c.accent, CircleShape))
            Box(Modifier.size(size - 15.dp).background(color, CircleShape).border(1.dp, c.text.copy(alpha = if (c.dark) 0.34f else 0.14f), CircleShape),
                contentAlignment = Alignment.Center) {
                if (pen.tool != InkTool.PEN) Icon(kindIcon(pen.tool), null, Modifier.size((size - 15.dp) * 0.66f),
                    tint = if (color.luminance() > 0.45f) Color(0xff182332) else Color.White)
            }
        }
    }
}

internal fun kindIcon(tool: InkTool) = when (tool) {
    InkTool.HIGHLIGHTER -> InkIcons.Highlighter
    InkTool.MARKER -> InkIcons.Marker
    InkTool.DASHED -> InkIcons.Dashed
    else -> InkIcons.Pen
}

/** A colour as the page shows it: dark ink turns light on a dark page. */
internal fun shown(argb: Int, tool: InkTool, night: Boolean) =
    Color(if (night) nightInk(argb, tool == InkTool.HIGHLIGHTER) else argb)

internal fun points(width: Float) = "${"%.1f".format(width)} pt"

@Composable
internal fun Swatch(color: Color, on: Boolean, label: String, size: Dp = 28.dp, onClick: () -> Unit) {
    val c = LocalColors.current
    Box(Modifier.size(size + 6.dp).button(label, onClick = onClick).semantics { selected = on }, contentAlignment = Alignment.Center) {
        if (on) Box(Modifier.size(size + 4.dp).border(2.dp, c.accent, CircleShape))
        Box(Modifier.size(size - 4.dp).background(color, CircleShape).border(1.dp, c.text.copy(alpha = if (c.dark) 0.34f else 0.18f), CircleShape))
    }
}

/** One choice out of a few, side by side. */
@Composable
internal fun Choices(content: @Composable RowScope.() -> Unit) {
    val c = LocalColors.current
    Row(Modifier.fillMaxWidth().background(c.text.copy(alpha = 0.06f), RoundedCornerShape(10.dp)).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp), content = content)
}

@Composable
internal fun RowScope.Choice(label: String, on: Boolean, icon: ImageVector? = null, onClick: () -> Unit) {
    val c = LocalColors.current
    val shape = RoundedCornerShape(8.dp)
    Box(Modifier.weight(1f).height(if (icon == null) 28.dp else 34.dp)
        .then(if (on) Modifier.shadow(2.dp, shape).background(if (c.dark) c.line else Color.White, shape) else Modifier)
        .button(label, shape = shape, onClick = onClick).semantics { selected = on }, contentAlignment = Alignment.Center) {
        if (icon != null) Icon(icon, null, Modifier.size(20.dp), tint = if (on) c.accent else c.text)
        else Text(label, color = if (on) c.text else c.muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A slider: a thin line, filled up to a round handle. */
@Composable
internal fun Knob(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onDone: () -> Unit = {}, onChange: (Float) -> Unit) {
    val c = LocalColors.current
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    var held by remember { mutableStateOf(false) }
    val grown by animateFloatAsState(if (held) 1.15f else if (hovered) 1.06f else 1f, spring(stiffness = 900f))
    val part = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
    Canvas(Modifier.fillMaxWidth().height(30.dp).hoverable(source)
        .semantics {
            contentDescription = label
            progressBarRangeInfo = ProgressBarRangeInfo(value, range)
            setProgress { change(it.coerceIn(range)); done(); true }
        }
        .pointerInput(range) {
            fun at(x: Float) {
                val edge = 9.dp.toPx()
                change(range.start + (range.endInclusive - range.start) * ((x - edge) / (size.width - 2 * edge)).coerceIn(0f, 1f))
            }
            awaitEachGesture {
                val down = awaitFirstDown()
                held = true
                at(down.position.x)
                drag(down.id) { at(it.position.x); it.consume() }
                held = false
                done()
            }
        }) {
        val edge = 9.dp.toPx()
        val y = size.height / 2
        val x = edge + (size.width - 2 * edge) * part
        val line = 4.dp.toPx()
        drawLine(c.text.copy(alpha = 0.16f), Offset(edge, y), Offset(size.width - edge, y), line, StrokeCap.Round)
        drawLine(c.accent, Offset(edge, y), Offset(x, y), line, StrokeCap.Round)
        drawCircle(Color.Black.copy(alpha = 0.12f), 9.dp.toPx() * grown, Offset(x, y + 0.8.dp.toPx()))
        drawCircle(Color.White, 8.dp.toPx() * grown, Offset(x, y))
        drawCircle(c.accent, 8.dp.toPx() * grown, Offset(x, y), style = Stroke(2.dp.toPx()))
    }
}

/** A row with a switch at its end. */
@Composable
internal fun SwitchRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val c = LocalColors.current
    val at by animateFloatAsState(if (on) 1f else 0f, spring(stiffness = 700f))
    Row(Modifier.fillMaxWidth().height(34.dp).button(label, shape = RoundedCornerShape(8.dp)) { onChange(!on) }
        .semantics { stateDescription = if (on) "On" else "Off" }.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = c.text, style = MaterialTheme.typography.bodyMedium)
        Box(Modifier.size(34.dp, 20.dp).drawBehind {
            drawRoundRect(androidx.compose.ui.graphics.lerp(c.text.copy(alpha = 0.22f), c.accent, at),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2))
            val r = size.height / 2 - 2.dp.toPx()
            drawCircle(Color.White, r, Offset(size.height / 2 + (size.width - size.height) * at, size.height / 2))
        })
    }
}

@Composable
internal fun Label(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.padding(top = 12.dp, bottom = 6.dp), color = LocalColors.current.muted, style = MaterialTheme.typography.labelSmall)

/** A button with words in it. */
@Composable
internal fun WordButton(label: String, icon: ImageVector? = null, strong: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val c = LocalColors.current
    val shape = RoundedCornerShape(9.dp)
    val ink = if (strong) (if (c.dark) Color(0xff16121F) else Color.White) else c.text
    Row(Modifier.height(32.dp).then(if (strong) Modifier.background(c.accent, shape) else Modifier.border(BorderStroke(1.dp, c.line), shape))
        .button(label, enabled, shape = shape, onClick = onClick).alpha(if (enabled) 1f else 0.4f).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Icon(icon, null, Modifier.size(17.dp), tint = ink); Spacer(Modifier.width(6.dp)) }
        Text(label, color = ink, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

@Composable
internal fun BarRule(height: Dp = 20.dp) = Box(Modifier.width(9.dp).height(height).drawColumn(LocalColors.current.line))

private fun Modifier.drawColumn(color: Color) = drawBehind {
    drawRect(color, Offset(size.width / 2 - 0.5.dp.toPx(), 0f), Size(1.dp.toPx(), size.height))
}
