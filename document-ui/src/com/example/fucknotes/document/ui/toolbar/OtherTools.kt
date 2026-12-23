package com.example.fucknotes.document.ui.toolbar

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.example.fucknotes.document.Align
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.ImageWrap
import com.example.fucknotes.document.BuiltInStyles
import com.example.fucknotes.document.ui.DocumentCommand
import com.example.fucknotes.document.ui.PageRequest
import com.example.fucknotes.document.ui.TableEdit
import com.example.fucknotes.document.ui.panels.ColorMenu
import com.example.fucknotes.document.ui.panels.ColorUse
import com.example.fucknotes.document.ui.panels.CommentForm
import com.example.fucknotes.document.ui.panels.CornerMenu
import com.example.fucknotes.document.ui.panels.CropMenu
import com.example.fucknotes.document.ui.panels.EquationForm
import com.example.fucknotes.document.ui.panels.HeaderFooterMenu
import com.example.fucknotes.document.ui.panels.LinkForm
import com.example.fucknotes.document.ui.panels.MarginsMenu
import com.example.fucknotes.document.ui.panels.OrientationMenu
import com.example.fucknotes.document.ui.panels.PageNumberMenu
import com.example.fucknotes.document.ui.panels.PageSizeMenu
import com.example.fucknotes.document.ui.panels.ParagraphNumber
import com.example.fucknotes.document.ui.panels.PictureBorderMenu
import com.example.fucknotes.document.ui.panels.PictureSizeMenu
import com.example.fucknotes.document.ui.panels.PictureTextForm
import com.example.fucknotes.document.ui.panels.RotateMenu
import com.example.fucknotes.document.ui.panels.SymbolMenu
import com.example.fucknotes.document.ui.panels.TableGrid
import com.example.fucknotes.document.ui.panels.WordCount

internal const val LINK = "link"
internal const val COMMENT = "comment"
internal const val EQUATION = "equation"

internal fun insertTools(ui: EditorUi): List<Tool> = buildList {
    val photo = ui.host.takePhoto
    add(Tool("table", "Table", Glyphs.table, "Objects", 9, named = true, menuWidth = 260.dp, menu = { TableGrid() }))
    add(Tool("picture", "Picture", Glyphs.picture, "Objects", 9, named = true) { ui.host.pickImages { ui.run(it) } })
    if (photo != null) add(Tool("camera", "Camera", Glyphs.camera, "Objects", 8, named = true) { photo { ui.run(it) } })
    add(Tool("code", "Code block", Glyphs.code, "Objects", 8, ui.keys("⌘⌥8", "Ctrl+Alt+8"), short = "Code", named = true,
        selected = { ui.controller.selection.paragraph.style == BuiltInStyles.CODE }) { ui.run(DocumentCommand.ToggleCode) })
    add(Tool(LINK, "Link", Glyphs.link, "Text", 8, ui.keys("⌘K", "Ctrl+K"), named = true, selected = { ui.controller.selection.char.link != null },
        menuWidth = 320.dp, menu = { LinkForm() }))
    add(Tool(COMMENT, "Comment", Glyphs.commentAdd, "Text", 6, ui.keys("⌘⌥A", "Ctrl+Alt+M"), named = true, menuWidth = 300.dp, menu = { CommentForm() }))
    add(Tool("footnote", "Footnote", Glyphs.footnote, "Text", 5, ui.keys("⌘⌥F", "Ctrl+Alt+F"), named = true) { ui.run(DocumentCommand.InsertFootnote()) })
    add(Tool(EQUATION, "Equation", Glyphs.equation, "Symbols", 6, ui.keys("⌃=", "Alt+="), named = true,
        selected = { ui.controller.selection.char.equation != null }, menuWidth = 392.dp, menu = { EquationForm() }))
    add(Tool("symbol", "Symbol", Glyphs.symbol, "Symbols", 5, named = true, menuWidth = 328.dp, menu = { SymbolMenu() }))
    add(Tool("date", "Date", Glyphs.date, "Symbols", 3, named = true) { ui.run(DocumentCommand.InsertDate) })
    add(Tool("break", "Page break", Glyphs.pageBreak, "Page", 4, ui.keys("⌘↩", "Ctrl+Enter")) { ui.run(DocumentCommand.InsertPageBreak) })
    add(Tool("divider", "Divider", Glyphs.divider, "Page", 3) { ui.run(DocumentCommand.InsertDivider) })
    add(Tool("contents", "Contents", Glyphs.contents, "Page", 4) { ui.run(DocumentCommand.InsertContents) })
    add(Tool("header", "Header and footer", Glyphs.header, "Page", 2, short = "Header", menuWidth = 250.dp, menu = { HeaderFooterMenu() }))
    add(Tool("numbering", "Page number", Glyphs.pageNumber, "Page", 2, menuWidth = 280.dp, menu = { PageNumberMenu() }))
}

