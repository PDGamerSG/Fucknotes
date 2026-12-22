package com.example.fucknotes.desktop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.example.fucknotes.desktop.Glyph
import com.example.fucknotes.desktop.GlyphIcon
import com.example.fucknotes.desktop.LocalColors
import com.example.fucknotes.desktop.LocalMotion
import com.example.fucknotes.desktop.Type

internal sealed interface MenuItem {
    data class Action(
        val label: String, val glyph: Glyph? = null, val shortcut: String = "", val enabled: Boolean = true,
        val danger: Boolean = false, val checked: Boolean? = null, val run: () -> Unit,
    ) : MenuItem
    data class Sub(val label: String, val glyph: Glyph? = null, val enabled: Boolean = true, val items: List<MenuItem>) : MenuItem
    data class Header(val label: String) : MenuItem
    /** A row of colours. */
    data class Swatches(val colors: List<Triple<Int, String, Boolean>>, val pick: (Int) -> Unit) : MenuItem
    data object Line : MenuItem
}

/** Opens under what it is placed in, or at the pointer when [at] is given. */
@Composable
internal fun Menu(open: Boolean, onClose: () -> Unit, items: List<MenuItem>, at: Offset? = null, alignEnd: Boolean = false) {
    if (!open) return
    val place = remember(at, alignEnd) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                val point = at?.round()?.let { anchorBounds.topLeft + it }
                    ?: IntOffset(if (alignEnd) anchorBounds.right - popupContentSize.width else anchorBounds.left, anchorBounds.bottom + 4)
                val below = point.y + popupContentSize.height <= windowSize.height - EDGE
                val y = if (below) point.y else if (at != null) point.y - popupContentSize.height else anchorBounds.top - popupContentSize.height - 4
                return IntOffset(point.x.coerceIn(EDGE, (windowSize.width - popupContentSize.width - EDGE).coerceAtLeast(EDGE)),
                    y.coerceIn(EDGE, (windowSize.height - popupContentSize.height - EDGE).coerceAtLeast(EDGE)))
            }
        }
    }
    Popup(place, onDismissRequest = onClose, properties = PopupProperties(focusable = true)) {
        MenuCard(items, onClose, focus = true, origin = if (alignEnd) TransformOrigin(1f, 0f) else TransformOrigin(0f, 0f))
    }
}

private const val EDGE = 8

