package com.example.fucknotes.desktop.ink

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.example.fucknotes.desktop.DesktopTheme
import com.example.fucknotes.desktop.ReaderAssets
import com.example.fucknotes.desktop.ReaderZoom
import com.example.fucknotes.desktop.night
import kotlinx.coroutines.delay
import java.lang.management.ManagementFactory

/**
 * The editor in a window of its own, on a sample notebook that is gone when the window closes.
 * With a number of pages as its argument it scrolls through them by itself, says how evenly the
 * frames came and what they cost, and ends. Pinches come from the app's own window, so here Command or Ctrl with the
 * wheel zooms.
 */
internal fun main(args: Array<String>) {
    val pages = args.firstOrNull()?.toInt()
    application {
        val session = remember { MemorySession(Samples.notebook(pages ?: 8)) }
        val assets = remember { ReaderAssets() }
        val zoom = remember { ReaderZoom() }
        val settings = remember { ToolSettings(null) }
        val clipboard = remember { InkClipboard() }
        var desk by remember { mutableStateOf<InkDesk?>(null) }
        Window(::exitApplication, rememberWindowState(width = 1100.dp, height = 800.dp), title = "Ink demo") {
            val dark = isSystemInDarkTheme()
            DesktopTheme(dark) { InkEditor(session, assets, zoom, session.note.value.night(dark), Modifier, settings, clipboard) { desk = it } }
            if (pages != null) LaunchedEffect(desk) {
                val camera = desk?.ink?.camera ?: return@LaunchedEffect
                delay(2_000)
                for (speed in listOf(4f, 60f)) println("$speed dp a frame: ${scroll(camera, speed)}")
                exitApplication()
            }
        }
    }
}

private suspend fun scroll(camera: InkCamera, speed: Float): String {
    val gaps = ArrayList<Double>()
    val threads = ManagementFactory.getThreadMXBean()
    var last = withFrameNanos { it }
    val work = threads.currentThreadCpuTime
    repeat(400) {
        camera.moveBy(Offset(0f, -speed * camera.density))
        val now = withFrameNanos { it }
        gaps.add((now - last) / 1e6)
        last = now
    }
    gaps.sort()
    return "a frame every %.1f ms, 95%% within %.1f ms, longest %.1f ms; %.1f ms of work for each".format(
        gaps[gaps.size / 2], gaps[gaps.size * 95 / 100], gaps.last(), (threads.currentThreadCpuTime - work) / 1e6 / gaps.size)
}