internal fun layoutTools(ui: EditorUi, touch: Boolean): List<Tool> = buildList {
    add(Tool("margins", "Margins", Glyphs.margins, "Page setup", 9, named = true, menuWidth = 280.dp, menu = { MarginsMenu() }))
    add(Tool("orientation", "Orientation", Glyphs.orientation, "Page setup", 8, named = true, menuWidth = 190.dp, menu = { OrientationMenu() }))
    add(Tool("size", "Size", Glyphs.pageSize, "Page setup", 8, named = true, menuWidth = 270.dp, menu = { PageSizeMenu() }))
    add(Tool("pageColor", "Page colour", Glyphs.bucket, "Page setup", 6, named = true, menuWidth = 272.dp, menu = { ColorMenu(ColorUse.PAGE) }))
    add(Tool("header", "Header and footer", Glyphs.header, "Running text", 5, short = "Header", named = !touch, menuWidth = 250.dp, menu = { HeaderFooterMenu() }))
    add(Tool("numbering", "Page number", Glyphs.pageNumber, "Running text", 5, named = !touch, menuWidth = 280.dp, menu = { PageNumberMenu() }))
    add(Tool("break", "Page break", Glyphs.pageBreak, "Running text", 5, ui.keys("⌘↩", "Ctrl+Enter")) { ui.run(DocumentCommand.InsertPageBreak) })
    for ((index, kind) in ParagraphNumber.entries.withIndex()) {
        add(Tool(kind.name, kind.title, Glyphs.indent, if (kind.isIndent) "Indent" else "Spacing", 4 - index, named = true, fieldWidth = if (touch) 150.dp else 108.dp, field = { kind.Field(it) }))
    }
}

internal fun reviewTools(ui: EditorUi): List<Tool> = buildList {
    val c = ui.controller
    if (!c.readOnly) add(Tool(COMMENT, "New comment", Glyphs.commentAdd, "Comments", 9, ui.keys("⌘⌥A", "Ctrl+Alt+M"), named = true, menuWidth = 300.dp, menu = { CommentForm() }))
    add(Tool("comments", "All comments", Glyphs.comment, "Comments", 8, short = "Show all", named = true, selected = { ui.comments }) { showPanel(ui) { ui.comments = !ui.comments } })
    add(Tool("find", "Find", Glyphs.find, "Search", 8, ui.keys("⌘F", "Ctrl+F"), named = true, selected = { ui.find && !ui.replace }) { ui.replace = false; ui.openFind(false) })
    if (!c.readOnly) add(Tool("replace", "Replace", Glyphs.replace, "Search", 7, ui.keys("⌃H", "Ctrl+H"), named = true, selected = { ui.find && ui.replace }) { ui.openFind(true) })
    add(Tool("outline", "Outline", Glyphs.outline, "View", 6, named = true, selected = { ui.outline }) { showPanel(ui) { ui.outline = !ui.outline } })
    add(Tool("count", "Word count", Glyphs.count, "View", 6, named = true, menuWidth = 230.dp, menu = { WordCount() }))
    add(Tool("focus", "Focus", Glyphs.focus, "View", 5, named = true) { ui.closeAll(); ui.focus = true })
}

/** The phone's sheet would cover a panel, so it closes first. */
private fun showPanel(ui: EditorUi, change: () -> Unit) {
    ui.closeAll()
    change()
}

internal fun tableTools(ui: EditorUi): List<Tool> {
    fun edit(id: String, label: String, icon: ImageVector, group: String, priority: Int, edit: TableEdit, selected: (() -> Boolean)? = null, named: Boolean = false, short: String = label) =
        Tool(id, label, icon, group, priority, short = short, named = named, selected = selected) { ui.run(DocumentCommand.EditTable(edit)) }
    fun table() = ui.controller.selection.table?.table
    return listOf(
        edit("above", "Row above", Glyphs.rowAbove, "Add", 9, TableEdit.ROW_ABOVE),
        edit("below", "Row below", Glyphs.rowBelow, "Add", 9, TableEdit.ROW_BELOW),
        edit("before", "Column before", Glyphs.columnBefore, "Add", 9, TableEdit.COLUMN_BEFORE, short = "Col. before"),
        edit("after", "Column after", Glyphs.columnAfter, "Add", 9, TableEdit.COLUMN_AFTER, short = "Col. after"),
        edit("merge", "Merge cells", Glyphs.merge, "Cells", 7, TableEdit.MERGE_CELLS, named = true),
        edit("split", "Split cell", Glyphs.split, "Cells", 7, TableEdit.SPLIT_CELL, named = true),
        Tool("shade", "Cell shading", Glyphs.bucket, "Cells", 8, menuWidth = 272.dp, menu = { ColorMenu(ColorUse.CELLS) }),
        edit("headerRow", "Header row", Glyphs.headerRow, "Table", 6, TableEdit.TOGGLE_HEADER_ROW, { table()?.rows?.firstOrNull()?.header == true }, named = true),
        edit("bordersOn", "All borders", Glyphs.borders, "Table", 5, TableEdit.BORDERS_ON, { (table()?.borderWidth ?: 0f) > 0f }),
        edit("bordersOff", "No borders", Glyphs.bordersOff, "Table", 5, TableEdit.BORDERS_OFF, { table()?.borderWidth == 0f }),
        edit("even", "Even columns", Glyphs.evenColumns, "Table", 4, TableEdit.EVEN_COLUMNS, short = "Even out"),
        edit("fit", "Fit to page", Glyphs.fitWidth, "Table", 4, TableEdit.FIT_PAGE),
        edit("deleteRow", "Delete row", Glyphs.deleteRow, "Delete", 6, TableEdit.DELETE_ROW),
        edit("deleteColumn", "Delete column", Glyphs.deleteColumn, "Delete", 6, TableEdit.DELETE_COLUMN, short = "Delete col."),
        edit("deleteTable", "Delete table", Glyphs.deleteTable, "Delete", 6, TableEdit.DELETE_TABLE),
    )
}

