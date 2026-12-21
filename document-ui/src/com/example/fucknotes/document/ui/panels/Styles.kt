package com.example.fucknotes.document.ui.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.fucknotes.document.Align
import com.example.fucknotes.document.BuiltInStyles
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.NamedStyle
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.Underline
import com.example.fucknotes.document.ui.DocumentCommand
import com.example.fucknotes.document.ui.DocumentFonts
import com.example.fucknotes.document.ui.toolbar.EditorUi
import com.example.fucknotes.document.ui.toolbar.Field
import com.example.fucknotes.document.ui.toolbar.Glyphs
import com.example.fucknotes.document.ui.toolbar.IconButton
import com.example.fucknotes.document.ui.toolbar.Label
import com.example.fucknotes.document.ui.toolbar.LocalEditorUi
import com.example.fucknotes.document.ui.toolbar.LocalSkin
import com.example.fucknotes.document.ui.toolbar.MenuButton
import com.example.fucknotes.document.ui.toolbar.MenuRow
import com.example.fucknotes.document.ui.toolbar.NumberField
import com.example.fucknotes.document.ui.toolbar.Rule
import com.example.fucknotes.document.ui.toolbar.Segmented
import com.example.fucknotes.document.ui.toolbar.Setting
import com.example.fucknotes.document.ui.toolbar.Skin
import com.example.fucknotes.document.ui.toolbar.TextButton
import com.example.fucknotes.document.ui.toolbar.legible
import com.example.fucknotes.document.ui.toolbar.pressable

@Composable
internal fun StyleButton(modifier: Modifier) {
    val ui = LocalEditorUi.current
    MenuButton(ui, "styles", "Styles", 300.dp, { StyleMenu() }, modifier) { _, toggle ->
        ChoiceButton(ui.controller.selection.paragraph.style, "Style", Modifier, toggle)
    }
}

/** Every style, named in its own hand. */
@Composable
internal fun StyleMenu() {
    val ui = LocalEditorUi.current
    val skin = LocalSkin.current
    val document = ui.controller.document
    val current = ui.controller.selection.paragraph.style
    val names = remember(document.styles) { BuiltInStyles.all.map { it.name } + document.styles.keys.filter { it !in BuiltInStyles.byName }.sorted() }
    var naming by remember { mutableStateOf<String?>(null) }
    Column(Modifier.heightIn(max = 520.dp)) {
        LazyColumn(Modifier.weight(1f, fill = false).padding(horizontal = 6.dp), contentPadding = PaddingValues(vertical = 6.dp)) {
            items(names, key = { it }) { name ->
                val style = document.style(name)
                Row(Modifier.fillMaxWidth().heightIn(min = if (skin.touch) 48.dp else 36.dp).pressable(null, name == current) { ui.choose(DocumentCommand.ApplyStyle(name)) }
                    .padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    StyleSample(style, previewFormat(ui, name), name, ui.host.fonts, Modifier.weight(1f).padding(vertical = 5.dp))
                    MenuButton(ui, "style-$name", "Edit $name", 312.dp, { StyleEditor(name) }) { open, toggle ->
                        IconButton(Glyphs.pencil, "Edit $name", toggle, selected = open.takeIf { it }, tint = skin.muted)
                    }
                }
            }
        }
        Column(Modifier.padding(horizontal = 6.dp).padding(bottom = 6.dp)) {
            Rule()
            val draft = naming
            if (draft == null) {
                MenuRow("Update $current to match", { ui.choose(DocumentCommand.DefineStyle(fromSelection(ui, document.style(current)))) }, icon = Glyphs.check)
                MenuRow("New style from selection…", { naming = "" }, icon = Glyphs.plus)
            } else {
                val name = draft.trim()
                val taken = names.any { it.equals(name, true) }
                fun save() {
                    if (name.isEmpty() || taken) return
                    ui.controller.perform(DocumentCommand.DefineStyle(fromSelection(ui, NamedStyle(name, next = name)).let { it.copy(paragraph = it.paragraph.copy(style = name)) }))
                    ui.choose(DocumentCommand.ApplyStyle(name))
                }
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                Row(Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Field(draft, { naming = it }, "Style name", Modifier.weight(1f), focus = focus, onDone = { save() })
                    TextButton("Add", { save() }, filled = true, enabled = name.isNotEmpty() && !taken)
                }
                if (taken) Label("There is a style with that name.", Modifier.padding(horizontal = 8.dp, vertical = 2.dp), skin.small, skin.muted)
            }
        }
    }
}

/** What the selection looks like, without what belongs to these words alone. */
private fun fromSelection(ui: EditorUi, style: NamedStyle): NamedStyle {
    val selection = ui.controller.selection
    return style.copy(
        char = style.char.with(selection.char.copy(link = null, footnote = null, comment = null, equation = null, field = null, highlight = null)),
        paragraph = style.paragraph.with(selection.paragraph.copy(style = style.name, list = null, pageBreakBefore = null)),
    )
}

