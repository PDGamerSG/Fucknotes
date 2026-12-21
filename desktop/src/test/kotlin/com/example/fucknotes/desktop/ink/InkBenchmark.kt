package com.example.fucknotes.desktop.ink

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import com.example.fucknotes.desktop.DesktopTheme
import com.example.fucknotes.desktop.NoteReader
import com.example.fucknotes.desktop.ReaderAssets
import com.example.fucknotes.desktop.ReaderZoom
import com.example.fucknotes.sync.NoteDoc
import org.jetbrains.skia.Bitmap
import java.io.File
import kotlin.math.sin

/**
 * Times the reader and the editor on one very long notebook, in a window of 1440 by 900 on a sharp
 * screen that is drawn without a graphics card.
 *
 * `write <file> <strokes>` makes the notebook, `reader <file>` and `editor <file>` measure. The
 * reader part uses nothing of the editor, so it also runs against older builds of the app.
 */
internal fun main(args: Array<String>) {
    val file = File(args[1])
    when (args[0]) {
        "write" -> {
            val pages = args[2].toInt() / Samples.page(kotlin.random.Random(5), 0f).size + 1
            val note = Samples.notebook(pages)
            file.writeText("$pages\n${note.drawingJson}")
            println("${DrawingText.parse(note.drawingJson)!!.strokes.size} strokes on $pages pages, ${file.length() / 1_000_000} MB")
        }
        "reader" -> Bench(file).run { reader() }
        "editor" -> Bench(file).run { editor() }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
private class Bench(file: File) {
    private val note = file.readText().let { NoteDoc("bench", "Bench", "NOTEBOOK", pageCount = it.substringBefore('\n').toInt(), drawingJson = it.substringAfter('\n'),
        paperStyle = "LINED", pagesExplicitlyCreated = true) }
    private lateinit var scene: ImageComposeScene
    private var millis = 0L
    private val thread = Turns()

    private fun frame(): Double {
        millis += 8
        val start = System.nanoTime()
        thread.run()
        scene.render(millis * 1_000_000).close()
        return (System.nanoTime() - start) / 1e6
    }

    private fun send(type: PointerEventType, at: Offset, down: Boolean = false, wheel: Offset = Offset.Zero) =
        scene.sendPointerEvent(type, at, wheel, millis, buttons = PointerButtons(isPrimaryPressed = down))

    /** True once there is dark ink in the middle of the window. */
    private fun inked(): Boolean {
        millis += 8
        thread.run()
        val image = scene.render(millis * 1_000_000)
        val bitmap = Bitmap().apply { allocN32Pixels(1000, 800) }
        image.readPixels(bitmap, 800, 600)
        image.close()
        val bytes = bitmap.readPixels()!!
        return (bytes.indices step 4).count { bytes[it].toInt() and 255 < 90 && bytes[it + 1].toInt() and 255 < 90 && bytes[it + 2].toInt() and 255 < 90 } > 3000
    }

    private fun open(what: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        val start = System.nanoTime()
        scene = ImageComposeScene(2880, 1800, Density(2f), thread) { DesktopTheme(false) { content() } }
        while (!inked()) Thread.sleep(2)
        println("$what: open, first ink after %.0f ms".format((System.nanoTime() - start) / 1e6))
        repeat(40) { frame(); Thread.sleep(8) }
    }

    private fun report(what: String, times: List<Double>) = times.sorted().let {
        println("$what: middle %.2f ms, 95%% below %.2f ms, worst %.2f ms".format(it[it.size / 2], it[it.size * 95 / 100], it.last()))
    }

    /** A turn of the wheel before every frame, at the pace of a screen with 120 frames a second. */
    private fun pan(what: String, notches: Float) = report(what, List(240) { i ->
        send(PointerEventType.Scroll, Offset(1400f, 900f), wheel = Offset(0f, if (i < 200) notches else -notches))
        frame().also { spent -> Thread.sleep((8 - spent).toLong().coerceIn(0, 8)) }
    })

    fun reader() {
        open("reader") { NoteReader(note, ReaderAssets(), ReaderZoom()) }
        pan("reader: pan slowly", 0.2f)
        pan("reader: pan fast", 3f)
        scene.close()
    }

    fun editor() {
        val session = MemorySession(note)
        lateinit var desk: InkDesk
        open("editor") { InkEditor(session, ReaderAssets(), ReaderZoom(), false, androidx.compose.ui.Modifier, ToolSettings(null), InkClipboard()) { desk = it } }
        pan("editor: pan slowly", 0.2f)
        pan("editor: pan fast", 3f)
        repeat(60) { frame(); Thread.sleep(8) }
        for (points in listOf(200, 3000)) {
            val events = ArrayList<Double>()
            val frames = ArrayList<Double>()
            fun at(i: Int) = Offset(700f + (i * 1.7f) % 1400, 700f + 200 * sin(i / 25f))
            send(PointerEventType.Move, at(0)); send(PointerEventType.Press, at(0), true)
            for (i in 1..points) {
                val start = System.nanoTime()
                send(PointerEventType.Move, at(i), true)
                events.add((System.nanoTime() - start) / 1e6)
                frames.add(frame())
            }
            val start = System.nanoTime()
            send(PointerEventType.Release, at(points))
            println("editor: lifting the pen %.2f ms".format((System.nanoTime() - start) / 1e6))
            report("editor: one point of $points, taking it in", events)
            report("editor: one point of $points, drawing the window", frames)
            report("editor: frames after lifting", List(30) { frame() })
        }
        repeat(80) { frame(); Thread.sleep(16) }
        val ink = desk.ink
        fun time(what: String, action: () -> Unit) {
            val start = System.nanoTime()
            action()
            println("editor: $what %.2f ms".format((System.nanoTime() - start) / 1e6))
        }
        ink.keeper.change(ink.state.copy(strokes = ink.state.strokes + Samples.line(InkTool.PEN, 0xFF171B23, 2.5f, 60f, 60f, 200f)))
        lateinit var save: InkKeeper.Save
        time("working out a save, off the window's thread") { save = ink.keeper.prepare(ink.state) }
        time("handing the save over") { ink.keeper.commit(save) }
        ink.use(InkTool.LASSO)
        time("select all") { ink.selectAll() }
        time("move all") { ink.nudge(Offset(1f, 0f)) }
        time("undo") { ink.undo() }
        time("add a page at the start") { ink.editPages(PageEdit.Insert(0)) }
        report("editor: frames after a new first page", List(60) { frame() })
        scene.close()
    }
}