@Composable
private fun MenuCard(items: List<MenuItem>, close: () -> Unit, focus: Boolean, origin: TransformOrigin, back: (() -> Unit)? = null) {
    val c = LocalColors.current
    val motion = LocalMotion.current
    val shown = remember { Animatable(if (motion.still) 1f else 0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, motion.quick()) }
    val requester = remember { FocusRequester() }
    if (focus) LaunchedEffect(Unit) { requester.requestFocus() }
    var active by remember { mutableStateOf(-1) }
    var sub by remember { mutableStateOf(-1) }
    // A submenu the pointer opened must let the pointer go back to this one; one the keys opened takes the keys.
    var keys by remember { mutableStateOf(false) }
    val choices = items.indices.filter { i -> items[i].let { (it is MenuItem.Action && it.enabled) || (it is MenuItem.Sub && it.enabled) } }

    fun choose(item: MenuItem?) = when (item) {
        is MenuItem.Action -> { close(); item.run() }
        is MenuItem.Sub -> { keys = true; sub = active }
        else -> Unit
    }
    Column(
        Modifier.graphicsLayer {
            alpha = shown.value
            val size = 0.96f + 0.04f * shown.value
            scaleX = size; scaleY = size
            transformOrigin = origin
        }.padding(2.dp).shadow(16.dp, MenuShape, ambientColor = c.shadow, spotColor = c.shadow).background(c.chrome, MenuShape)
            .border(1.dp, if (c.dark) Color.White.copy(alpha = 0.09f) else c.line, MenuShape)
            .width(IntrinsicSize.Max).widthIn(min = 190.dp, max = 340.dp).heightIn(max = 560.dp)
            .focusRequester(requester).focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || sub >= 0) return@onPreviewKeyEvent false
                val now = choices.indexOf(active)
                when (event.key) {
                    Key.DirectionDown -> { active = choices.getOrElse(now + 1) { choices.firstOrNull() ?: -1 }; true }
                    Key.DirectionUp -> { active = choices.getOrElse(now - 1) { choices.lastOrNull() ?: -1 }; true }
                    Key.DirectionRight -> { if (items.getOrNull(active) is MenuItem.Sub) choose(items[active]); true }
                    Key.DirectionLeft -> { back?.invoke(); true }
                    Key.Enter, Key.NumPadEnter, Key.Spacebar -> { choose(items.getOrNull(active)); true }
                    Key.Escape -> { close(); true }
                    else -> false
                }
            }
            .verticalScroll(rememberScrollState()).padding(5.dp),
    ) {
        for ((i, item) in items.withIndex()) when (item) {
            MenuItem.Line -> Box(Modifier.padding(horizontal = 7.dp, vertical = 5.dp)) { Divider() }
            is MenuItem.Header -> Text(item.label, Modifier.padding(start = 9.dp, top = 6.dp, bottom = 3.dp), style = Type.label, color = c.faint)
            is MenuItem.Swatches -> Row(Modifier.padding(horizontal = 5.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                for ((argb, name, selected) in item.colors) Swatch(Color(argb), name, selected, none = argb == 0, size = 20.dp) { close(); item.pick(argb) }
            }
            is MenuItem.Action -> MenuRow(item.label, item.glyph, item.enabled, i == active, item.danger, onHover = { active = i; sub = -1 },
                end = {
                    if (item.checked == true) GlyphIcon(Glyph.CHECK, c.accent, size = 15.dp)
                    else if (item.shortcut.isNotEmpty()) Text(item.shortcut, style = Type.small, color = c.faint)
                }) { active = i; choose(item) }
            is MenuItem.Sub -> Box {
                MenuRow(item.label, item.glyph, item.enabled, i == active, onHover = { if (sub != i) { active = i; keys = false; sub = i } },
                    end = { GlyphIcon(Glyph.RIGHT, c.faint, size = 13.dp) }) { active = i; keys = false; sub = i }
                if (sub == i) Popup(BesidePosition, onDismissRequest = { sub = -1 }, properties = PopupProperties(focusable = keys)) {
                    MenuCard(item.items, close, focus = keys, origin = TransformOrigin(0f, 0f)) { sub = -1 }
                }
            }
        }
    }
}

private val MenuShape = RoundedCornerShape(9.dp)

private object BesidePosition : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val right = anchorBounds.right + 2
        val x = if (right + popupContentSize.width <= windowSize.width - EDGE) right else anchorBounds.left - popupContentSize.width - 2
        return IntOffset(x.coerceAtLeast(EDGE), (anchorBounds.top - 7).coerceIn(EDGE, (windowSize.height - popupContentSize.height - EDGE).coerceAtLeast(EDGE)))
    }
}

@Composable
private fun MenuRow(
    label: String, glyph: Glyph?, enabled: Boolean, active: Boolean, danger: Boolean = false, onHover: () -> Unit,
    end: @Composable () -> Unit, onClick: () -> Unit,
) {
    val c = LocalColors.current
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    LaunchedEffect(hovered) { if (hovered && enabled) onHover() }
    val ink = if (danger) c.danger else c.text
    Row(
        Modifier.fillMaxWidth().height(28.dp).hoverable(source).alpha(if (enabled) 1f else 0.4f)
            .pressable(RoundedCornerShape(5.dp), enabled, selected = active && enabled, onClick = onClick)
            .semantics { contentDescription = label }.padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        if (glyph != null) GlyphIcon(glyph, if (danger) c.danger else c.muted, size = 15.dp)
        Text(label, Modifier.weight(1f), style = Type.body, color = ink, maxLines = 1)
        Spacer(Modifier.size(width = 12.dp, height = 1.dp))
        end()
    }
}

/** Right click, wherever the content has not taken it for itself. */
internal fun Modifier.onSecondaryClick(key: Any?, onClick: (Offset) -> Unit): Modifier = pointerInput(key) {
    awaitEachGesture {
        val event = awaitPointerEvent()
        if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
            val change = event.changes.first()
            if (!change.isConsumed) { change.consume(); onClick(change.position) }
        }
    }
}
