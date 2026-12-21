package com.example.fucknotes.desktop.ink

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.unit.Density
import com.example.fucknotes.desktop.DesktopTheme
import com.example.fucknotes.desktop.ReaderAssets
import com.example.fucknotes.desktop.ReaderZoom
import com.example.fucknotes.desktop.platform
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.awt.datatransfer.Clipboard
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext

/** Stands in for the window's thread: what other threads hand back waits here for the next frame. */
internal class Turns : CoroutineDispatcher() {
    private val waiting = ConcurrentLinkedQueue<Runnable>()
    override fun dispatch(context: CoroutineContext, block: Runnable) { waiting.add(block) }
    fun run() { while (true) (waiting.poll() ?: return).run() }
}

/** The real editor in a window nobody sees, worked with a mouse and keys like a real one. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
internal class InkStage(
    val session: MemorySession, val width: Int = 1100, val height: Int = 800, val scale: Float = 1f,
    dark: Boolean = false, night: Boolean = false, choice: ToolChoice = ToolChoice(), clipboard: Clipboard = Clipboard("test"),
    opens: Boolean = true,
) : AutoCloseable {
    val settings = ToolSettings(null).apply { change { choice } }
    val zoom = ReaderZoom()
    lateinit var desk: InkDesk
        private set
    val ink: InkController get() = desk.ink
    private var millis = 0L
    private val focus = FocusRequester()
    private val thread = Turns()
    private val scene = ImageComposeScene((width * scale).toInt(), (height * scale).toInt(), Density(scale), thread) {
        DesktopTheme(dark) {
            InkEditor(session, ReaderAssets(), zoom, night, Modifier.focusRequester(focus), settings, InkClipboard(clipboard)) { desk = it }
        }
    }

    init {
        if (opens) {
            waitFor(::ready)
            settle()
            // The app's list keeps the keys until the page is clicked or given them, as here.
            focus.requestFocus()
        }
    }

    fun ready() = ::desk.isInitialized

    fun frame(step: Long = 16): Image {
        millis += step
        thread.run()
        return scene.render(millis * 1_000_000).also { thread.run() }
    }

    /** Runs until the page is sharp and nothing is moving. */
    fun settle(frames: Int = 14) = repeat(frames) { frame(30).close(); Thread.sleep(16) }

    fun waitFor(what: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!what()) { check(System.nanoTime() < end) { "Waited in vain" }; frame().close(); Thread.sleep(5) }
    }

    fun mouse(type: PointerEventType, x: Float, y: Float, down: Boolean = false, shift: Boolean = false, wheel: Offset = Offset.Zero, command: Boolean = false, middle: Boolean = false) {
        millis += 8
        scene.sendPointerEvent(type, Offset(x, y) * scale, wheel, millis, buttons = PointerButtons(isPrimaryPressed = down && !middle, isTertiaryPressed = down && middle),
            keyboardModifiers = PointerKeyboardModifiers(isShiftPressed = shift, isCtrlPressed = command))
    }

    fun drag(points: List<Offset>, shift: Boolean = false, release: Boolean = true, middle: Boolean = false) {
        val first = points.first()
        mouse(PointerEventType.Move, first.x, first.y)
        mouse(PointerEventType.Press, first.x, first.y, true, shift, middle = middle)
        for (point in points.drop(1)) { mouse(PointerEventType.Move, point.x, point.y, true, shift, middle = middle); frame(0).close() }
        if (release) mouse(PointerEventType.Release, points.last().x, points.last().y, false, shift)
        frame().close()
    }

    fun click(x: Float, y: Float, shift: Boolean = false) = drag(listOf(Offset(x, y)), shift)

    fun key(key: Key, command: Boolean = false, shift: Boolean = false, release: Boolean = true) {
        val mac = platform == "macos"
        fun event(type: KeyEventType) = KeyEvent(key, type, isMetaPressed = command && mac, isCtrlPressed = command && !mac, isShiftPressed = shift)
        scene.sendKeyEvent(event(KeyEventType.KeyDown))
        if (release) scene.sendKeyEvent(event(KeyEventType.KeyUp))
        frame().close()
    }

    fun keyUp(key: Key) { scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp)); frame().close() }

    /** Where a place on the page is in the window, in dp. */
    fun at(x: Float, y: Float): Offset = ink.camera.toScreen(Offset(x, y)) / scale

    fun save(file: File) {
        file.parentFile.mkdirs()
        frame().use { file.writeBytes(it.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
    }

    override fun close() = scene.close()
}
