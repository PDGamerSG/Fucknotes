package com.example.fucknotes.desktop.ink

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.v2.ScrollbarAdapter
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.fucknotes.desktop.Glyph
import com.example.fucknotes.desktop.LocalColors
import com.example.fucknotes.desktop.ReaderAssets
import com.example.fucknotes.desktop.ReaderZoom
import com.example.fucknotes.desktop.ReadingEmpty
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.DropTargetDropEvent
import kotlin.math.roundToInt

/**
 * A notebook or a canvas, to read and to write in. Like the reader it stands in for, it leaves
 * pinches on the trackpad to its caller, which turns them into changes of [zoom].
 */
@Composable
internal fun InkEditor(session: InkSession, assets: ReaderAssets, zoom: ReaderZoom, night: Boolean, modifier: Modifier = Modifier) {
    InkEditor(session, assets, zoom, night, modifier, ToolSettings.shared, remember { InkClipboard() }) {}
}

@Composable
internal fun InkEditor(
    session: InkSession, assets: ReaderAssets, zoom: ReaderZoom, night: Boolean, modifier: Modifier,
    settings: ToolSettings, clipboard: InkClipboard, onReady: (InkDesk) -> Unit,
) {
    val scope = rememberCoroutineScope()
    key(session) {
        val opened by produceState<Opened?>(null) {
            val note = session.note.value
            value = withContext(Dispatchers.Default) {
                val drawing = DrawingText.parse(note.drawingJson)
                Opened(if (drawing == null) null else InkDesk(InkController(session, note, drawing, settings, zoom), session, scope, clipboard))
            }
        }
        when (val now = opened) {
            null -> ReadingEmpty("Opening note…", "", Glyph.NOTE, modifier.fillMaxSize())
            // Writing over ink this version cannot read would lose it.
            else -> if (now.desk == null) ReadingEmpty("This note needs a newer version of the app", "Its ink cannot be read here. Nothing in it was changed.",
                Glyph.NOTE, modifier.fillMaxSize())
            else {
                Saving(now.desk, session)
                remember(now) { InkPlaces.back(session.note.value.uid, now.desk.ink.camera); onReady(now.desk) }
                Editor(now.desk, assets, night, modifier)
            }
        }
    }
}

private class Opened(val desk: InkDesk?)

/** Keeps the note up to date with the page, and the page with the note. */
@Composable
private fun Saving(desk: InkDesk, session: InkSession) {
    val ink = desk.ink
    LaunchedEffect(ink) { session.note.collect { ink.adopt(session.note.value) } }
    LaunchedEffect(ink) {
        var since = 0L
        snapshotFlow { ink.keeper.state }.collectLatest { state ->
            if (!ink.keeper.unsaved) { since = 0; return@collectLatest }
            // A pause in the writing is the time to save, but it is not waited for forever.
            val now = System.nanoTime() / 1_000_000
            if (since == 0L) since = now
            delay((since + 2_000 - now).coerceIn(0, 250))
            val save = withContext(Dispatchers.Default) { ink.keeper.prepare(state) }
            since = 0
            ink.keeper.commit(save)
        }
    }
    LaunchedEffect(ink) {
        snapshotFlow { ink.settings.choice }.collectLatest { choice ->
            delay(500)
            withContext(Dispatchers.IO) { ink.settings.save(choice) }
        }
    }
    DisposableEffect(ink) {
        onDispose {
            ink.release(null)
            if (ink.keeper.unsaved) ink.keeper.commit(ink.keeper.prepare(ink.state))
            ink.settings.save(ink.choice)
            InkPlaces.leave(session.note.value.uid, ink.camera)
        }
    }
}

