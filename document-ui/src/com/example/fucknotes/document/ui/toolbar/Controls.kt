package com.example.fucknotes.document.ui.toolbar

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** Where a control is on screen, for the menu or the tooltip that hangs from it. */
internal class Place { var coordinates: LayoutCoordinates? = null }

internal fun Modifier.place(place: Place) = onGloballyPositioned { place.coordinates = it }

/**
 * The one way anything around the page reacts to a finger or a pointer: a wash on hover, a darker one
 * the moment it goes down, the accent's while it is on, a ring when the keyboard is on it.
 *
 * There is no ripple. It lags behind quick taps, and these buttons are pressed all day.
 */
@OptIn(ExperimentalFoundationApi::class)
internal fun Modifier.pressable(
    label: String?,
    selected: Boolean? = null,
    enabled: Boolean = true,
    shape: Shape = Skin.control,
    tip: String? = null,
    shortcut: String? = null,
    background: Color = Color.Transparent,
    selectedColor: Color? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier = composed {
    val skin = LocalSkin.current
    val touches = remember { MutableInteractionSource() }
    val hovered by touches.collectIsHoveredAsState()
    val pressed by touches.collectIsPressedAsState()
    val focused by touches.collectIsFocusedAsState()
    val place = remember { Place() }
    if (tip != null) TipOnHover(tip, shortcut, hovered && enabled, pressed, place)
    val ui = LocalEditorUi.current
    val long = onLongClick ?: if (tip != null && skin.touch) { { place.coordinates?.let { ui.tip = Tip(tip, null, it) }; Unit } } else null
    clip(shape)
        .background(when {
            selected == true -> selectedColor ?: skin.selected
            else -> background
        })
        .background(when {
            !enabled -> Color.Transparent
            pressed -> skin.press
            hovered -> skin.hover
            else -> Color.Transparent
        })
        .then(if (focused) Modifier.border(1.5.dp, skin.accent, shape) else Modifier)
        .place(place)
        .combinedClickable(touches, null, enabled = enabled, role = Role.Button, onLongClick = long, onClick = { ui.takeTyped?.invoke(); onClick() })
        .semantics {
            label?.let { contentDescription = it }
            selected?.let { this.selected = it }
        }
        .alpha(if (enabled) 1f else 0.38f)
}

@Composable
private fun TipOnHover(text: String, shortcut: String?, hovered: Boolean, pressed: Boolean, place: Place) {
    val ui = LocalEditorUi.current
    LaunchedEffect(hovered, pressed, text) {
        if (!hovered || pressed) {
            if (ui.tip?.anchor === place.coordinates) ui.tip = null
            return@LaunchedEffect
        }
        // Once one tip shows, its neighbours answer at once: the pointer is reading the bar now.
        delay(if (ui.tip != null) 0 else 450)
        place.coordinates?.let { ui.tip = Tip(text, shortcut, it) }
    }
}

@Composable
internal fun IconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
    enabled: Boolean = true,
    shortcut: String? = null,
    tint: Color? = null,
) {
    val skin = LocalSkin.current
    Box(modifier.size(skin.target), contentAlignment = Alignment.Center) {
        Box(Modifier.size(skin.control).pressable(label, selected, enabled, tip = label, shortcut = shortcut, onClick = onClick),
            contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(skin.icon), tint ?: if (selected == true) skin.accent else skin.text.copy(alpha = 0.82f))
        }
    }
}

@Composable
internal fun Label(text: String, modifier: Modifier = Modifier, style: TextStyle = LocalSkin.current.label,
    color: Color = LocalSkin.current.text, maxLines: Int = 1) =
    Text(text, modifier, color = color, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis)

/** The name of a part of a menu. */
@Composable
internal fun Section(text: String, modifier: Modifier = Modifier) {
    val skin = LocalSkin.current
    Label(text, modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 4.dp), skin.heading, skin.muted)
}

@Composable
internal fun Rule(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(vertical = 5.dp).height(1.dp).background(LocalSkin.current.line))
}

