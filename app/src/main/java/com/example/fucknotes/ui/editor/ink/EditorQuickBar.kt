package com.example.fucknotes.ui.editor.ink

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.fucknotes.ui.common.FloatingPanel
import com.example.fucknotes.ui.common.ToolButton
import com.example.fucknotes.ui.common.ToolDivider

/**
 * The left-hand bar: what you do to the note, rather than to the page.
 *
 * Leaving, moving between pages and undoing are the three things reached for mid-sentence, so they
 * sit under the hand that is not holding the pen and never move as the note's mode changes.
 */
@Composable
fun EditorQuickBar(
    canUndo: Boolean,
    canRedo: Boolean,
    notebook: Boolean,
    onBack: () -> Unit,
    onPages: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onAddPage: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    onHideControls: (() -> Unit)? = null,
) {
    // The same 56 dp as the pen bar, so the two bars share a baseline across the top of the page.
    FloatingPanel(modifier) {
        Row(Modifier.padding((ToolbarLayout.PANEL_PADDING_DP / 2).dp), verticalAlignment = Alignment.CenterVertically) {
            ToolButton(
                icon = InkIcons.Back,
                label = "Back to notes",
                onClick = onBack,
                size = ToolbarLayout.SLOT_DP.dp,
            )
            if (notebook) {
                ToolButton(icon = InkIcons.Pages, label = "All pages", onClick = onPages, size = ToolbarLayout.SLOT_DP.dp)
            }

            ToolDivider()

            ToolButton(
                icon = InkIcons.Undo,
                label = "Undo",
                enabled = canUndo,
                onClick = onUndo,
                size = ToolbarLayout.SLOT_DP.dp,
            )
            ToolButton(
                icon = InkIcons.Redo,
                label = "Redo",
                enabled = canRedo,
                onClick = onRedo,
                size = ToolbarLayout.SLOT_DP.dp,
            )

            ToolDivider()

            if (notebook) {
                ToolButton(icon = InkIcons.AddPage, label = "Add a new page", onClick = onAddPage, onLongClick = onHideControls, size = ToolbarLayout.SLOT_DP.dp)
            }
            ToolButton(icon = InkIcons.More, label = "More", onClick = onMore, size = ToolbarLayout.SLOT_DP.dp)
        }
    }
}
