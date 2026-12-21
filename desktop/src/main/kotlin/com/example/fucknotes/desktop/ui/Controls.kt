package com.example.fucknotes.desktop.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.defaultScrollbarStyle
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.example.fucknotes.desktop.Glyph
import com.example.fucknotes.desktop.GlyphIcon
import com.example.fucknotes.desktop.LocalColors
import com.example.fucknotes.desktop.LocalMotion
import com.example.fucknotes.desktop.Type
import com.example.fucknotes.desktop.platform

// The parts every pane is made of: one radius for controls, one for panels, one accent.

internal val ControlShape = RoundedCornerShape(7.dp)
internal val PanelShape = RoundedCornerShape(12.dp)

/** Hover, press and keyboard focus for anything that can be clicked. */
internal fun Modifier.pressable(
    shape: Shape = ControlShape, enabled: Boolean = true, selected: Boolean = false, rest: Color = Color.Transparent,
    role: Role = Role.Button, label: String? = null, onClick: () -> Unit,
): Modifier = composed {
    val c = LocalColors.current
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val keyboard = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val over = when {
        !enabled -> Color.Transparent
        pressed -> c.pressed
        hovered -> c.hover
        else -> Color.Transparent
    }
    this.clip(shape)
        .background(if (selected) c.selected else rest)
        .background(over)
        .then(if (focused && keyboard) Modifier.border(2.dp, c.accent.copy(alpha = 0.7f), shape) else Modifier)
        .clickable(source, indication = null, enabled = enabled, onClickLabel = label, role = role, onClick = onClick)
}

internal enum class Emphasis { PRIMARY, NORMAL, QUIET, DANGER }

