package com.example.fucknotes.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.automirrored.outlined.ViewSidebar
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FormatPaint
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Highlight
import androidx.compose.material.icons.outlined.HighlightAlt
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.SmartDisplay
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.example.fucknotes.ui.common.AppMenu
import com.example.fucknotes.ui.common.AppMenuItem
import com.example.fucknotes.ui.common.AppMenuLabel
import com.example.fucknotes.ui.components.SAVE_AS_PDF
import com.example.fucknotes.ui.editor.ink.InkIcons
import androidx.compose.ui.draw.scale
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.example.fucknotes.export.ExportFormat
import com.example.fucknotes.data.model.ToolbarPosition
import com.example.fucknotes.ui.common.ImmersiveDialogWindow
import com.example.fucknotes.ui.editor.ink.ToolbarLayout
import com.example.fucknotes.ui.editor.ink.ToolbarTool

/** Everything the editor's "more" button opens, and the dialogs those items lead to. */
@Composable
fun EditorOverflowMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onColor: () -> Unit,
    onPaper: () -> Unit,
    onTags: () -> Unit,
    onAddImage: () -> Unit,
    onPageImages: (() -> Unit)?,
    onExport: () -> Unit,
    onSavePdf: () -> Unit,
    onShareText: () -> Unit,
    onDuplicate: () -> Unit,
    onSplit: () -> Unit = {},
    onDelete: () -> Unit,
    darkReader: Boolean = false,
    onToggleDarkReader: () -> Unit = {},
    onHighlighter: (() -> Unit)? = null,
    /** Ink notes only: choose what the pen bar carries. */
    onToolbarItems: (() -> Unit)? = null,
    onToolbarPosition: (() -> Unit)? = null,
    onInsertImagePage: (() -> Unit)? = null,
    lockReadingMode: Boolean = true,
    onToggleReadingLock: (() -> Unit)? = null,
    onYouTube: (() -> Unit)? = null,
) {
    AppMenu(expanded, onDismissRequest = onDismiss, modifier = Modifier.width(224.dp)) {
        // Night colours for every page, image and stroke; the same switch as in Settings, here
        // because it is reached for at night, in the middle of reading.
        AppMenuItem("Dark mode", if (darkReader) Icons.Outlined.LightMode else Icons.Outlined.DarkMode, onToggleDarkReader) {
            Switch(checked = darkReader, onCheckedChange = { onToggleDarkReader() }, modifier = Modifier.requiredSize(52.dp, 32.dp).scale(0.62f))
        }
        onToggleReadingLock?.let { action ->
            AppMenuItem("Reading lock", InkIcons.Lock, action) {
                Switch(checked = lockReadingMode, onCheckedChange = { action() }, modifier = Modifier.requiredSize(52.dp, 32.dp).scale(0.62f))
            }
        }
        AppMenuItem("Split screen", Icons.AutoMirrored.Outlined.ViewSidebar, onSplit)
        onYouTube?.let { AppMenuItem("YouTube", Icons.Outlined.SmartDisplay, it) }

        AppMenuLabel("Insert")
        onInsertImagePage?.let { AppMenuItem("Insert image page", InkIcons.AddPage, it) }
        AppMenuItem("Import image", Icons.Outlined.Image, onAddImage)
        onPageImages?.let { AppMenuItem("Images on this page", Icons.Outlined.PhotoLibrary, it) }

        AppMenuLabel("Look")
        AppMenuItem("Paper", Icons.Outlined.FormatPaint, onPaper)
        AppMenuItem("Note colour", Icons.Outlined.Palette, onColor)
        onToolbarItems?.let { AppMenuItem("Toolbar items", InkIcons.Tools, it) }
        onToolbarPosition?.let { AppMenuItem("Toolbar position", Icons.Outlined.Tune, it) }
        onHighlighter?.let { AppMenuItem("Quick highlighter", InkIcons.Highlighter, it) }

        // PDF has its own row above the format picker: it is the one export a handwritten note
        // actually wants, and burying it behind a dialog made the common case the slowest one.
        AppMenuLabel("Note")
        AppMenuItem(SAVE_AS_PDF, Icons.Outlined.PictureAsPdf, onSavePdf)
        AppMenuItem("Export and share…", Icons.Outlined.UploadFile, onExport)
        AppMenuItem("Share as text", Icons.Outlined.Share, onShareText)
        AppMenuItem("Tags", Icons.AutoMirrored.Outlined.Label, onTags)
        AppMenuItem("Duplicate", InkIcons.Copy, onDuplicate)
        AppMenuItem("Move to trash", InkIcons.Trash, onDelete, danger = true)
    }
}