/** Where each note was left, for as long as the app runs. */
private object InkPlaces {
    private val places = object : LinkedHashMap<String, Offset>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Offset>) = size > 200
    }
    fun leave(uid: String, camera: InkCamera) { if (camera.viewport != IntSize.Zero) places[uid] = camera.origin }
    fun back(uid: String, camera: InkCamera) { places[uid]?.let(camera::moveTo) }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Editor(desk: InkDesk, assets: ReaderAssets, night: Boolean, modifier: Modifier) {
    val ink = desk.ink
    val c = LocalColors.current
    val density = LocalDensity.current
    val focus = remember { FocusRequester() }
    val left = remember { floatArrayOf(0f, 0f) }
    BoxWithConstraints(modifier.fillMaxSize().background(c.desk).clipToBounds()
        .onGloballyPositioned { it.boundsInRoot().let { box -> left[0] = box.left; left[1] = box.top } }
        // Space moves the page even over a button that would take it for a click.
        .onPreviewKeyEvent { if (it.key == Key.Spacebar) desk.key(it) else false }
        .onKeyEvent(desk::key)
        .focusRequester(focus).focusable()
        .pointerInput(desk) {
            awaitPointerEventScope {
                while (true) if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press && desk.panel != InkPanel.GO_TO) focus.requestFocus()
            }
        }
        .dropTarget(desk) { Offset(left[0], left[1]) }) {
        val size = with(density) { IntSize(maxWidth.roundToPx(), maxHeight.roundToPx()) }
        // Before anything is laid out by it, so that the first picture is already the right one.
        ink.camera.resize(size, density.density)
        ink.camera.topRoom = 62 * density.density
        desk.barRoom = maxWidth.value - 20
        Pictures(desk, assets)
        val cursor by remember(ink) { derivedStateOf { ink.cursor() } }
        InkCanvas(desk, night, Modifier.fillMaxSize().pointerHoverIcon(cursor).inkPointer(ink) {
            desk.close()
            focus.requestFocus()
        })
        if (ink.state.notebook) Scrollbars(ink)
        SelectionBar(desk, night, Modifier.fillMaxSize())
        Bars(desk, night, left)
        Footer(desk, Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp))
        AnimatedVisibility(desk.panel == InkPanel.PAGES && ink.state.notebook, enter = fadeIn(tween(140)), exit = fadeOut(tween(110))) {
            PagesOverview(desk, night)
        }
    }
}

/** Has the pictures in sight, and one screen around them, read from disk. */
@Composable
private fun Pictures(desk: InkDesk, assets: ReaderAssets) {
    val ink = desk.ink
    val everything = desk.panel == InkPanel.PAGES
    val wanted by remember(ink, everything) {
        derivedStateOf {
            val near = ink.camera.view.let { it.inflate(it.height) }
            ink.state.pictures.filter { everything || PictureGeometry.rectOf(it, ink.state.sheet).overlaps(near) }.distinctBy { it.sha256 }
                .map { it.copy(createdAt = 0, pageIndex = null, x = 0f, y = 0f, width = 0f, height = 0f) }
        }
    }
    desk.stored = assets.images(wanted)
    desk.awaited = assets.awaited()
}

@Composable
private fun BoxWithConstraintsScope.Bars(desk: InkDesk, night: Boolean, left: FloatArray) {
    val ink = desk.ink
    val plan = BarPlan.fit(maxWidth.value - 20, ink.state.notebook, ink.choice)
    InkBar(desk, plan, night, Modifier.align(Alignment.TopCenter).padding(top = 10.dp))
    val panel = desk.panel ?: return
    if (panel == InkPanel.PAGES || panel == InkPanel.GO_TO) return
    val room = maxHeight - 78.dp
    Layout(content = {
        // Grows out of the button that opened it.
        key(panel) {
            var here by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { here = true }
            AnimatedVisibility(here, enter = fadeIn(tween(120)) + scaleIn(tween(140), 0.96f, TransformOrigin(0.5f, 0f))) {
                InkPanelContent(desk, panel, night, room)
            }
        }
    }) { measurables, constraints ->
        val content = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            val edge = 10.dp.roundToPx()
            for (one in content) {
                val x = (desk.anchor - left[0] - one.width / 2).roundToInt().coerceIn(edge, maxOf(edge, constraints.maxWidth - one.width - edge))
                one.place(IntOffset(x, 66.dp.roundToPx()))
            }
        }
    }
}

