package com.example.fucknotes.document.ui.toolbar

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.max
import kotlin.math.roundToInt

private val EaseOut = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

/**
 * Closes a menu when a press lands outside it, and lets the press through to what it hit.
 *
 * Menus are drawn inside the editor, not in windows of their own: on Android a window that takes the
 * focus closes the keyboard, and one that does not cannot be typed in.
 */
internal fun Modifier.dismissMenus(ui: EditorUi): Modifier {
    var origin = Offset.Zero
    return onGloballyPositioned { origin = it.positionInWindow() }.pointerInput(ui) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type != PointerEventType.Press || ui.popovers.isEmpty()) continue
                val at = event.changes.first().position + origin
                val open = ui.popovers.size
                while (true) {
                    val top = ui.popovers.lastOrNull() ?: break
                    // The control a menu hangs from closes it by its own click.
                    if (top.anchor == null || top.bounds.contains(at) || top.anchorBounds()?.contains(at) == true) break
                    ui.popovers.removeAt(ui.popovers.lastIndex)
                }
                if (open > 0 && ui.popovers.isEmpty()) ui.controller.focusPage()
            }
        }
    }
}

/** Menus, dialogs, sheets and tooltips, above everything else in the editor. */
@Composable
internal fun Overlay(ui: EditorUi) {
    val skin = LocalSkin.current
    var origin by remember { mutableStateOf(Offset.Zero) }
    val keyboard = LocalSoftwareKeyboardController.current
    val sheet = ui.width == EditorWidth.PHONE && ui.popovers.isNotEmpty()
    // A sheet takes the keyboard's place, so the page keeps the room it had.
    LaunchedEffect(sheet) { if (sheet && skin.touch) keyboard?.hide() }
    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }) {
        if (ui.width == EditorWidth.PHONE) ui.popovers.lastOrNull()?.let { Sheet(ui, it) }
        else for (popover in ui.popovers) key(popover) {
            if (popover.anchor == null) Dialog(ui, popover) else Menu(popover, origin)
        }
        ui.tip?.let { TipLabel(ui, it, origin) }
    }
}

@Composable
private fun Menu(popover: Popover, origin: Offset) {
    val skin = LocalSkin.current
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(130, easing = EaseOut)) }
    var above by remember { mutableStateOf(false) }
    Layout({
        Box(Modifier.graphicsLayer {
            alpha = shown.value
            scaleX = 0.97f + 0.03f * shown.value
            scaleY = scaleX
            transformOrigin = TransformOrigin(0.15f, if (above) 1f else 0f)
        }.onGloballyPositioned { popover.bounds = it.boundsInWindow() }.panel(skin)) {
            KeyboardReach { popover.content() }
        }
    }) { measurables, constraints ->
        val anchor = (popover.anchorBounds() ?: Rect.Zero).translate(-origin)
        val gap = 5.dp.roundToPx()
        val edge = 8.dp.roundToPx()
        val below = constraints.maxHeight - anchor.bottom.roundToInt() - gap - edge
        val over = anchor.top.roundToInt() - gap - edge
        val width = popover.width.roundToPx().coerceAtMost(constraints.maxWidth - 2 * edge)
        val placeable = measurables.single().measure(Constraints(width, width, 0, max(below, over).coerceAtLeast(0)))
        val up = placeable.height > below && over > below
        above = up
        layout(constraints.maxWidth, constraints.maxHeight) {
            val x = anchor.left.roundToInt().coerceIn(edge, max(edge, constraints.maxWidth - placeable.width - edge))
            placeable.place(x, if (up) anchor.top.roundToInt() - gap - placeable.height else anchor.bottom.roundToInt() + gap)
        }
    }
}

private fun Modifier.panel(skin: Skin) = this
    .dropShadow(Skin.panel, Shadow(22.dp, Color.Black.copy(alpha = if (skin.dark) 0.5f else 0.16f), offset = DpOffset(0.dp, 7.dp)))
    .clip(Skin.panel).background(skin.panel).border(1.dp, skin.line, Skin.panel)
    // A click on the bare panel is not a click on the page behind it.
    .pointerInput(Unit) { detectTapGestures { } }

/** With a keyboard, a menu opens with the focus on it: arrows walk it, Enter picks. */
@Composable
private fun KeyboardReach(content: @Composable () -> Unit) {
    val skin = LocalSkin.current
    val focus = remember { FocusRequester() }
    val manager = LocalFocusManager.current
    LaunchedEffect(Unit) { if (!skin.touch) runCatching { focus.requestFocus() } }
    Box(Modifier.onKeyEvent {
        val direction = when (it.key) {
            Key.DirectionDown -> FocusDirection.Next
            Key.DirectionUp -> FocusDirection.Previous
            else -> return@onKeyEvent false
        }
        if (it.type == KeyEventType.KeyDown) manager.moveFocus(direction)
        true
    }.then(if (skin.touch) Modifier else Modifier.focusRequester(focus).focusable())) { content() }
}

