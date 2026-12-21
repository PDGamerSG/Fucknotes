package com.example.fucknotes.desktop.ink

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.example.fucknotes.desktop.DesktopTheme
import com.example.fucknotes.desktop.ReaderAssets
import com.example.fucknotes.desktop.ReaderZoom
import com.example.fucknotes.desktop.night

/**
 * The editor in a window of its own, on a sample notebook that is gone when the window closes.
 * Pinches come from the app's own window, so here the wheel with Command or Ctrl zooms.
 */
internal fun main() = application {
    val session = remember { MemorySession(Samples.notebook(8)) }
    val assets = remember { ReaderAssets() }
    val zoom = remember { ReaderZoom() }
    Window(::exitApplication, rememberWindowState(width = 1100.dp, height = 800.dp), title = "Ink demo") {
        val dark = isSystemInDarkTheme()
        DesktopTheme(dark) { InkEditor(session, assets, zoom, session.note.value.night(dark)) }
    }
}
