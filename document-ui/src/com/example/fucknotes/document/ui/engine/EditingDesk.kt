package com.example.fucknotes.document.ui.engine

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Constraints
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.edit.length
import com.example.fucknotes.document.ui.LocalResizeCursors
import com.example.fucknotes.document.ui.SelectionInfo
import kotlin.math.roundToInt

/** Everything between the toolbar and the status bar. */
@Composable
internal fun EditingDesk(editing: Editing, modifier: Modifier, night: Boolean) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember(editing) { FocusRequester() }
    val pointer = remember(editing) { PointerWork(editing, scope) { keyboard?.show() } }
    val field = remember(editing) { TypingField(editing) }
    val shortcuts = remember(editing) { Shortcuts(editing) }
    var focused by remember { mutableStateOf(false) }

    // Paste was offered at the caret; whoever types instead does not want it.
    LaunchedEffect(editing) { snapshotFlow { editing.document }.collect { if (editing.state.selection.collapsed) pointer.bar = false } }
    LaunchedEffect(editing, editing.focusWanted) { if (editing.focusWanted > 0) runCatching { focus.requestFocus() } }

    Box(modifier.clipToBounds().background(Color(if (night) NightPage.DESK else DayPage.DESK))
        .onSizeChanged { size ->
            val shrunk = size.height < editing.view.height
            editing.view.resize(size.width, size.height, density.density)
            // A keyboard sliding up must not cover the line being written.
            if (shrunk && focused) editing.revealCaret()
        }
        .onPreviewKeyEvent { event ->
            shortcuts.handle(event, field.value.composition != null, editing.view.height / editing.view.scale * 0.9f).also { if (it) pointer.bar = false }
        }) {
        HiddenField(editing, field, focus) { focused = it; pointer.focused = it }
        Box(Modifier.fillMaxSize().pointerHoverIcon(pointerFor(pointer, editing)).pointerInput(editing) { with(pointer) { run() } }.testTag(DESK_TAG).deskSemantics(editing)) {
            Sheets(editing, pointer, night)
            Marks(editing, pointer, focused, night)
            ReadableText(editing)
        }
        Scrollbars(editing.view, night)
        FloatingTools(editing, pointer)
    }
}

internal const val DESK_TAG = "document-page"

@Composable
private fun pointerFor(pointer: PointerWork, editing: Editing): PointerIcon {
    val cursors = LocalResizeCursors.current
    val grip = pointer.hoverGrip
    if (grip != null) {
        val turned = ((editing.selectedImage?.rotation ?: 0f) / 45f).roundToInt()
        val direction = when (grip) {
            Grip.ROTATE -> return PointerIcon.Hand
            Grip.TOP, Grip.BOTTOM -> 0
            Grip.TOP_RIGHT, Grip.BOTTOM_LEFT -> 1
            Grip.LEFT, Grip.RIGHT -> 2
            else -> 3
        }
        return listOf(cursors.vertical, cursors.rising, cursors.horizontal, cursors.falling)[(direction + turned).mod(4)]
    }
    if (!pointer.overPage) return PointerIcon.Default
    return when (val target = pointer.hover) {
        is Target.Border -> if (editing.readOnly) PointerIcon.Text else cursors.horizontal
        is Target.Check, is Target.Entry -> PointerIcon.Hand
        is Target.Object -> if (target.block is ImageBlock) cursors.move else PointerIcon.Default
        is Target.Text -> if (target.over && target.look.link != null && editing.readOnly) PointerIcon.Hand else PointerIcon.Text
        null -> PointerIcon.Text
    }
}

/**
 * The field the keyboard writes to, lying under the pages. It is moved so that its cursor is where
 * the caret is, which is where the system puts the candidates of an input method.
 */
