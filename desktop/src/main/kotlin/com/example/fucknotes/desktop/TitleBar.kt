package com.example.fucknotes.desktop

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState

/** What a double-click on the top of a window does. Mac owners choose it in System Settings. */
internal enum class TitleBarAction { ZOOM, MINIMIZE, NOTHING }

/** Reads the owner's choice, which the system leaves out until it is changed. Takes a moment: not for the main thread. */
internal fun titleBarAction(): TitleBarAction = titleBarAction(runCatching { output("defaults", "read", "-g", "AppleActionOnDoubleClick") }.getOrDefault(""))

internal fun titleBarAction(setting: String): TitleBarAction = when (setting) {
    "Minimize" -> TitleBarAction.MINIMIZE
    "None" -> TitleBarAction.NOTHING
    else -> TitleBarAction.ZOOM
}

internal fun WindowState.doubleClicked(action: TitleBarAction) {
    when (action) {
        TitleBarAction.ZOOM -> placement = if (placement == WindowPlacement.Floating) WindowPlacement.Maximized else WindowPlacement.Floating
        TitleBarAction.MINIMIZE -> isMinimized = true
        TitleBarAction.NOTHING -> Unit
    }
}

/**
 * Calls [action] for a double-click on the free part of a strip. It takes no event for itself, so the
 * strip still moves the window, and a click on a button or tab in it does not count.
 */
internal fun Modifier.onFreeDoubleClick(action: () -> Unit) = pointerInput(action) {
    awaitEachGesture {
        awaitFirstDown()
        val first = waitForUpOrCancellation() ?: return@awaitEachGesture
        val second = withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis) { awaitFirstDown() } ?: return@awaitEachGesture
        val near = (second.position - first.position).getDistance() <= viewConfiguration.touchSlop
        if (waitForUpOrCancellation() != null && near) action()
    }
}