@Composable
private fun Dialog(ui: EditorUi, popover: Popover) {
    val skin = LocalSkin.current
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(160, easing = EaseOut)) }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }.background(skin.scrim)
        .pointerInput(Unit) { detectTapGestures { ui.closeTop() } }.padding(16.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.graphicsLayer { scaleX = 0.97f + 0.03f * shown.value; scaleY = scaleX }
            .widthIn(max = popover.width.coerceAtLeast(320.dp)).fillMaxWidth().panel(skin).semantics { paneTitle = popover.title }) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(popover.title, Modifier.weight(1f), skin.strong)
                IconButton(Glyphs.close, "Close", ui::closeTop)
            }
            Box(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp)) { KeyboardReach { popover.content() } }
        }
    }
}

@Composable
private fun Sheet(ui: EditorUi, popover: Popover) {
    val skin = LocalSkin.current
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(260, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))) }
    var pulled by remember { mutableFloatStateOf(0f) }
    val farEnough = with(LocalDensity.current) { 90.dp.toPx() }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        // Menus of a sheet replace one another in place; a sheet that jumped with each would be hard to follow.
        Column(Modifier.fillMaxWidth().heightIn(min = minOf(maxHeight * 0.6f, 320.dp), max = maxOf(maxHeight * 0.62f, minOf(maxHeight, 320.dp)))
            .graphicsLayer { translationY = pulled.coerceAtLeast(0f) + (1f - shown.value) * size.height }
            .dropShadow(Skin.sheet, Shadow(24.dp, Color.Black.copy(alpha = 0.2f))).clip(Skin.sheet).background(skin.panel)
            .onGloballyPositioned { popover.bounds = it.boundsInWindow() }
            .pointerInput(Unit) { detectTapGestures { } }.semantics { paneTitle = popover.title }) {
            Column(Modifier.draggable(rememberDraggableState { pulled += it }, Orientation.Vertical, onDragStopped = { speed ->
                // Where the pull is heading counts, not only how far it got.
                if (pulled + speed * 0.12f > farEnough) ui.closeAll()
                pulled = 0f
            })) {
                Box(Modifier.padding(top = 7.dp).align(Alignment.CenterHorizontally).width(34.dp).height(4.dp)
                    .clip(CircleShape).background(skin.text.copy(alpha = 0.18f)))
                Row(Modifier.fillMaxWidth().height(46.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (ui.popovers.size > 1) IconButton(Glyphs.left, "Back", ui::closeTop)
                    Label(popover.title, Modifier.weight(1f).padding(start = if (ui.popovers.size > 1) 0.dp else 14.dp), skin.strong)
                    IconButton(Glyphs.close, "Close", ui::closeAll)
                }
            }
            Box(Modifier.padding(horizontal = 8.dp).padding(bottom = 8.dp)) { key(popover) { popover.content() } }
        }
    }
}

@Composable
private fun TipLabel(ui: EditorUi, tip: Tip, origin: Offset) {
    val skin = LocalSkin.current
    if (skin.touch) LaunchedEffect(tip) { delay(1600); if (ui.tip === tip) ui.tip = null }
    Layout({
        val shape = RoundedCornerShape(6.dp)
        Row(Modifier.clip(shape).background(if (skin.dark) Color(0xFFE9E6F2) else Color(0xFF2A2738)).padding(horizontal = 8.dp, vertical = 4.dp)) {
            val ink = if (skin.dark) Color(0xFF1C1928) else Color.White
            Label(tip.text, style = skin.small, color = ink)
            tip.shortcut?.let { Label(it, Modifier.padding(start = 8.dp), skin.small, ink.copy(alpha = 0.66f)) }
        }
    }) { measurables, constraints ->
        val placeable = measurables.single().measure(Constraints(maxWidth = constraints.maxWidth))
        layout(constraints.maxWidth, constraints.maxHeight) {
            if (!tip.anchor.isAttached) return@layout
            val anchor = tip.anchor.boundsInWindow().translate(-origin)
            val edge = 6.dp.roundToPx()
            val x = (anchor.center.x - placeable.width / 2).roundToInt().coerceIn(edge, max(edge, constraints.maxWidth - placeable.width - edge))
            val under = (anchor.bottom + 7.dp.toPx()).roundToInt()
            val y = if (skin.touch || under + placeable.height > constraints.maxHeight) (anchor.top - 7.dp.toPx()).roundToInt() - placeable.height else under
            placeable.place(IntOffset(x, max(edge, y)))
        }
    }
}