@Composable
private fun StyleSample(style: NamedStyle, char: CharFormat, text: String, fonts: DocumentFonts, modifier: Modifier = Modifier) {
    val skin = LocalSkin.current
    val shade = style.paragraph.shading
    val edge = style.paragraph.border
    // On its own shading a name keeps its own colour; on the menu it must stay readable at night.
    val ground = shade?.let(::Color)
    val ink = char.color?.let(::Color) ?: skin.text
    Row(modifier) {
        Text(text, Modifier.then(if (ground != null) Modifier.clip(RoundedCornerShape(3.dp)).background(ground) else Modifier)
            .then(if (edge != null && edge.start) Modifier.drawBehind { drawRect(Color(edge.color), size = Size(3.dp.toPx(), size.height)) } else Modifier)
            .padding(horizontal = if (ground != null) 7.dp else 0.dp, vertical = if (ground != null) 2.dp else 0.dp),
            color = if (ground != null) legible(ink, ground, Color.Black) else legible(ink, skin.panel, skin.text),
            style = sample(char, fonts), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Sizes are held to what a menu can show; the order from large to small stays. */
private fun sample(char: CharFormat, fonts: DocumentFonts) = TextStyle(
    fontFamily = fonts.family(char.font ?: BuiltInStyles.DEFAULT_FONT),
    fontSize = (12f + ((char.size ?: 11f) - 11f).coerceIn(-3f, 17f) * 0.62f + 2f).sp,
    fontWeight = if (char.bold == true) FontWeight.Bold else FontWeight.Normal,
    fontStyle = if (char.italic == true) FontStyle.Italic else FontStyle.Normal,
    textDecoration = when {
        char.underline != null && char.underline != Underline.NONE -> TextDecoration.Underline
        char.strike == true -> TextDecoration.LineThrough
        else -> null
    },
)

/** Changes to a style show in the document when they are saved, everywhere it is used at once. */
@Composable
internal fun StyleEditor(name: String) {
    val ui = LocalEditorUi.current
    val skin = LocalSkin.current
    val document = ui.controller.document
    var style by remember(name) { mutableStateOf(document.style(name)) }
    val base = document.style(BuiltInStyles.NORMAL)
    val char = base.char.with(style.char)
    val paragraph = base.paragraph.with(style.paragraph)
    fun char(change: CharFormat) { style = style.copy(char = style.char.with(change)) }
    fun paragraph(change: ParagraphFormat.() -> ParagraphFormat) { style = style.copy(paragraph = style.paragraph.change()) }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(8.dp)) {
        Box(Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(Skin.control).background(skin.field).padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
            StyleSample(style, char, name, ui.host.fonts)
        }
        Setting("Font", Modifier.padding(top = 6.dp)) {
            MenuButton(ui, "style-font", "Font", 268.dp, { FontMenu(char.font) { char(CharFormat(font = it)); ui.closeTop() } }) { _, toggle ->
                Box(Modifier.width(if (skin.touch) 186.dp else 168.dp)) { ChoiceButton(char.font.orEmpty(), "Style font", Modifier, toggle) }
            }
        }
        Setting("Size") { NumberField(char.size, { char(CharFormat(size = it)) }, "Style size", unit = " pt", range = 1f..400f) }
        Setting("Colour") {
            MenuButton(ui, "style-color", "Colour", 272.dp, { Palette(ColorUse.TEXT, char.color) { char(CharFormat(color = it ?: 0xFF000000.toInt())); ui.closeTop() } }) { _, toggle ->
                Box(Modifier.size(skin.target).pressable("Style colour", onClick = toggle), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(20.dp).clip(RoundedCornerShape(5.dp)).background(Color(char.color ?: 0xFF000000.toInt())).border(1.dp, skin.line, RoundedCornerShape(5.dp)))
                }
            }
        }
        Setting("Emphasis") {
            IconButton(Glyphs.bold, "Bold style", { char(CharFormat(bold = char.bold != true)) }, selected = char.bold == true)
            IconButton(Glyphs.italic, "Italic style", { char(CharFormat(italic = char.italic != true)) }, selected = char.italic == true)
            val lined = char.underline != null && char.underline != Underline.NONE
            IconButton(Glyphs.underline, "Underlined style", { char(CharFormat(underline = if (lined) Underline.NONE else Underline.SINGLE)) }, selected = lined)
        }
        Setting("Alignment") {
            Segmented(Align.entries, paragraph.align, ::alignName, { paragraph { copy(align = it) } }, icon = ::alignIcon)
        }
        Setting("Space before") { NumberField(paragraph.spaceBefore, { paragraph { copy(spaceBefore = it) } }, "Space before", unit = " pt", range = 0f..200f) }
        Setting("Space after") { NumberField(paragraph.spaceAfter, { paragraph { copy(spaceAfter = it) } }, "Space after", unit = " pt", range = 0f..200f) }
        Setting("Line spacing") { NumberField(paragraph.lineSpacing, { paragraph { copy(lineSpacing = it) } }, "Line spacing", step = 0.05f, range = 0.7f..5f) }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            val original = BuiltInStyles.byName[name]
            if (original != null && style != original) TextButton("Reset", { style = original })
            TextButton("Save", { ui.choose(DocumentCommand.DefineStyle(style)) }, filled = true)
        }
    }
}
