package com.example.fucknotes.desktop.edit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.example.fucknotes.desktop.InkReader
import com.example.fucknotes.desktop.ReaderAssets
import com.example.fucknotes.desktop.ReaderZoom
import com.example.fucknotes.desktop.ink.InkSession

/** A notebook or a canvas. The pen tools come with `InkEditor(session, assets, zoom, night, modifier)`; until then, or in the Trash, it is only shown. */
@Composable
internal fun InkPane(session: InkSession, assets: ReaderAssets, zoom: ReaderZoom, night: Boolean, readOnly: Boolean, modifier: Modifier) {
    val note by session.note.collectAsState()
    val page = assets.inkPage(note) ?: return
    InkReader(page, night, assets, zoom, modifier)
}