@Composable
internal fun PushButton(
    text: String, modifier: Modifier = Modifier, emphasis: Emphasis = Emphasis.NORMAL, glyph: Glyph? = null,
    enabled: Boolean = true, onClick: () -> Unit,
) {
    val c = LocalColors.current
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val keyboard = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val fill = when (emphasis) {
        Emphasis.PRIMARY -> c.accent
        Emphasis.DANGER -> c.danger
        Emphasis.NORMAL -> c.chrome
        Emphasis.QUIET -> Color.Transparent
    }
    val ink = when (emphasis) {
        Emphasis.PRIMARY, Emphasis.DANGER -> if (c.dark) c.onAccent else Color.White
        Emphasis.NORMAL -> c.text
        Emphasis.QUIET -> c.accent
    }
    val press by animateFloatAsState(if (pressed && enabled) 0.975f else 1f, LocalMotion.current.quick())
    Row(
        modifier.scale(press).alpha(if (enabled) 1f else 0.45f).height(32.dp).clip(ControlShape).background(fill)
            .background(if (!enabled) Color.Transparent else if (pressed) c.pressed else if (hovered) c.hover else Color.Transparent)
            .then(if (emphasis == Emphasis.NORMAL) Modifier.border(1.dp, c.line, ControlShape) else Modifier)
            .then(if (focused && keyboard) Modifier.border(2.dp, if (emphasis == Emphasis.PRIMARY) c.text else c.accent, ControlShape) else Modifier)
            .clickable(source, null, enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (glyph != null) GlyphIcon(glyph, ink, size = 16.dp)
        Text(text, style = Type.medium, color = ink, maxLines = 1)
    }
}

/** An icon that says what it does when the pointer rests on it. */
@Composable
internal fun IconButton(
    glyph: Glyph, label: String, modifier: Modifier = Modifier, shortcut: String = "", enabled: Boolean = true,
    selected: Boolean = false, tint: Color? = null, size: Dp = 28.dp, icon: Dp = 17.dp, onClick: () -> Unit,
) {
    val c = LocalColors.current
    Hint(label, shortcut, modifier) {
        Box(
            Modifier.size(size).alpha(if (enabled) 1f else 0.4f).pressable(enabled = enabled, selected = selected, onClick = onClick)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) { GlyphIcon(glyph, tint ?: if (selected) c.accent else c.muted, size = icon) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Hint(label: String, shortcut: String = "", modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val c = LocalColors.current
    TooltipArea(
        tooltip = {
            Row(
                Modifier.shadow(6.dp, ControlShape, ambientColor = c.shadow, spotColor = c.shadow)
                    .background(if (c.dark) Color(0xff3A3A45) else Color(0xff2B2938), ControlShape).padding(horizontal = 9.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(label, style = Type.small, color = Color.White)
                if (shortcut.isNotEmpty()) Text(shortcut, style = Type.small, color = Color.White.copy(alpha = 0.6f))
            }
        },
        modifier = modifier, delayMillis = 550,
        tooltipPlacement = TooltipPlacement.ComponentRect(Alignment.BottomCenter, Alignment.BottomCenter, DpOffset(0.dp, 6.dp)),
        content = content,
    )
}

/** Without a named action, a field swallows the Enter key and tells nobody. */
internal val EnterActs = KeyboardOptions(imeAction = ImeAction.Done)

@Composable
internal fun TextInput(
    state: TextFieldState, placeholder: String, modifier: Modifier = Modifier, glyph: Glyph? = null, style: TextStyle = Type.body,
    height: Dp = 30.dp, enabled: Boolean = true, inputTransformation: InputTransformation? = null,
    onEnter: (() -> Unit)? = null, trailing: @Composable RowScope.() -> Unit = {},
) {
    val c = LocalColors.current
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val edge by animateColorAsState(if (focused) c.accent else c.line, LocalMotion.current.quick())
    BasicTextField(
        state, modifier.semantics { contentDescription = placeholder }, enabled = enabled, inputTransformation = inputTransformation,
        textStyle = style.copy(color = c.text), lineLimits = TextFieldLineLimits.SingleLine, interactionSource = source,
        cursorBrush = SolidColor(c.accent), keyboardOptions = EnterActs, onKeyboardAction = onEnter?.let { enter -> KeyboardActionHandler { enter() } },
        decorator = { field ->
            Row(
                Modifier.fillMaxWidth().height(height).background(if (c.dark) c.rail else c.chrome, ControlShape)
                    .border(if (focused) 1.5.dp else 1.dp, edge, ControlShape).padding(horizontal = 9.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                if (glyph != null) GlyphIcon(glyph, c.faint, size = 15.dp)
                Box(Modifier.weight(1f)) {
                    if (state.text.isEmpty()) Text(placeholder, style = style, color = c.faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    field()
                }
                trailing()
            }
        },
    )
}

@Composable
internal fun <T> Segmented(options: List<Pair<T, String>>, selected: T, modifier: Modifier = Modifier, onPick: (T) -> Unit) {
    val c = LocalColors.current
    Row(modifier.height(30.dp).background(c.pressed, ControlShape).padding(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for ((value, label) in options) {
            val on = value == selected
            val shape = RoundedCornerShape(5.dp)
            Box(
                Modifier.fillMaxHeight()
                    .then(if (on) Modifier.shadow(1.dp, shape, ambientColor = c.shadow, spotColor = c.shadow) else Modifier)
                    .pressable(shape, rest = if (on) (if (c.dark) Color(0xff44444F) else c.chrome) else Color.Transparent, role = Role.RadioButton) { onPick(value) }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label, style = Type.medium, color = if (on) c.text else c.muted, maxLines = 1) }
        }
    }
}

@Composable
internal fun Switch(on: Boolean, label: String, onChange: (Boolean) -> Unit) {
    val c = LocalColors.current
    val move = LocalMotion.current
    val at by animateDpAsState(if (on) 16.dp else 0.dp, move.quick())
    val track by animateColorAsState(if (on) c.accent else c.faint.copy(alpha = 0.45f), move.quick())
    Box(
        Modifier.size(width = 36.dp, height = 20.dp).pressable(CircleShape, rest = track, role = Role.Switch) { onChange(!on) }
            .semantics { contentDescription = label },
    ) { Spacer(Modifier.padding(2.dp).offset(x = at).size(16.dp).background(Color.White, CircleShape)) }
}

/** A colour to pick. [none] draws the crossed-out swatch for "no colour". */
@Composable
internal fun Swatch(color: Color, label: String, selected: Boolean, none: Boolean = false, size: Dp = 24.dp, onClick: () -> Unit) {
    val c = LocalColors.current
    Hint(label) {
        Box(
            Modifier.size(size + 6.dp).pressable(CircleShape, role = Role.RadioButton, onClick = onClick).semantics { contentDescription = label }
                .then(if (selected) Modifier.border(2.dp, c.accent, CircleShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(size - 2.dp).background(if (none) c.chrome else color, CircleShape).border(1.dp, c.text.copy(alpha = 0.16f), CircleShape),
                contentAlignment = Alignment.Center) { if (none) GlyphIcon(Glyph.CLOSE, c.faint, size = 12.dp) }
        }
    }
}

@Composable
internal fun Empty(title: String, message: String, glyph: Glyph, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    val c = LocalColors.current
    Box(modifier.padding(24.dp), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GlyphIcon(glyph, c.faint, size = 30.dp)
            Spacer(Modifier.height(4.dp))
            Text(title, style = Type.heading, color = c.text)
            if (message.isNotBlank()) Text(message, Modifier.padding(horizontal = 12.dp), style = Type.body, color = c.muted,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            if (action != null) { Spacer(Modifier.heightIn(min = 8.dp)); action() }
        }
    }
}

@Composable
internal fun Divider(modifier: Modifier = Modifier) = Spacer(modifier.fillMaxWidth().height(1.dp).background(LocalColors.current.line))

@Composable
internal fun quietScrollbar() = LocalColors.current.let { c ->
    defaultScrollbarStyle().copy(
        thickness = 7.dp, shape = CircleShape, minimalHeight = 28.dp,
        unhoverColor = c.text.copy(alpha = 0.16f), hoverColor = c.text.copy(alpha = 0.38f), hoverDurationMillis = 150,
    )
}

/** "Command" on a Mac, "Ctrl" elsewhere, as menus write it. */
internal val isMac = platform == "macos"