/** Changes the selected picture, if there still is one. */
internal fun EditorUi.image(change: (ImageBlock) -> ImageBlock) {
    controller.selection.image?.let { controller.perform(DocumentCommand.UpdateImage(change(it))) }
}

internal fun pictureTools(ui: EditorUi): List<Tool> {
    fun image() = ui.controller.selection.image
    fun wrap(id: String, label: String, icon: ImageVector, wrap: ImageWrap, short: String) = Tool(id, label, icon, "Text around it", 9, short = short,
        selected = { image()?.wrap == wrap }) { ui.image { it.copy(wrap = wrap) }; ui.controller.focusPage() }
    fun align(id: String, label: String, icon: ImageVector, align: Align) = Tool(id, label, icon, "Position", 8,
        selected = { image()?.align == align && image()?.wrap == ImageWrap.BLOCK }, enabled = { image()?.wrap == ImageWrap.BLOCK }) {
        ui.image { it.copy(align = align) }; ui.controller.focusPage()
    }
    return listOf(
        wrap("block", "On its own line", Glyphs.wrapBlock, ImageWrap.BLOCK, "Own line"),
        wrap("start", "Text on the right", Glyphs.wrapStart, ImageWrap.SQUARE_START, "Text right"),
        wrap("end", "Text on the left", Glyphs.wrapEnd, ImageWrap.SQUARE_END, "Text left"),
        align("left", "Align left", Glyphs.alignStart, Align.START),
        align("center", "Centre", Glyphs.alignCenter, Align.CENTER),
        align("right", "Align right", Glyphs.alignEnd, Align.END),
        Tool("imageSize", "Size", Glyphs.size, "Shape", 9, named = true, menuWidth = 270.dp, menu = { PictureSizeMenu() }),
        Tool("crop", "Crop", Glyphs.crop, "Shape", 8, named = true, menuWidth = 280.dp, menu = { CropMenu() }),
        Tool("rotate", "Rotate", Glyphs.rotateRight, "Shape", 7, named = true, menuWidth = 270.dp, menu = { RotateMenu() }),
        Tool("border", "Border", Glyphs.frame, "Look", 6, named = true, menuWidth = 272.dp, menu = { PictureBorderMenu() }),
        Tool("corners", "Corners", Glyphs.corners, "Look", 5, named = true, menuWidth = 256.dp, menu = { CornerMenu() }),
        Tool("caption", "Caption", Glyphs.caption, "Words", 6, named = true, selected = { !image()?.caption.isNullOrEmpty() },
            menuWidth = 300.dp, menu = { PictureTextForm(caption = true) }),
        Tool("alt", "Alt text", Glyphs.altText, "Words", 5, named = true, selected = { !image()?.alt.isNullOrEmpty() },
            menuWidth = 300.dp, menu = { PictureTextForm(caption = false) }),
        Tool("deletePicture", "Delete picture", Glyphs.trash, "Delete", 7, short = "Delete") { ui.run(DocumentCommand.Delete) },
    )
}

internal fun EditorUi.tools(tab: Tab, touch: Boolean): List<Tool> = when (tab) {
    Tab.HOME -> homeTools(this, touch)
    Tab.INSERT -> insertTools(this)
    Tab.LAYOUT -> layoutTools(this, touch)
    Tab.REVIEW -> reviewTools(this)
    Tab.TABLE -> tableTools(this)
    Tab.PICTURE -> pictureTools(this)
}

/** What keyboard shortcuts open: the same forms, in the middle of the window. */
internal fun EditorUi.openForm(id: String, link: PageRequest.Link? = null) {
    if (controller.readOnly) return
    when (id) {
        LINK -> open(Popover(LINK, "Link", null, 360.dp) { LinkForm(link) })
        COMMENT -> open(Popover(COMMENT, "Comment", null, 360.dp) { CommentForm() })
        EQUATION -> open(Popover(EQUATION, "Equation", null, 440.dp) { EquationForm() })
    }
}

/** Opens what a shortcut or a click on the page asked for. */
internal fun EditorUi.answer(request: PageRequest) = when (request) {
    is PageRequest.Link -> openForm(LINK, request)
    is PageRequest.Find -> openFind(request.replace)
    is PageRequest.Comment -> openForm(COMMENT)
    is PageRequest.Equation -> openForm(EQUATION)
}
