package com.example.fucknotes.document.ui.toolbar

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.example.fucknotes.document.Align
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.Script
import com.example.fucknotes.document.Underline
import com.example.fucknotes.document.ui.DocumentCommand
import com.example.fucknotes.document.ui.panels.AlignMenu
import com.example.fucknotes.document.ui.panels.BorderMenu
import com.example.fucknotes.document.ui.panels.CaseMenu
import com.example.fucknotes.document.ui.panels.ColorMenu
import com.example.fucknotes.document.ui.panels.ColorUse
import com.example.fucknotes.document.ui.panels.FontButton
import com.example.fucknotes.document.ui.panels.ListMenu
import com.example.fucknotes.document.ui.panels.SizeBox
import com.example.fucknotes.document.ui.panels.SortMenu
import com.example.fucknotes.document.ui.panels.SpacingMenu
import com.example.fucknotes.document.ui.panels.StyleButton
import com.example.fucknotes.document.ui.panels.UnderlineMenu

/** The key names of the machine in front of the user. */
internal fun EditorUi.keys(mac: String, other: String): String = if (host.isMac) mac else other

internal fun homeTools(ui: EditorUi, touch: Boolean): List<Tool> {
    val c = ui.controller
    fun char() = c.selection.char
    fun paragraph() = c.selection.paragraph
    fun align(id: String, align: Align, label: String, mac: String, other: String, icon: ImageVector) =
        Tool(id, label, icon, "Paragraph", 4, ui.keys(mac, other), selected = { paragraph().align == align }) { ui.run(DocumentCommand.SetAlign(align)) }

    return buildList {
        add(Tool("style", "Style", Glyphs.letters, "Style", 10, fieldWidth = if (touch) 124.dp else 132.dp, field = { StyleButton(it) }))
        add(Tool("font", "Font", Glyphs.letters, "Font", 9, fieldWidth = if (touch) 134.dp else 146.dp, field = { FontButton(it) }))
        add(Tool("size", "Size", Glyphs.letters, "Font", 9, fieldWidth = if (touch) 120.dp else 92.dp, field = { SizeBox(it) }))
        add(Tool("bold", "Bold", Glyphs.bold, "Text", 9, ui.keys("⌘B", "Ctrl+B"), selected = { char().bold == true }) { ui.run(DocumentCommand.ToggleBold) })
        add(Tool("italic", "Italic", Glyphs.italic, "Text", 9, ui.keys("⌘I", "Ctrl+I"), selected = { char().italic == true }) { ui.run(DocumentCommand.ToggleItalic) })
        add(Tool("underline", "Underline", Glyphs.underline, "Text", 8, ui.keys("⌘U", "Ctrl+U"), menuWidth = 200.dp,
            selected = { char().underline.let { it != null && it != Underline.NONE } }, menu = { UnderlineMenu() }) { ui.run(DocumentCommand.ToggleUnderline) })
        add(Tool("strike", "Strikethrough", Glyphs.strike, "Text", 5, ui.keys("⌘⇧X", "").ifEmpty { null }, short = "Strike", selected = { char().strike == true }) { ui.run(DocumentCommand.ToggleStrike) })
        add(Tool("sub", "Subscript", Glyphs.subscript, "Text", 2, ui.keys("⌘⇧−", "Ctrl+Shift+−"), selected = { char().script == Script.SUB }) {
            ui.run(DocumentCommand.Format(CharFormat(script = if (char().script == Script.SUB) Script.NORMAL else Script.SUB)))
        })
        add(Tool("super", "Superscript", Glyphs.superscript, "Text", 2, ui.keys("⌘⇧+", "Ctrl+Shift++"), selected = { char().script == Script.SUPER }) {
            ui.run(DocumentCommand.Format(CharFormat(script = if (char().script == Script.SUPER) Script.NORMAL else Script.SUPER)))
        })
        add(Tool("color", "Text colour", Glyphs.textColor, "Colour", 8, color = { Recents.textColor }, menuWidth = 272.dp,
            menu = { ColorMenu(ColorUse.TEXT) }) { ui.run(DocumentCommand.Format(CharFormat(color = Recents.textColor))) })
        add(Tool("highlight", "Highlight", Glyphs.highlight, "Colour", 7, color = { Recents.highlight }, menuWidth = 272.dp,
            menu = { ColorMenu(ColorUse.HIGHLIGHT) }) {
            ui.run(if (char().highlight == Recents.highlight) DocumentCommand.ClearColor(highlight = true)
                else DocumentCommand.Format(CharFormat(highlight = Recents.highlight)))
        })
        add(Tool("painter", "Copy formatting", Glyphs.painter, "Colour", 3, ui.keys("⌘⌥C", "Ctrl+Alt+C"), short = "Painter", selected = { c.selection.painting }) { paint(ui) })
        add(Tool("clear", "Clear formatting", Glyphs.clear, "Colour", 4, ui.keys("⌃Space", "Ctrl+Space"), short = "Clear") { ui.run(DocumentCommand.ClearFormatting) })
        add(Tool("case", "Change case", Glyphs.case, "Colour", 1, short = "Case", menuWidth = 210.dp, menu = { CaseMenu() }))
        add(Tool("bullets", "Bullets", Glyphs.bullets, "Lists", 7, ui.keys("⌘⇧L", "Ctrl+Shift+L"), menuWidth = 232.dp,
            selected = { paragraph().list?.kind == ListKind.BULLET }, menu = { ListMenu(ListKind.BULLET) }) { ui.run(DocumentCommand.ToggleList(ListKind.BULLET)) })
        add(Tool("numbers", "Numbering", Glyphs.numbers, "Lists", 7, menuWidth = 248.dp,
            selected = { paragraph().list?.kind == ListKind.NUMBER }, menu = { ListMenu(ListKind.NUMBER) }) { ui.run(DocumentCommand.ToggleList(ListKind.NUMBER)) })
        add(Tool("checks", "Checklist", Glyphs.checklist, "Lists", 6, selected = { paragraph().list?.kind == ListKind.CHECK }) { ui.run(DocumentCommand.ToggleList(ListKind.CHECK)) })
        add(Tool("outdent", "Decrease indent", Glyphs.outdent, "Lists", 5, ui.keys("⌘⇧M", "Ctrl+Shift+M"), short = "Outdent") { ui.run(DocumentCommand.Indent(-1)) })
        add(Tool("indent", "Increase indent", Glyphs.indent, "Lists", 5, ui.keys("⌃⇧M", "Ctrl+M"), short = "Indent") { ui.run(DocumentCommand.Indent(1)) })
        if (touch) add(Tool("align", "Alignment", Glyphs.alignStart, "Paragraph", 6, menuWidth = 220.dp, menu = { AlignMenu() }))
        else {
            add(align("left", Align.START, "Align left", "⌘L", "Ctrl+L", Glyphs.alignStart))
            add(align("center", Align.CENTER, "Centre", "⌘E", "Ctrl+E", Glyphs.alignCenter))
            add(align("right", Align.END, "Align right", "⌘R", "Ctrl+R", Glyphs.alignEnd))
            add(align("justify", Align.JUSTIFY, "Justify", "⌘J", "Ctrl+J", Glyphs.justify))
        }
        add(Tool("spacing", "Line spacing", Glyphs.spacing, "Paragraph", 5, short = "Spacing", menuWidth = 256.dp, menu = { SpacingMenu() }))
        add(Tool("borders", "Borders and shading", Glyphs.borders, "Paragraph", 2, short = "Borders", menuWidth = 280.dp, menu = { BorderMenu() }))
        add(Tool("sort", "Sort paragraphs", Glyphs.sort, "Paragraph", 1, short = "Sort", menuWidth = 190.dp, menu = { SortMenu() }))
    }
}

private var lastPaint = 0L

/** One tap paints once, a second one right after keeps the brush for more, and a later one puts it down. */
private fun paint(ui: EditorUi) {
    val now = System.nanoTime() / 1_000_000
    val again = now - lastPaint < 420
    lastPaint = now
    // The first tap loaded the brush, and a second one alone would put it down.
    if (again && ui.controller.selection.painting) ui.controller.perform(DocumentCommand.PaintFormat())
    ui.run(DocumentCommand.PaintFormat(sticky = again))
}
