package com.example.fucknotes.desktop.edit

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.pointer.PointerIcon
import com.example.fucknotes.document.ui.LocalResizeCursors
import com.example.fucknotes.document.ui.ResizeCursors
import java.awt.Cursor
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.example.fucknotes.desktop.Glyph
import com.example.fucknotes.desktop.library.NoteSession
import com.example.fucknotes.desktop.ui.Empty
import com.example.fucknotes.document.DocumentCodec
import com.example.fucknotes.document.NewerDocument
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.pictures
import com.example.fucknotes.document.plainText
import com.example.fucknotes.document.ui.DocumentController
import com.example.fucknotes.document.ui.DocumentEditor
import com.example.fucknotes.document.ui.rememberDocumentController
import com.example.fucknotes.sync.MediaRef
import com.example.fucknotes.sync.NoteDoc
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The note with [document] in it: the document itself, its words for search, and its pictures for sync. */
internal fun NoteDoc.with(document: RichDocument, dropPictures: Boolean = false): NoteDoc {
    val used = document.pictures()
    val known = media.associateBy { it.sha256 }
    val refs = used.map { known[it.sha256] ?: MediaRef(it.sha256, it.extension, "IMAGE", createdAt = updatedAt) }
    // A picture just deleted can come back with undo, so it is let go only when the editor closes.
    val kept = if (dropPictures) emptyList() else media.filter { ref -> used.none { it.sha256 == ref.sha256 } }
    return copy(documentJson = DocumentCodec.encode(document), body = document.plainText(), media = refs + kept)
}

/** A document in the shared editor. */
@Composable
internal fun DocumentPane(session: NoteSession, host: DesktopDocumentHost, night: Boolean, readOnly: Boolean, onController: (DocumentController?) -> Unit) {
    val generation by session.generation.collectAsState()
    var reloads by remember { mutableIntStateOf(0) }
    val opened by produceState<Opened?>(null, generation, reloads) {
        val from = session.generation.value
        value = withContext(Dispatchers.Default) {
            try {
                Opened(from, DocumentCodec.decode(session.note.value.documentJson))
            } catch (error: CancellationException) {
                throw error
            } catch (error: NewerDocument) {
                Opened(from, problem = error.message.orEmpty())
            } catch (_: Exception) {
                Opened(from, problem = "The file of this document is damaged. It is left as it is, so nothing more is lost.")
            }
        }
    }
    val current = opened ?: return
    val document = current.document
    if (document == null) return Empty("This document cannot be opened", current.problem, Glyph.ALERT, Modifier.fillMaxSize())
    key(current) {
        val controller = rememberDocumentController(document, host, readOnly) { next ->
            if (!session.editLater(current.from) { it.with(next) }) reloads++
        }
        LaunchedEffect(controller) {
            onController(controller)
            // An empty page is there to be written on. One with words leaves the arrow keys to the list.
            if (!readOnly && document.plainText().isBlank() && document.blocks.size <= 1) { withFrameNanos { }; controller.focusPage() }
        }
        DisposableEffect(controller) {
            onDispose {
                onController(null)
                val note = session.note.value
                if (!readOnly && note.media.any { ref -> controller.document.pictures().none { it.sha256 == ref.sha256 } }) {
                    session.edit(current.from, touch = false) { it.with(controller.document, dropPictures = true) }
                }
            }
        }
        CompositionLocalProvider(LocalResizeCursors provides resizeCursors) { DocumentEditor(controller, host, Modifier.fillMaxSize(), night) }
    }
}

/** Compared by identity: each reading of the note gets an editor of its own. */
private class Opened(val from: Int, val document: RichDocument? = null, val problem: String = "")

private val resizeCursors = ResizeCursors(
    horizontal = PointerIcon(Cursor(Cursor.E_RESIZE_CURSOR)), vertical = PointerIcon(Cursor(Cursor.S_RESIZE_CURSOR)),
    falling = PointerIcon(Cursor(Cursor.SE_RESIZE_CURSOR)), rising = PointerIcon(Cursor(Cursor.NE_RESIZE_CURSOR)), move = PointerIcon(Cursor(Cursor.MOVE_CURSOR)),
)
