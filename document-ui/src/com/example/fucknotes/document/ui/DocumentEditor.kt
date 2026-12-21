package com.example.fucknotes.document.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.example.fucknotes.document.ui.panels.CommentsPanel
import com.example.fucknotes.document.ui.panels.OutlinePanel
import com.example.fucknotes.document.ui.toolbar.EditorUi
import com.example.fucknotes.document.ui.toolbar.EditorWidth
import com.example.fucknotes.document.ui.toolbar.FindBar
import com.example.fucknotes.document.ui.toolbar.Glyphs
import com.example.fucknotes.document.ui.toolbar.LocalEditorUi
import com.example.fucknotes.document.ui.toolbar.LocalSkin
import com.example.fucknotes.document.ui.toolbar.Overlay
import com.example.fucknotes.document.ui.toolbar.PhoneBar
import com.example.fucknotes.document.ui.toolbar.PhoneTop
import com.example.fucknotes.document.ui.toolbar.Ribbon
import com.example.fucknotes.document.ui.toolbar.StatusBar
import com.example.fucknotes.document.ui.toolbar.ZOOM_MAX
import com.example.fucknotes.document.ui.toolbar.ZOOM_MIN
import com.example.fucknotes.document.ui.toolbar.answer
import com.example.fucknotes.document.ui.toolbar.linkKey
import com.example.fucknotes.document.ui.toolbar.dismissMenus
import com.example.fucknotes.document.ui.toolbar.editorKeys
import com.example.fucknotes.document.ui.toolbar.pressable
import com.example.fucknotes.document.ui.toolbar.rememberSkin

/**
 * How the platform's Back button closes a menu, a panel or the search before it leaves the document.
 * Android provides `{ enabled, onBack -> BackHandler(enabled, onBack) }`; a desktop has no such button.
 */
val LocalDocumentBackHandler = staticCompositionLocalOf<@Composable (enabled: Boolean, onBack: () -> Unit) -> Unit> { { _, _ -> } }

/** Both apps run on a JVM, and Android's says so: fingers there, a pointer elsewhere. */
private val onAndroid = System.getProperty("java.vm.name") == "Dalvik"

/**
 * Toolbar, page, side panels and status bar: the whole editing screen below the app's own title bar.
 * It adapts from a phone to a wide window by its own width.
 */
@Composable
fun DocumentEditor(
    controller: DocumentController,
    host: DocumentHost,
    modifier: Modifier = Modifier,
    night: Boolean = false,
    /** The app's own buttons at the end of the toolbar: export, share. */
    trailing: @Composable RowScope.() -> Unit = {},
) {
    EditorFrame(remember(controller, host) { EditorUi(controller, host) }, onAndroid, modifier, trailing) {
        DocumentPage(controller, host, Modifier.fillMaxSize(), night)
    }
}

/** A point of paper is 1/72 inch and a dp 1/96 of a screen's, so at 100 percent the page is as large as on paper. */
private const val DP_PER_POINT = 4f / 3f

/** Everything but the page, which is a slot so that the frame can be tried without one. */
@Composable
internal fun EditorFrame(
    ui: EditorUi,
    touch: Boolean,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {},
    page: @Composable () -> Unit,
) {
    val skin = rememberSkin(touch)
    val controller = ui.controller
    LocalDocumentBackHandler.current(ui.canGoBack) { ui.back() }
    CompositionLocalProvider(LocalSkin provides skin, LocalEditorUi provides ui) {
        BoxWithConstraints(modifier.imePadding().onPreviewKeyEvent { editorKeys(ui, it) }.onKeyEvent { linkKey(ui, it) }.dismissMenus(ui)) {
            val width = when {
                maxWidth < 600.dp -> EditorWidth.PHONE
                maxWidth < 900.dp -> EditorWidth.TABLET
                else -> EditorWidth.WIDE
            }
            if (ui.width != width) SideEffect { ui.width = width; ui.popovers.clear() }
            val picture = controller.selection.image?.id
            LaunchedEffect(picture) { if (picture != null) ui.pictureChanged() }
            val request = controller.request
            LaunchedEffect(request) {
                if (request == null) return@LaunchedEffect
                controller.requestHandled()
                ui.answer(request)
            }

            var pageWidth by remember { mutableIntStateOf(0) }
            val density = LocalDensity.current
            // A little of the desk is left at both sides.
            fun fitWidth() {
                val dp = with(density) { pageWidth.toDp() } - if (width == EditorWidth.PHONE) 16.dp else 48.dp
                controller.setZoom((dp.value / (controller.document.setup.width * DP_PER_POINT)).coerceIn(ZOOM_MIN, ZOOM_MAX))
            }

            val phone = width == EditorWidth.PHONE
            Column(Modifier.fillMaxSize()) {
                if (!ui.focus) {
                    if (phone) PhoneTop(ui, trailing) else Ribbon(ui, trailing)
                }
                if (ui.find) FindBar(ui)
                Row(Modifier.weight(1f).fillMaxWidth().background(skin.bar)) {
                    if (ui.outline && width == EditorWidth.WIDE && !ui.focus) {
                        OutlinePanel(Modifier.width(236.dp))
                        Box(Modifier.width(1.dp).fillMaxHeight().background(skin.line))
                    }
                    Box(Modifier.weight(1f).fillMaxHeight().onSizeChanged { pageWidth = it.width }) {
                        page()
                        if (ui.focus) LeaveFocus(ui, Modifier.align(Alignment.TopEnd))
                    }
                    if (ui.comments && width == EditorWidth.WIDE && !ui.focus) {
                        Box(Modifier.width(1.dp).fillMaxHeight().background(skin.line))
                        CommentsPanel(Modifier.width(288.dp))
                    }
                }
                if (!ui.focus) {
                    if (!phone) StatusBar(ui, { fitWidth() }) else if (!controller.readOnly) PhoneBar(ui)
                }
            }
            if (width != EditorWidth.WIDE && !ui.focus) {
                if (ui.outline) Drawer(ui, Alignment.CenterStart) { OutlinePanel(it) }
                if (ui.comments) Drawer(ui, Alignment.CenterEnd) { CommentsPanel(it) }
            }
            Overlay(ui)
        }
    }
}

/** Where a panel would squeeze the page, it slides over it and a tap beside it puts it away. */
@Composable
private fun Drawer(ui: EditorUi, side: Alignment, panel: @Composable (Modifier) -> Unit) {
    val skin = LocalSkin.current
    Box(Modifier.fillMaxSize().background(skin.scrim).pointerInput(ui) { detectTapGestures { ui.back() } }, contentAlignment = side) {
        Box(Modifier.dropShadow(RectangleShape, Shadow(24.dp, Color.Black.copy(alpha = 0.25f))).pointerInput(ui) { detectTapGestures { } }) { panel(Modifier.widthIn(max = 320.dp).fillMaxWidth(0.84f)) }
    }
}

/** Focus mode hides every control but the one that ends it. */
@Composable
private fun LeaveFocus(ui: EditorUi, modifier: Modifier) {
    val skin = LocalSkin.current
    Box(modifier.padding(12.dp).size(if (skin.touch) 44.dp else 32.dp).pressable("Leave focus mode", tip = "Leave focus mode", shortcut = "Esc", background = skin.bar.copy(alpha = 0.7f)) {
        ui.focus = false
        ui.controller.focusPage()
    }, contentAlignment = Alignment.Center) { Icon(Glyphs.unfocus, null, Modifier.size(skin.icon), skin.muted) }
}
