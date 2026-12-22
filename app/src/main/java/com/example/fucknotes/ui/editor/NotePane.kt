package com.example.fucknotes.ui.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.fucknotes.ui.document.DocumentViewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** An open note as the frame around it sees it, whichever kind of editor it needs. */
internal sealed interface NotePane {
    val noteId: Long
    fun flushPendingSave()

    /** The bars take the note's own light or dark mode. */
    @Composable fun dark(): Boolean
    @Composable fun title(): String

    class Page(val viewModel: EditorViewModel) : NotePane {
        override val noteId get() = viewModel.state.value.noteId
        override fun flushPendingSave() = viewModel.flushPendingSave()
        @Composable override fun dark(): Boolean {
            // Only the one value: the frame must not recompose while someone types.
            val dark by remember(viewModel) { viewModel.state.map { it.darkReader }.distinctUntilChanged() }
                .collectAsStateWithLifecycle(viewModel.state.value.darkReader)
            return dark
        }
        @Composable override fun title(): String {
            val title by remember(viewModel) { viewModel.state.map { it.title }.distinctUntilChanged() }
                .collectAsStateWithLifecycle(viewModel.state.value.title)
            return title
        }
    }

    class Document(val viewModel: DocumentViewModel) : NotePane {
        override val noteId get() = viewModel.noteId
        override fun flushPendingSave() = viewModel.flushPendingSave()
        @Composable override fun dark(): Boolean {
            val dark by remember(viewModel) { viewModel.state.map { it.dark }.distinctUntilChanged() }
                .collectAsStateWithLifecycle(viewModel.state.value.dark)
            return dark
        }
        @Composable override fun title(): String {
            val title by remember(viewModel) { viewModel.state.map { it.title }.distinctUntilChanged() }
                .collectAsStateWithLifecycle(viewModel.state.value.title)
            return title
        }
    }
}
