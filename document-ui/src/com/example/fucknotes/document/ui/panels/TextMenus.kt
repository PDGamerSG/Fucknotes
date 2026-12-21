package com.example.fucknotes.document.ui.panels

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.fucknotes.document.BuiltInStyles
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.Underline
import com.example.fucknotes.document.ui.DocumentCommand
import com.example.fucknotes.document.ui.TextCase
import com.example.fucknotes.document.ui.fonts.BundledFonts
import com.example.fucknotes.document.ui.toolbar.Chevron
import com.example.fucknotes.document.ui.toolbar.EditorUi
import com.example.fucknotes.document.ui.toolbar.EditorWidth
import com.example.fucknotes.document.ui.toolbar.Field
import com.example.fucknotes.document.ui.toolbar.Glyphs
import com.example.fucknotes.document.ui.toolbar.Label
import com.example.fucknotes.document.ui.toolbar.LocalEditorUi
import com.example.fucknotes.document.ui.toolbar.LocalSkin
import com.example.fucknotes.document.ui.toolbar.MenuButton
import com.example.fucknotes.document.ui.toolbar.MenuRow
import com.example.fucknotes.document.ui.toolbar.NumberField
import com.example.fucknotes.document.ui.toolbar.Place
import com.example.fucknotes.document.ui.toolbar.Popover
import com.example.fucknotes.document.ui.toolbar.Recents
import com.example.fucknotes.document.ui.toolbar.Rule
import com.example.fucknotes.document.ui.toolbar.Section
import com.example.fucknotes.document.ui.toolbar.Skin
import com.example.fucknotes.document.ui.toolbar.number
import com.example.fucknotes.document.ui.toolbar.place
import com.example.fucknotes.document.ui.toolbar.pressable

/** A field-shaped button that shows a choice and opens the list of them. */
@Composable
internal fun ChoiceButton(text: String, label: String, modifier: Modifier, onClick: () -> Unit) {
    val skin = LocalSkin.current
    Row(modifier.fillMaxWidth().height(if (skin.touch) 42.dp else 28.dp).pressable("$label: $text", background = skin.field, tip = label, onClick = onClick)
        .border(1.dp, skin.line, Skin.control).padding(start = 9.dp, end = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(text, Modifier.weight(1f))
        Chevron()
    }
}

@Composable
internal fun FontButton(modifier: Modifier) {
    val ui = LocalEditorUi.current
    MenuButton(ui, "fonts", "Font", 268.dp, { FontMenu() }, modifier) { _, toggle ->
        // The name the document says, even where a twin draws it: exporting it must give the same name back.
        ChoiceButton(ui.controller.selection.char.font ?: "Mixed fonts", "Font", Modifier, toggle)
    }
}

@Composable
internal fun FontMenu(current: String? = LocalEditorUi.current.controller.selection.char.font, onPick: ((String) -> Unit)? = null) {
    val ui = LocalEditorUi.current
    val skin = LocalSkin.current
    val fonts = ui.host.fonts
    var query by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val shown = remember(query, fonts) { fonts.families.filter { it.contains(query.trim(), ignoreCase = true) } }
    val recent = remember { Recents.fonts.toList() }
    fun pick(name: String) {
        Recents.font(name)
        if (onPick != null) onPick(name) else ui.choose(DocumentCommand.Format(CharFormat(font = name)))
    }
    // On a tablet the search waits for a tap, or the keyboard would cover the list it searches.
    if (!skin.touch) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Column(Modifier.heightIn(max = 460.dp)) {
        Field(query, { query = it }, "Search fonts", Modifier.fillMaxWidth().padding(6.dp), icon = Glyphs.find, focus = focus,
            onDone = { shown.firstOrNull()?.let(::pick) })
        LazyColumn(Modifier.padding(horizontal = 6.dp).padding(bottom = 6.dp)) {
            if (query.isBlank()) {
                if (current != null && fonts.families.none { it.equals(current, true) }) item {
                    Section("In this document")
                    val twin = (fonts as? BundledFonts)?.drawnAs(current)?.takeIf { it != current }
                    FontRow(current, current, twin?.let { "shown as $it" }) { pick(current) }
                }
                if (recent.isNotEmpty()) {
                    item { Section("Recent") }
                    items(recent) { FontRow(it, current) { pick(it) } }
                }
                item { Section("All fonts") }
            }
            items(shown) { FontRow(it, current) { pick(it) } }
            if (shown.isEmpty()) item { Label("No font has that name.", Modifier.padding(10.dp), color = skin.muted) }
        }
    }
}

@Composable
private fun FontRow(name: String, current: String?, detail: String? = null, onClick: () -> Unit) {
    val skin = LocalSkin.current
    val fonts = LocalEditorUi.current.host.fonts
    val on = name.equals(current, true)
    Row(Modifier.fillMaxWidth().height(if (skin.touch) 46.dp else 32.dp).pressable(null, on, onClick = onClick).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Label(name, Modifier.weight(1f), skin.label.copy(fontFamily = fonts.family(name), fontSize = if (skin.touch) 18.sp else 16.sp, lineHeight = 22.sp),
            if (on) skin.accent else skin.text)
        detail?.let { Label(it, style = skin.small, color = skin.muted) }
        if (on) Icon(Glyphs.check, null, Modifier.padding(start = 6.dp).size(15.dp), skin.accent)
    }
}

private val SIZES = listOf(8f, 9f, 10f, 10.5f, 11f, 12f, 14f, 16f, 18f, 20f, 24f, 28f, 36f, 48f, 72f, 96f)

/** Type a size, step along Word's ladder, or pick from the list that opens with the field. */
@Composable
internal fun SizeBox(modifier: Modifier) {
    val ui = LocalEditorUi.current
    val place = remember { Place() }
    fun apply(size: Float) = ui.run(DocumentCommand.Format(CharFormat(size = size)))
    NumberField(ui.controller.selection.char.size, { ui.popovers.clear(); apply(it) }, "Font size", modifier.place(place), range = 1f..1000f,
        width = 92.dp, onStep = { ui.run(DocumentCommand.StepSize(it)) }, onDone = { ui.closeAll() }, onFocus = { focused ->
            // On a phone the list would take the place of the keyboard the size is typed with.
            if (focused && ui.width != EditorWidth.PHONE && ui.popovers.isEmpty())
                ui.open(Popover("sizes", "Font size", place.coordinates, 92.dp) {
                    val current = ui.controller.selection.char.size
                    Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()).padding(5.dp)) {
                        for (size in SIZES) MenuRow(number(size), { ui.choose(DocumentCommand.Format(CharFormat(size = size))) }, selected = size == current)
                    }
                })
        })
}