/** A line of a menu: a mark or an icon, the words, and what to press instead. */
@Composable
internal fun MenuRow(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    selected: Boolean? = null,
    enabled: Boolean = true,
    detail: String? = null,
    more: Boolean = false,
    danger: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
) {
    val skin = LocalSkin.current
    val ink = if (danger) (if (skin.dark) Color(0xFFFFB4AB) else Color(0xFFB3261E)) else skin.text
    Row(
        modifier.fillMaxWidth().heightIn(min = skin.row).pressable(null, selected, enabled, selectedColor = Color.Transparent, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(skin.icon), if (selected == true) skin.accent else ink.copy(alpha = 0.78f))
            Spacer(Modifier.width(10.dp))
        }
        Label(text, Modifier.weight(1f), if (selected == true) skin.strong else skin.label, ink)
        detail?.let { Label(it, Modifier.padding(start = 12.dp), skin.small, skin.muted) }
        trailing?.invoke()
        if (selected == true && !more) Icon(Glyphs.check, null, Modifier.padding(start = 8.dp).size(skin.icon - 3.dp), skin.accent)
        if (more) Icon(Glyphs.right, null, Modifier.padding(start = 6.dp).size(skin.icon - 4.dp), skin.muted)
    }
}

/** The button that finishes a form is filled; everything beside it is quiet. */
@Composable
internal fun TextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, filled: Boolean = false, enabled: Boolean = true) {
    val skin = LocalSkin.current
    Box(
        modifier.height(if (skin.touch) 44.dp else 30.dp).defaultMinSize(minWidth = 60.dp)
            .pressable(null, enabled = enabled, background = if (filled && enabled) skin.accent else skin.field, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) { Label(text, style = skin.strong, color = if (filled && enabled) skin.onAccent else skin.text) }
}

/** A few choices side by side, one of them on. */
@Composable
internal fun <T> Segmented(
    items: List<T>,
    current: T?,
    label: (T) -> String,
    onChoose: (T) -> Unit,
    modifier: Modifier = Modifier,
    icon: ((T) -> ImageVector)? = null,
    fill: Boolean = false,
) {
    val skin = LocalSkin.current
    val inner = RoundedCornerShape(6.dp)
    Row(modifier.clip(RoundedCornerShape(8.dp)).background(skin.field).padding(2.dp), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
        for (item in items) {
            val on = item == current
            Box(
                Modifier.then(if (fill) Modifier.weight(1f) else Modifier).height(if (skin.touch) 38.dp else 26.dp)
                    .pressable(label(item), on, shape = inner, tip = if (icon != null) label(item) else null,
                        selectedColor = if (skin.dark) skin.text.copy(alpha = 0.14f) else Color.White) { onChoose(item) }
                    .padding(horizontal = if (skin.touch && icon == null) 13.dp else 11.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (icon != null) Icon(icon(item), null, Modifier.size(skin.icon), if (on) skin.accent else skin.text.copy(alpha = 0.8f))
                else Label(label(item), style = if (on) skin.strong else skin.label, color = if (on) skin.text else skin.muted)
            }
        }
    }
}

@Composable
internal fun Check(text: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val skin = LocalSkin.current
    Row(modifier.fillMaxWidth().heightIn(min = skin.row).pressable(null, checked, selectedColor = Color.Transparent) { onChange(!checked) }
        .padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        val box = RoundedCornerShape(4.dp)
        Box(Modifier.size(17.dp).clip(box).background(if (checked) skin.accent else Color.Transparent)
            .border(1.2.dp, if (checked) skin.accent else skin.muted, box), contentAlignment = Alignment.Center) {
            if (checked) Icon(Glyphs.check, null, Modifier.size(13.dp), skin.onAccent)
        }
        Spacer(Modifier.width(10.dp))
        Label(text, Modifier.weight(1f))
    }
}

@Composable
internal fun VerticalRule(height: Dp, modifier: Modifier = Modifier) {
    Box(modifier.width(1.dp).height(height).background(LocalSkin.current.line))
}