@Composable
internal fun ToolbarPositionDialog(
    selected: ToolbarPosition,
    onSelect: (ToolbarPosition) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Toolbar position") },
        text = {
            Column(Modifier.selectableGroup()) {
                ToolbarPosition.entries.forEach { position ->
                    Row(
                        modifier = Modifier.fillMaxWidth().selectable(
                            selected = position == selected,
                            role = Role.RadioButton,
                            onClick = { onSelect(position) },
                        ).padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = position == selected, onClick = null)
                        Text(position.label, Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
    ImmersiveDialogWindow()
}

/** Pick a format. The pages come out the way the note is set: black in dark mode, light otherwise. */
@Composable
fun ExportDialog(onDismiss: () -> Unit, formats: List<ExportFormat>, onExport: (ExportFormat) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Export") },
        text = {
            ImmersiveDialogWindow()
            Column {
                formats.forEach { format ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onExport(format) }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(format.label, Modifier.weight(1f))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}


/**
 * What the pen bar carries.
 *
 * Every tool and every pen slot has a switch; off puts it away, on brings it back, and the bar
 * behind the dialog changes as they are flipped. The lock, the note bar and this menu are not
 * listed — they are how the rest is reached — and the last pen cannot be switched off.
 */
@Composable
fun ToolbarItemsDialog(
    pens: List<com.example.fucknotes.data.model.PenPreset>,
    hidden: Set<String>,
    darkReader: Boolean,
    onToggle: (key: String, hide: Boolean) -> Unit,
    onShowAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Toolbar items") },
        text = {
            ImmersiveDialogWindow()
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val row: @Composable (String, String, Boolean, @Composable () -> Unit) -> Unit = { key, label, canHide, lead ->
                    val shown = key !in hidden
                    // What is already away can always come back; only putting away can be refused.
                    val enabled = !shown || canHide
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(enabled = enabled) { onToggle(key, shown) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) { lead() }
                        Text(label, Modifier.weight(1f).padding(start = 12.dp))
                        Switch(checked = shown, enabled = enabled, onCheckedChange = { onToggle(key, !it) })
                    }
                }
                ToolbarTool.entries.forEach { tool ->
                    row(tool.key, tool.label, true) {
                        Icon(
                            when (tool) {
                                ToolbarTool.ERASER -> com.example.fucknotes.ui.editor.ink.InkIcons.Eraser
                                ToolbarTool.SELECT -> com.example.fucknotes.ui.editor.ink.InkIcons.Lasso
                                ToolbarTool.FINGER -> com.example.fucknotes.ui.editor.ink.InkIcons.MovePage
                                ToolbarTool.SHAPES -> com.example.fucknotes.ui.editor.ink.InkIcons.Shapes
                                ToolbarTool.RED_HIGHLIGHTER -> com.example.fucknotes.ui.editor.ink.InkIcons.Highlighter
                            },
                            contentDescription = null,
                            tint = if (tool == ToolbarTool.RED_HIGHLIGHTER) Color(0xFFE84158)
                            else androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                val swatch: @Composable (Int) -> Unit = { slot ->
                    val pen = pens[slot]
                    val argb = if (darkReader) com.example.fucknotes.ui.editor.ink.darkReaderArgb(pen.colorArgb, pen.tool) else pen.colorArgb
                    Box(
                        Modifier
                            .size(22.dp)
                            .background(Color(argb), androidx.compose.foundation.shape.CircleShape)
                            .border(1.dp, androidx.compose.material3.MaterialTheme.colorScheme.outlineVariant, androidx.compose.foundation.shape.CircleShape),
                    )
                }
                ToolbarLayout.penSlots(pens).forEachIndexed { number, slot ->
                    val key = ToolbarLayout.penKey(slot)
                    row(key, "Pen ${number + 1}", ToolbarLayout.canHide(key, pens, hidden)) { swatch(slot) }
                }
                ToolbarLayout.highlighterSlots(pens).forEachIndexed { number, slot ->
                    row(ToolbarLayout.penKey(slot), "Highlighter ${number + 1}", true) { swatch(slot) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        dismissButton = { TextButton(onClick = onShowAll, enabled = hidden.isNotEmpty()) { Text("Show all") } },
    )
}

/** A new name for the note. The current name starts selected, so typing replaces it. */
@Composable
fun RenameDialog(current: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var value by remember {
        mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(current, androidx.compose.ui.text.TextRange(0, current.length)))
    }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    val confirm = { val name = value.text.trim(); if (name.isNotEmpty()) onConfirm(name) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename") },
        text = {
            ImmersiveDialogWindow()
            androidx.compose.material3.OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                singleLine = true,
                label = { Text("Name") },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    imeAction = androidx.compose.ui.text.input.ImeAction.Done,
                    capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences,
                ),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { confirm() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
            androidx.compose.runtime.LaunchedEffect(Unit) { focus.requestFocus() }
        },
        confirmButton = { TextButton(onClick = confirm, enabled = value.text.isNotBlank()) { Text("Rename") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