@Composable
internal fun UnderlineMenu() {
    val ui = LocalEditorUi.current
    val skin = LocalSkin.current
    val current = ui.controller.selection.char.underline
    Column(Modifier.padding(6.dp)) {
        for (kind in Underline.entries) {
            if (kind == Underline.NONE) continue
            Row(Modifier.fillMaxWidth().height(skin.row + 2.dp).pressable(kind.name.lowercase().replaceFirstChar(Char::uppercase), kind == current) {
                ui.choose(DocumentCommand.Format(CharFormat(underline = kind)))
            }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(kind.name.lowercase().replaceFirstChar(Char::uppercase), Modifier.width(74.dp))
                Box(Modifier.weight(1f).height(10.dp).drawBehind {
                    val y = size.height / 2
                    val width = 1.5.dp.toPx()
                    fun line(at: Float, effect: PathEffect? = null) = drawLine(skin.text, Offset(0f, at), Offset(size.width, at), width, pathEffect = effect)
                    when (kind) {
                        Underline.DOUBLE -> { line(y - width * 1.2f); line(y + width * 1.2f) }
                        Underline.DOTTED -> line(y, PathEffect.dashPathEffect(floatArrayOf(width, width * 1.6f)))
                        Underline.DASHED -> line(y, PathEffect.dashPathEffect(floatArrayOf(width * 4, width * 2.4f)))
                        Underline.WAVY -> {
                            val step = 3.dp.toPx()
                            val wave = Path().apply {
                                moveTo(0f, y)
                                var x = 0f
                                var up = true
                                while (x < size.width) { quadraticTo(x + step / 2, y + if (up) -step else step, x + step, y); x += step; up = !up }
                            }
                            drawPath(wave, skin.text, style = Stroke(width * 0.9f))
                        }
                        else -> line(y)
                    }
                })
            }
        }
        Rule()
        MenuRow("No underline", { ui.choose(DocumentCommand.Format(CharFormat(underline = Underline.NONE))) })
    }
}

@Composable
internal fun CaseMenu() {
    val ui = LocalEditorUi.current
    Column(Modifier.padding(6.dp)) {
        for ((case, name) in listOf(TextCase.SENTENCE to "Sentence case.", TextCase.LOWER to "lowercase", TextCase.UPPER to "UPPERCASE",
            TextCase.TITLE to "Capitalise Each Word", TextCase.TOGGLE to "tOGGLE cASE")) MenuRow(name, { ui.choose(DocumentCommand.ChangeCase(case)) })
    }
}

/** The text colour, size and font a style ends up with, for showing its name in it. */
internal fun previewFormat(ui: EditorUi, style: String): CharFormat {
    val document = ui.controller.document
    return document.style(BuiltInStyles.NORMAL).char.with(document.style(style).char)
}
