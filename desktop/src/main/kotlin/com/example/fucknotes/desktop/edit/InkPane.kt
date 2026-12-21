package com.example.fucknotes.desktop.edit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.example.fucknotes.desktop.InkReader
import com.example.fucknotes.desktop.ReaderAssets
import com.example.fucknotes.desktop.ReaderZoom
import com.example.fucknotes.desktop.ink.InkEditor
import com.example.fucknotes.desktop.ink.InkSession

/** A notebook or a canvas. In the Trash it can only be read. */
@Composable
internal fun InkPane(session: InkSession, assets: ReaderAssets, zoom: ReaderZoom, night: Boolean, readOnly: Boolean, modifier: Modifier) {
    if (!readOnly) return InkEditor(session, assets, zoom, night, modifier)
    val note by session.note.collectAsState()
    val page = assets.inkPage(note) ?: return
    InkReader(page, night, assets, zoom, modifier)
}
