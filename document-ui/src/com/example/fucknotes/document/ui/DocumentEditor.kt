package com.example.fucknotes.document.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

// Owned by doc-ribbon. The signatures are what the other pieces build against.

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
    Column(modifier) { DocumentPage(controller, host, Modifier.weight(1f), night) }
}
