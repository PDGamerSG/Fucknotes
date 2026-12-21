package com.example.fucknotes.document.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.font.FontFamily
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.ui.engine.Editing
import com.example.fucknotes.document.ui.engine.EditingDesk
import com.example.fucknotes.document.ui.engine.printedPages

// Owned by doc-engine. The signatures are what the other pieces build against.

/** Opens [initial] for editing. [onChange] gets every new version, on the main thread, right after the edit. */
@Composable
fun rememberDocumentController(
    initial: RichDocument, host: DocumentHost, readOnly: Boolean = false, onChange: (RichDocument) -> Unit = {},
): DocumentController {
    val resolver = LocalFontFamilyResolver.current
    val scope = rememberCoroutineScope()
    val changed by rememberUpdatedState(onChange)
    // Later values of [initial] are what this controller itself reported; it is opened only once.
    return remember(host, readOnly) { Editing(initial, host, resolver, readOnly, scope) { changed(it) } }
}

/** The desk with the pages on it: scrolling, zooming, caret, selection, handles, typing. */
@Composable
fun DocumentPage(controller: DocumentController, host: DocumentHost, modifier: Modifier = Modifier, night: Boolean = false) {
    val editing = controller as? Editing
    if (editing == null) Box(modifier) else EditingDesk(editing, modifier, night)
}

/** The same layout without an editor: for PDF files, printing, shelf previews. */
interface DocumentPages {
    val count: Int
    /** In points, so a caller scales the canvas itself. Links and pictures included. */
    fun DrawScope.drawPage(index: Int, night: Boolean = false)
    /** Rectangles in points and where they lead, for clickable PDF links. */
    fun links(index: Int): List<PageLink>
}

data class PageLink(val left: Float, val top: Float, val right: Float, val bottom: Float, val address: String)

/** Lays the whole document out and loads its pictures. Off the main thread; the result can be drawn on any one thread. */
suspend fun layOutPages(document: RichDocument, host: DocumentHost, resolver: FontFamily.Resolver): DocumentPages = printedPages(document, host, resolver)

/**
 * Web content to and from documents, for the clipboard. The app sets both to the converter of
 * `:document`; without them, only words come in from other programs and go out to them.
 */
object DocumentHtml {
    var read: ((html: String) -> RichDocument)? = null
    var write: ((document: RichDocument) -> String)? = null
}

/** Mouse pointers only some platforms have. A desktop app provides its own; elsewhere a cross will do. */
data class ResizeCursors(
    val horizontal: PointerIcon = PointerIcon.Crosshair, val vertical: PointerIcon = PointerIcon.Crosshair,
    /** From top left to bottom right. */
    val falling: PointerIcon = PointerIcon.Crosshair, val rising: PointerIcon = PointerIcon.Crosshair,
    val move: PointerIcon = PointerIcon.Default,
)

val LocalResizeCursors = staticCompositionLocalOf { ResizeCursors() }
