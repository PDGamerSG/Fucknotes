package com.example.fucknotes.document.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.example.fucknotes.document.RichDocument

// Owned by doc-engine. The signatures are what the other pieces build against.

/** Opens [initial] for editing. [onChange] gets every new version, on the main thread, right after the edit. */
@Composable
fun rememberDocumentController(
    initial: RichDocument, host: DocumentHost, readOnly: Boolean = false, onChange: (RichDocument) -> Unit = {},
): DocumentController = remember { TODO("doc-engine") }

/** The desk with the pages on it: scrolling, zooming, caret, selection, handles, typing. */
@Composable
fun DocumentPage(controller: DocumentController, host: DocumentHost, modifier: Modifier = Modifier, night: Boolean = false) {
    Box(modifier)
}

/** The same layout without an editor: for PDF files, printing, shelf previews. */
interface DocumentPages {
    val count: Int
    /** In points, so a caller scales the canvas itself. Links and pictures included. */
    fun DrawScope.drawPage(index: Int, night: Boolean = false)
    /** Rectangles in points and where they lead, for clickable PDF links. */
    fun links(index: Int): List<PageLink>
    /** The page each heading is on, counted from 1, by block id: a Word file's table of contents needs them. */
    val headingPages: Map<String, Int> get() = emptyMap()
}

data class PageLink(val left: Float, val top: Float, val right: Float, val bottom: Float, val address: String)
