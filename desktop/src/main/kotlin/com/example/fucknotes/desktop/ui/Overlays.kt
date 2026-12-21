package com.example.fucknotes.desktop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.example.fucknotes.desktop.Glyph
import com.example.fucknotes.desktop.GlyphIcon
import com.example.fucknotes.desktop.LocalColors
import com.example.fucknotes.desktop.LocalMotion
import com.example.fucknotes.desktop.Type

/** A panel over a dimmed window. Escape and a click beside it close it, and it holds the keyboard meanwhile. */
@Composable
internal fun Modal(title: String, onClose: () -> Unit, top: Boolean = false, content: @Composable () -> Unit) {
    val c = LocalColors.current
    val motion = LocalMotion.current
    val close by rememberUpdatedState(onClose)
    val shown = remember { Animatable(if (motion.still) 1f else 0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, motion.move()) }
    Popup(Alignment.Center, onDismissRequest = onClose, properties = PopupProperties(focusable = true, dismissOnClickOutside = false, usePlatformInsets = false)) {
        Box(
            Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }.background(Color.Black.copy(alpha = if (c.dark) 0.45f else 0.22f))
                .pointerInput(Unit) { detectTapGestures { close() } }
                .onKeyEvent { if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) { onClose(); true } else false },
            contentAlignment = if (top) Alignment.TopCenter else Alignment.Center,
        ) {
            Box(
                Modifier.then(if (top) Modifier.padding(top = 96.dp) else Modifier).padding(24.dp)
                    .graphicsLayer { val size = 0.97f + 0.03f * shown.value; scaleX = size; scaleY = size }
                    .shadow(28.dp, PanelShape, ambientColor = c.shadow, spotColor = c.shadow).background(c.chrome, PanelShape)
                    .border(1.dp, if (c.dark) Color.White.copy(alpha = 0.09f) else c.line, PanelShape)
                    .pointerInput(Unit) { detectTapGestures { } }.semantics { paneTitle = title },
            ) { content() }
        }
    }
}

@Composable
internal fun DialogPanel(title: String, message: String = "", width: Dp = 400.dp, buttons: @Composable RowScope.() -> Unit, content: @Composable ColumnScope.() -> Unit = {}) {
    val c = LocalColors.current
    Column(Modifier.width(width).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, style = Type.heading, color = c.text)
            if (message.isNotEmpty()) Text(message, style = Type.body, color = c.muted)
        }
        content()
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), content = buttons)
    }
}

/** What just happened, with a way back, at the bottom of the window. */
@Composable
internal fun ToastHost(desk: Desk, modifier: Modifier = Modifier) {
    val c = LocalColors.current
    val motion = LocalMotion.current
    val busy = desk.busy
    var last by remember { mutableStateOf<Toast?>(null) }
    val toast = desk.toast
    if (toast != null) last = toast
    val shown = remember { Animatable(0f) }
    LaunchedEffect(toast != null) { shown.animateTo(if (toast != null) 1f else 0f, motion.move()); if (toast == null) last = null }
    val fill = if (c.dark) Color(0xff3A3A45) else Color(0xff2B2938)
    Column(modifier.padding(bottom = 18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (busy != null) Row(
            Modifier.shadow(10.dp, RoundedCornerShape(9.dp), ambientColor = c.shadow, spotColor = c.shadow).background(fill, RoundedCornerShape(9.dp)).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CircularProgressIndicator(Modifier.width(14.dp).then(Modifier.padding(0.dp)), color = Color.White, strokeWidth = 2.dp)
            Text(busy, style = Type.body, color = Color.White, maxLines = 1)
        }
        val now = last ?: return@Column
        Row(
            Modifier.graphicsLayer { alpha = shown.value; translationY = (1 - shown.value) * 10.dp.toPx() }.widthIn(max = 560.dp)
                .shadow(10.dp, RoundedCornerShape(9.dp), ambientColor = c.shadow, spotColor = c.shadow).background(fill, RoundedCornerShape(9.dp))
                .padding(start = 14.dp, end = 6.dp, top = 5.dp, bottom = 5.dp).semantics { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (now.problem) GlyphIcon(Glyph.ALERT, Color(0xffF0B469), size = 16.dp)
            Text(now.message, Modifier.weight(1f, fill = false).padding(vertical = 5.dp), style = Type.body, color = Color.White, maxLines = 4)
            if (now.action != null) Text(now.action, Modifier.pressable { desk.dismissToast(); now.undo?.invoke() }.padding(horizontal = 9.dp, vertical = 5.dp), style = Type.strong, color = Color(0xffB9B5FF))
            Box(Modifier.pressable { desk.dismissToast() }.padding(6.dp).semantics { contentDescription = "Dismiss" }) { GlyphIcon(Glyph.CLOSE, Color.White.copy(alpha = 0.6f), size = 13.dp) }
        }
    }
}
