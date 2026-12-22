package com.example.fucknotes.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.Image
import org.jetbrains.skiko.Library
import java.awt.Desktop
import java.awt.Dimension
import java.awt.Font
import java.awt.GraphicsEnvironment
import java.awt.font.FontRenderContext
import java.awt.desktop.QuitResponse
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener
import java.nio.file.Files
import java.nio.file.Path
import kotlin.concurrent.thread

@OptIn(FlowPreview::class)
fun main(args: Array<String>) {
    val root = dataDirectory()
    val files = args.map { Path.of(it).toAbsolutePath() }.filter(Files::isRegularFile)
    val instance = SingleInstance.claim(root, files) ?: return
    warmUp()
    if (platform == "macos") {
        System.setProperty("apple.awt.application.name", "Fucknotes")
        System.setProperty("apple.awt.application.appearance", "system")
    }
    val app = AppState(DesktopSessions(root, GoogleClient.load(root)), SettingsStore(root.resolve("settings.json")))
    app.open(files)
    listenToSystem(app)

    application(exitProcessOnExit = false) {
        val icon = remember {
            val bytes = checkNotNull(AppState::class.java.getResourceAsStream("/fucknotes.png")).use { it.readBytes() }
            BitmapPainter(Image.makeFromEncoded(bytes).toComposeImageBitmap())
        }
        val saved = remember { app.settings.value.window?.takeIf(::onScreen) }
        // A first window that is larger than the screen would open with its edges out of reach.
        val room = remember { GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }
        val tooLarge = saved == null && (room.width < 1280 || room.height < 820)
        val state = rememberWindowState(
            placement = if (saved?.maximized == true || tooLarge) WindowPlacement.Maximized else WindowPlacement.Floating,
            position = saved?.let { WindowPosition(it.x.dp, it.y.dp) } ?: WindowPosition.PlatformDefault,
            size = DpSize((saved?.width ?: minOf(1280, room.width)).dp, (saved?.height ?: minOf(820, room.height)).dp),
        )
        val scope = rememberCoroutineScope()
        fun quit(response: QuitResponse? = null) {
            scope.launch {
                if (!app.close()) { response?.cancelQuit(); return@launch }
                instance.close()
                exitApplication()
                response?.performQuit()
            }
        }
        app.quit = { quit(it) }
        val settings = app.settings.value
        val dark = when (settings.theme) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.LIGHT -> false; ThemeMode.DARK -> true }
        val lessMotion by produceState(false) { value = withContext(Dispatchers.IO) { systemWantsLessMotion() } }
        // The keys go to the app after the focused editor has had its chance at them.
        val keys = remember { { event: KeyEvent -> platform != "macos" && app.key(event) } }
        Window({ quit() }, state, visible = !app.hidden, title = "Fucknotes", icon = icon, onKeyEvent = keys) {
            blendTitleBar(window.rootPane, dark)
            val magnification = remember { MutableSharedFlow<Float>(extraBufferCapacity = 16) }
            DisposableEffect(window) {
                window.minimumSize = Dimension(620, 440)
                val remove = if (platform == "macos") macPinch(window.rootPane) { magnification.tryEmit(it) } else null
                val focus = object : WindowFocusListener {
                    override fun windowGainedFocus(event: WindowEvent) = app.focused(true)
                    override fun windowLostFocus(event: WindowEvent) = app.focused(false)
                }
                window.addWindowFocusListener(focus)
                app.window = window
                instance.onOpen = { paths ->
                    java.awt.EventQueue.invokeLater { state.isMinimized = false; window.toFront(); window.requestFocus(); app.open(paths) }
                }
                onDispose { remove?.invoke(); window.removeWindowFocusListener(focus); app.window = null }
            }
            LaunchedEffect(state) {
                snapshotFlow { Triple(state.position, state.size, state.placement) }.drop(1).debounce(400).collect { (position, size, placement) ->
                    app.settings.update {
                        val floating = placement == WindowPlacement.Floating && position.isSpecified
                        val before = window ?: WindowPlace()
                        // A maximised window remembers the size it goes back to.
                        copy(window = if (floating) WindowPlace(position.x.value.toInt(), position.y.value.toInt(), size.width.value.toInt(), size.height.value.toInt()) else before.copy(maximized = placement == WindowPlacement.Maximized))
                    }
                }
            }
            DesktopTheme(dark, settings.accent, lessMotion || settings.lessMotion) {
                val colors = LocalColors.current
                SideEffect { tintTitleBar(window, dark, colors.rail, colors.text) }
                if (rehearsing) LaunchedEffect(Unit) { rehearse(app); app.quit(null) }
                CompositionLocalProvider(LocalMagnification provides magnification) { App(app, state) }
            }
        }
    }
    // Threads of a print job or a player must not keep a closed app alive.
    System.exit(0)
}

/** Loads beside the first steps of the app what its first picture waits for: the drawing library and the fonts. */
private fun warmUp() {
    thread(isDaemon = true, name = "warm-up-drawing") { runCatching { Library.load(); FontMgr.default.familiesCount } }
    // Swing measures the menu bar of a Mac with it, and would otherwise read every font while the window waits.
    if (platform == "macos") thread(isDaemon = true, name = "warm-up-fonts") {
        runCatching { Font("Lucida Grande", Font.PLAIN, 13).getStringBounds("m", FontRenderContext(null, true, true)) }
    }
}

/** The parts of the system that call the app: files opened from outside, and the application menu of a Mac. */
private fun listenToSystem(app: AppState) {
    if (!Desktop.isDesktopSupported()) return
    val desktop = Desktop.getDesktop()
    if (desktop.isSupported(Desktop.Action.APP_OPEN_FILE)) desktop.setOpenFileHandler { event -> app.open(event.files.map { it.toPath() }) }
    if (desktop.isSupported(Desktop.Action.APP_PREFERENCES)) desktop.setPreferencesHandler { app.showSettings(about = false) }
    if (desktop.isSupported(Desktop.Action.APP_ABOUT)) desktop.setAboutHandler { app.showSettings(about = true) }
    if (desktop.isSupported(Desktop.Action.APP_QUIT_HANDLER)) desktop.setQuitHandler { _, response -> app.quit(response) }
}