/** The page number, or a word about what just happened. */
@Composable
private fun Footer(desk: InkDesk, modifier: Modifier) {
    val ink = desk.ink
    val c = LocalColors.current
    val notice = ink.notice
    if (notice != null) {
        LaunchedEffect(notice) { delay(4_000); if (ink.notice == notice) ink.notice = null }
        Text(notice, modifier.floating(CircleShape, 6.dp).padding(horizontal = 15.dp, vertical = 8.dp), color = c.text, style = MaterialTheme.typography.bodyMedium)
        return
    }
    if (!ink.state.notebook) return
    val page by remember(ink) { derivedStateOf { ink.camera.page + 1 } }
    val count = ink.state.pageCount
    Row(modifier.floating(CircleShape, 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (desk.panel == InkPanel.GO_TO) GoTo(desk, page, count)
        else Tip("Go to page") {
            Text("$page / $count", Modifier.button("Page $page of $count, go to page") { desk.toggle(InkPanel.GO_TO) }.padding(horizontal = 14.dp, vertical = 6.dp),
                color = c.muted, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun GoTo(desk: InkDesk, page: Int, count: Int) {
    val c = LocalColors.current
    var typed by remember { mutableStateOf(TextFieldValue("$page", TextRange(0, 9))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val style = MaterialTheme.typography.bodySmall
    Row(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
        Text("Page ", color = c.muted, style = style)
        BasicTextField(typed, { next -> if (next.text.length <= 3 && next.text.all(Char::isDigit)) typed = next },
            Modifier.width(30.dp).focusRequester(focus).onPreviewKeyEvent { if (it.key == Key.Escape) { desk.close(); true } else false },
            singleLine = true, textStyle = style.copy(color = c.text, textAlign = TextAlign.Center), cursorBrush = SolidColor(c.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = {
                typed.text.toIntOrNull()?.let { desk.ink.camera.showPage(it.coerceIn(1, count) - 1) }
                desk.close()
            }))
        Text(" of $count", color = c.muted, style = style)
    }
}

@Composable
private fun BoxWithConstraintsScope.Scrollbars(ink: InkController) {
    VerticalScrollbar(remember(ink) { ink.camera.scrollbar(true) { ink.state } }, Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(4.dp))
    HorizontalScrollbar(remember(ink) { ink.camera.scrollbar(false) { ink.state } }, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(4.dp))
}

private fun InkCamera.scrollbar(upright: Boolean, state: () -> InkState) = object : ScrollbarAdapter {
    private val before get() = if (upright) topRoom.toDouble() else 0.0
    override val contentSize: Double get() = state().bounds.let { (if (upright) it.height else it.width) * scale.toDouble() } + before + if (upright) 70.0 * density else 0.0
    override val viewportSize: Double get() = (if (upright) viewport.height else viewport.width).toDouble()
    override val scrollOffset: Double get() = ((if (upright) origin.y else origin.x) * scale + before).coerceAtLeast(0.0)
    override suspend fun scrollTo(scrollOffset: Double) {
        val at = ((scrollOffset - before) / scale).toFloat()
        moveTo(if (upright) Offset(origin.x, at) else Offset(at, origin.y))
    }
}

/** Picture files and pictures from other apps can be dropped where they should go. */
@OptIn(ExperimentalComposeUiApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun Modifier.dropTarget(desk: InkDesk, corner: () -> Offset): Modifier {
    val target = remember(desk) {
        object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                val drop = event.nativeEvent as? DropTargetDropEvent ?: return false
                val density = desk.ink.camera.density
                val at = Offset(drop.location.x * density, drop.location.y * density) - corner()
                // The dragged data is only there during this call, so it is read before it is used.
                val found = runCatching { InkClipboard().read(event.awtTransferable) }.getOrNull()
                if (found !is Pasted.Pictures) { desk.ink.notice = "Only pictures can be put on a page"; return false }
                desk.insertDropped(found.files, desk.ink.camera.toPage(at))
                return true
            }
        }
    }
    return dragAndDropTarget({ event ->
        runCatching { event.awtTransferable.transferDataFlavors.any { it == DataFlavor.javaFileListFlavor || it == DataFlavor.imageFlavor } }.getOrDefault(false)
    }, target)
}
