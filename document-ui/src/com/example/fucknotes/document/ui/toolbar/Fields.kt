package com.example.fucknotes.document.ui.toolbar

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

/** A field that shows [placeholder] while empty and says [onDone] on Enter. */
@Composable
internal fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    lines: Int = 1,
    focus: FocusRequester? = null,
    onDone: ((backwards: Boolean) -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    // The caret lives here: a String alone would send it to the end whenever the value comes back changed.
    var state by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    if (state.text != value) state = TextFieldValue(value, TextRange(value.length))
    Field(state, { state = it; if (it.text != value) onChange(it.text) }, label, modifier, label, icon, lines, null, focus, onDone, trailing)
}

@Composable
internal fun Field(
    value: TextFieldValue,
    onChange: (TextFieldValue) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String = label,
    icon: ImageVector? = null,
    lines: Int = 1,
    font: FontFamily? = null,
    focus: FocusRequester? = null,
    onDone: ((backwards: Boolean) -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val skin = LocalSkin.current
    var focused by remember { mutableStateOf(false) }
    val style = skin.label.copy(color = skin.text).let { if (font != null) it.copy(fontFamily = font) else it }
    val one = if (skin.touch) 44.dp else 30.dp
    Row(
        modifier.heightIn(min = one).clip(Skin.control).background(skin.field)
            .border(if (focused) 1.5.dp else 1.dp, if (focused) skin.accent else skin.line, Skin.control)
            .padding(start = 9.dp, end = if (trailing == null) 9.dp else 2.dp),
        verticalAlignment = if (lines > 1) Alignment.Top else Alignment.CenterVertically,
    ) {
        icon?.let { Icon(it, null, Modifier.padding(end = 7.dp).size(skin.icon - 3.dp), skin.muted) }
        BasicTextField(
            value, onChange,
            Modifier.weight(1f).padding(vertical = if (lines > 1) 8.dp else 0.dp)
                .then(if (focus != null) Modifier.focusRequester(focus) else Modifier)
                .onFocusChanged { focused = it.isFocused }
                .onPreviewKeyEvent {
                    val enter = it.key == Key.Enter || it.key == Key.NumPadEnter
                    // In a field of several lines plain Enter starts a new one, and Command or Control sends.
                    if (onDone == null || !enter || lines > 1 && !(it.isCtrlPressed || it.isMetaPressed)) return@onPreviewKeyEvent false
                    if (it.type == KeyEventType.KeyDown) onDone(it.isShiftPressed)
                    true
                }
                .semantics { contentDescription = label },
            textStyle = style, singleLine = lines == 1, minLines = lines, maxLines = if (lines == 1) 1 else lines + 3,
            cursorBrush = SolidColor(skin.accent),
            keyboardOptions = KeyboardOptions(imeAction = if (lines == 1) ImeAction.Done else ImeAction.Default),
            keyboardActions = KeyboardActions(onDone = { onDone?.invoke(false) }),
            decorationBox = { inner ->
                Box(contentAlignment = if (lines > 1) Alignment.TopStart else Alignment.CenterStart) {
                    if (value.text.isEmpty()) Label(placeholder, color = skin.muted.copy(alpha = 0.8f))
                    inner()
                }
            },
        )
        trailing?.invoke()
    }
}

/** A number that can be typed, or stepped with the buttons and the arrow keys. A mixed selection shows nothing. */
@Composable
internal fun NumberField(
    value: Float?,
    onCommit: (Float) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    unit: String = "",
    step: Float = 1f,
    range: ClosedFloatingPointRange<Float> = 0f..1000f,
    width: Dp = if (LocalSkin.current.touch) 150.dp else 104.dp,
    /** Replaces plain adding, for ladders such as font sizes. */
    onStep: ((Int) -> Unit)? = null,
    /** Enter was pressed, with a new number or without one. */
    onDone: (() -> Unit)? = null,
    onFocus: ((Boolean) -> Unit)? = null,
) {
    val skin = LocalSkin.current
    val commit by rememberUpdatedState(onCommit)
    var focused by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf<TextFieldValue?>(null) }
    val ui = LocalEditorUi.current
    // What was committed since [value] was last drawn, which a step right after typing has to start from.
    val sent = remember(value) { floatArrayOf(value ?: 0f) }
    val shown = value?.let { number(it) + if (focused) "" else unit }.orEmpty()

    fun finish() {
        typed?.text?.trim()?.replace(',', '.')?.removeSuffix(unit.trim())?.trim()?.toFloatOrNull()?.takeIf { it.isFinite() }
            ?.coerceIn(range)?.let { if (value == null || abs(it - value) > 0.004f) { sent[0] = it; commit(it) } }
        typed = null
    }

    fun move(by: Int) {
        finish()
        if (onStep != null) onStep(by)
        else commit(((sent[0] / step).roundToInt() * step + by * step).coerceIn(range).also { sent[0] = it })
    }

    // A lambda, not a reference: references to a local function are equal to each other even when what they captured is not.
    val take by rememberUpdatedState { finish() }
    val taker = remember { { take() } }
    DisposableEffect(Unit) { onDispose { if (ui.takeTyped === taker) ui.takeTyped = null } }

    Row(modifier.width(width).height(if (skin.touch) 42.dp else 28.dp).clip(Skin.control).background(skin.field)
        .border(if (focused) 1.5.dp else 1.dp, if (focused) skin.accent else skin.line, Skin.control),
        verticalAlignment = Alignment.CenterVertically) {
        val button = Modifier.fillMaxHeight().width(if (skin.touch) 42.dp else 24.dp)
        Box(button.pressable("Less $label") { move(-1) }, contentAlignment = Alignment.Center) {
            Icon(Glyphs.minus, null, Modifier.size(skin.icon - 5.dp), skin.muted)
        }
        BasicTextField(
            typed ?: TextFieldValue(shown), { typed = it },
            Modifier.weight(1f)
                .onFocusChanged {
                    if (focused == it.isFocused) return@onFocusChanged
                    focused = it.isFocused
                    if (it.isFocused) ui.takeTyped = taker else if (ui.takeTyped === taker) ui.takeTyped = null
                    if (it.isFocused) typed = value?.let(::number).orEmpty().let { text -> TextFieldValue(text, TextRange(0, text.length)) }
                    else finish()
                    onFocus?.invoke(it.isFocused)
                }
                .onPreviewKeyEvent {
                    val down = it.type == KeyEventType.KeyDown
                    when (it.key) {
                        Key.Enter, Key.NumPadEnter -> { if (down) { finish(); onDone?.invoke() }; true }
                        Key.DirectionUp -> { if (down) move(1); true }
                        Key.DirectionDown -> { if (down) move(-1); true }
                        else -> false
                    }
                }
                .semantics { contentDescription = label },
            textStyle = skin.label.merge(TextStyle(color = skin.text, textAlign = TextAlign.Center)), singleLine = true,
            cursorBrush = SolidColor(skin.accent),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { finish(); onDone?.invoke() }),
        )
        Box(button.pressable("More $label") { move(1) }, contentAlignment = Alignment.Center) {
            Icon(Glyphs.plus, null, Modifier.size(skin.icon - 5.dp), skin.muted)
        }
    }
}

/** A name on the left, its control on the right. */
@Composable
internal fun Setting(name: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val skin = LocalSkin.current
    Row(modifier.fillMaxWidth().heightIn(min = skin.row + 4.dp).padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(name, Modifier.weight(1f).padding(end = 10.dp))
        content()
    }
}

/** Two decimals at most, and none that say nothing. */
internal fun number(value: Float): String {
    val hundredths = (value * 100).roundToInt()
    val sign = if (hundredths < 0) "-" else ""
    val whole = abs(hundredths) / 100
    val rest = abs(hundredths) % 100
    return sign + when {
        rest == 0 -> "$whole"
        rest % 10 == 0 -> "$whole.${rest / 10}"
        else -> "$whole.${rest.toString().padStart(2, '0')}"
    }
}
