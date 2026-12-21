package com.example.fucknotes.desktop.ink

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import com.example.fucknotes.desktop.DesktopTheme
import com.example.fucknotes.desktop.InkReader
import com.example.fucknotes.desktop.ReaderAssets
import com.example.fucknotes.desktop.ReaderZoom
import com.example.fucknotes.sync.NoteDoc
import org.jetbrains.skia.Bitmap
import java.io.File
import java.lang.management.ManagementFactory
import kotlin.math.sin

/**
 * Times the reader and the editor on one very long notebook, in a window of 1440 by 900 on a sharp
 * screen that is drawn without a graphics card. Times are those the processor spent, so that other
 * work on the machine does not count: for frames on the window's own thread, for opening on all.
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

private val threads = ManagementFactory.getThreadMXBean()
private val system = ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean

/** Milliseconds this thread worked on [action]. */
private inline fun spent(action: () -> Unit): Double {
    val start = threads.currentThreadCpuTime
    action()
    return (threads.currentThreadCpuTime - start) / 1e6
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
        return spent {
            thread.run()
            scene.render(millis * 1_000_000).close()
        }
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
        val work = system.processCpuTime
        scene = ImageComposeScene(2880, 1800, Density(2f), thread) { DesktopTheme(false) { content() } }
        while (!inked()) Thread.sleep(20)
        println("$what: open, first ink after %.0f ms of work, %.0f ms on the clock".format((system.processCpuTime - work) / 1e6, (System.nanoTime() - start) / 1e6))
        repeat(12) { frame(); Thread.sleep(30) }
    }

    private fun report(what: String, times: List<Double>) = times.sorted().let {
        println("$what: middle %.2f ms, 95%% below %.2f ms, worst %.2f ms".format(it[it.size / 2], it[it.size * 95 / 100], it.last()))
    }

    /** A turn of the wheel before every frame, down the page and back up. */
    private fun pan(what: String, notches: Float) = report(what, List(90) { i ->
        send(PointerEventType.Scroll, Offset(1400f, 900f), wheel = Offset(0f, if (i < 70) notches else -notches))
        frame()
    })

    fun reader() {
        open("reader") { val assets = remember { ReaderAssets() }; assets.inkPage(note)?.let { InkReader(it, false, assets, ReaderZoom(), Modifier) } }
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
        repeat(20) { frame(); Thread.sleep(30) }
        for (points in listOf(100, 1500)) {
            val events = ArrayList<Double>()
            val frames = ArrayList<Double>()
            fun at(i: Int) = Offset(700f + (i * 1.7f) % 1400, 700f + 200 * sin(i / 25f))
            send(PointerEventType.Move, at(0)); send(PointerEventType.Press, at(0), true)
            for (i in 1..points) {
                events.add(spent { send(PointerEventType.Move, at(i), true) })
                // Many reports of a mouse come between two frames.
                if (i % 5 == 0) frames.add(frame())
            }
            println("editor: lifting the pen %.2f ms".format(spent { send(PointerEventType.Release, at(points)) }))
            report("editor: one point of $points, taking it in", events)
            report("editor: one point of $points, drawing the window", frames)
            report("editor: frames after lifting", List(30) { frame() })
        }
        repeat(30) { frame(); Thread.sleep(50) }
        val ink = desk.ink
        fun time(what: String, action: () -> Unit) {
            println("editor: $what %.2f ms".format(spent(action)))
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
        report("editor: frames after a new first page", List(20) { frame() })
        scene.close()
    }
}