@Composable
private fun HiddenField(editing: Editing, field: TypingField, focus: FocusRequester, onFocus: (Boolean) -> Unit) {
    val density = LocalDensity.current
    LaunchedEffect(editing) { snapshotFlow { editing.state }.collect { field.follow() } }
    val value = field.value
    field.corrections
    SideEffect {
        if (field.value == value) field.shown()
        // Also at once, so that the next key finds the field already right.
        field.follow()
        field.settled()
    }
    var text by remember { mutableStateOf<TextLayoutResult?>(null) }
    val caret by remember(editing) { derivedStateOf { editing.geometry?.caret(editing.state.caret, editing.marginPage) } }
    val size = with(density) { ((caret?.let { it.bottom - it.top } ?: 14f) * editing.view.scale).coerceIn(8f, 200f).toSp() }
    BasicTextField(value, field::changed,
        Modifier.layout { measurable, _ ->
            val placed = measurable.measure(Constraints.fixedWidth(FIELD_WIDTH))
            layout(0, 0) {
                val at = caret?.let { editing.view.toScreen(it.page, it.x, it.top) } ?: Offset.Zero
                val cursor = text?.let { t -> runCatching { t.getCursorRect(field.value.selection.end.coerceAtMost(t.layoutInput.text.length)) }.getOrNull() } ?: Rect.Zero
                placed.place((at.x - cursor.left).roundToInt(), (at.y - cursor.top).roundToInt())
            }
        }.alpha(0f).focusRequester(focus).onFocusChanged { field.focus(it.isFocused); onFocus(it.isFocused) }.clearAndSetSemantics {},
        readOnly = editing.readOnly, textStyle = TextStyle(fontSize = size), onTextLayout = { text = it },
        keyboardOptions = if (editing.inCode) CODE_KEYS else WORD_KEYS)
}
private const val FIELD_WIDTH = 20_000
private val WORD_KEYS = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
/** Nothing may be put right in code. */
private val CODE_KEYS = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false)

/** The pages in sight. Each draws into a layer of its own, so scrolling moves them without drawing them again. */
@Composable
private fun Sheets(editing: Editing, pointer: PointerWork, night: Boolean) {
    val view = editing.view
    val visible by remember(editing) { derivedStateOf { view.visible } }
    val total = editing.layout?.pages?.size ?: 1
    for (index in visible) if (index < total) key(index) {
        val hidden by remember(pointer) { derivedStateOf { (pointer.dragging as? Dragging.Reshape)?.picture?.id } }
        Spacer(Modifier.layout { measurable, _ ->
            val width = view.pageWidth.roundToInt().coerceAtLeast(1)
            val height = view.pageHeight.roundToInt().coerceAtLeast(1)
            val placed = measurable.measure(Constraints.fixed(width, height))
            // Of no size to the box around it, which would centre a child larger than itself.
            layout(0, 0) { placed.placeWithLayer(view.pageLeft.roundToInt(), view.pageTop(index).roundToInt()) }
        }.drawBehind {
            // Read here, so that a change draws only what it changed.
            val shown = editing.layout
            val page = shown?.pages?.getOrNull(index)
            drawSheet(editing, shown, page, index, night, hidden)
        })
    }
}

private fun DrawScope.drawSheet(editing: Editing, layout: DocumentLayout?, page: PageLayout?, index: Int, night: Boolean, hidden: String?) {
    val scale = editing.view.scale
    val setup = editing.document.setup
    // A soft edge and a shadow of three steps cost nothing next to a blurred one.
    val edge = Color(if (night) NightPage.EDGE else DayPage.EDGE)
    if (!night) for (step in 1..3) drawRoundRect(Color.Black.copy(alpha = 0.035f), Offset(-step * density, -step * density * 0.3f), Size(size.width + step * 2 * density, size.height + step * 1.6f * density), CornerRadius(step * density))
    drawRect(edge, Offset(-density, -density) * 0.75f, Size(size.width + density * 1.5f, size.height + density * 1.5f))
    clipRect {
        withTransform({ scale(scale, scale, Offset.Zero) }) {
            with(editing.painter) {
                if (layout == null || page == null) paper(setup, night)
                else page(layout, index, PageLook(night, marks = !editing.readOnly, paleMargins = editing.area != SelectionInfo.Area.HEADER && editing.area != SelectionInfo.Area.FOOTER && !editing.readOnly,
                    paleBody = editing.area == SelectionInfo.Area.HEADER || editing.area == SelectionInfo.Area.FOOTER,
                    matches = editing.matchesByBlock, currentMatch = editing.currentMatch, hidden = hidden) { editing.pictures.get(it, scale) })
            }
        }
    }
}
