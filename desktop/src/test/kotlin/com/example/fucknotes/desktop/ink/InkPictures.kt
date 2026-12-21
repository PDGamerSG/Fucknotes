package com.example.fucknotes.desktop.ink

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.pointer.PointerEventType
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Draws the editor in the states worth looking at. The argument is the folder the pictures go to. */
internal fun main(args: Array<String>) {
    val folder = File(args.first())
    val only = args.drop(1)
    fun shot(name: String, stage: () -> InkStage, act: InkStage.() -> Unit = {}) {
        if (only.isNotEmpty() && name !in only) return
        stage().use { it.act(); it.settle(); it.save(File(folder, "$name.png")) }
        println(name)
    }
    fun note(): MemorySession {
        val random = Random(5)
        val strokes = Samples.page(random, 0f, 9) + listOf(
            Samples.shape(InkShape.RECTANGLE, 0xFF299B62, 70f to 400f, 250f to 500f), Samples.shape(InkShape.CIRCLE, 0xFFE84158, 290f to 400f, 400f to 500f),
            Samples.shape(InkShape.ARROW, 0xFF2386DC, 250f to 450f, 290f to 450f), Samples.line(InkTool.DASHED, 0xFFC75AA4, 3f, 60f, 540f, 520f),
            Samples.line(InkTool.MARKER, 0xFF9C5B31, 6f, 60f, 565f, 400f), Samples.line(InkTool.HIGHLIGHTER, 0xFF9ADD70, 18f, 60f, 595f, 330f),
        ) + Samples.page(random, 842f, 12)
        return MemorySession(Samples.notebook(2).copy(drawingJson = DrawingText.Empty.with(strokes.map { it.text })))
    }
    val lasso = ToolChoice(tool = InkTool.LASSO)
    fun InkStage.addPicture(x: Float, y: Float) {
        runBlocking { desk.insert(listOf(Samples.picture()), Offset(x, y)) }
        settle(6)
    }
    shot("light", { InkStage(note(), scale = 2f) })
    shot("dark", { InkStage(note(), scale = 2f, dark = true, night = true) })
    shot("narrow", { InkStage(note(), 520, 700, 2f) }) { desk.press(BarItem.PAPER, 260f * 2) }
    shot("tiny", { InkStage(note(), 330, 420, 2f) }) { desk.toggle(InkPanel.MORE, 300f * 2) }
    shot("pen", { InkStage(note(), scale = 2f) }) { desk.toggle(InkPanel.PEN, 500f * 2) }
    shot("shapes", { InkStage(note(), scale = 2f, dark = true) }) { desk.toggle(InkPanel.SHAPES, 400f * 2) }
    shot("paper", { InkStage(note(), scale = 2f, dark = true, night = true) }) { desk.toggle(InkPanel.PAPER, 800f * 2) }
    shot("eraser", { InkStage(note(), scale = 2f, choice = ToolChoice(tool = InkTool.ERASER, eraserRadius = 14)) }) {
        desk.toggle(InkPanel.ERASER, 400f * 2); at(200f, 300f).let { mouse(PointerEventType.Move, it.x, it.y) }
    }
    shot("tray", { InkStage(note(), scale = 2f) }) { desk.toggle(InkPanel.TRAY, 600f * 2) }
    shot("selection", { InkStage(note(), scale = 2f, choice = lasso) }) {
        drag((0..40).map { i -> at(240f + 200 * cos(i / 40f * 6.28f), 455f + 80 * sin(i / 40f * 6.28f)) })
    }
    shot("loop", { InkStage(note(), scale = 2f, choice = lasso) }) {
        drag((0..30).map { i -> at(240f + 200 * cos(i / 40f * 6.28f), 455f + 80 * sin(i / 40f * 6.28f)) }, release = false)
    }
    shot("picture", { InkStage(note(), scale = 2f, choice = lasso) }) { addPicture(360f, 330f) }
    shot("crop", { InkStage(note(), scale = 2f, choice = lasso, dark = true, night = true) }) {
        addPicture(360f, 330f); ink.startCrop()
        val corner = ink.cropOnScreen(ink.crop!!)!!.topLeft / scale
        drag(listOf(corner, corner + Offset(30f, 20f), corner + Offset(60f, 40f)))
    }
    shot("pages", { InkStage(MemorySession(Samples.notebook(9, 18)), scale = 2f) }) {
        desk.toggle(InkPanel.PAGES); settle(20); mouse(PointerEventType.Move, 300f, 200f)
    }
    shot("pages-dark", { InkStage(MemorySession(Samples.notebook(9, 18)), scale = 2f, dark = true, night = true) }) {
        desk.toggle(InkPanel.PAGES); settle(20); drag(listOf(Offset(100f, 200f), Offset(180f, 240f), Offset(420f, 260f)), release = false)
    }
    // What a hand with a mouse makes of each tool.
    shot("written", { InkStage(MemorySession(Samples.notebook(1, 1)), scale = 2f) }) {
        for ((row, key) in listOf(Key.P, Key.M, Key.H, Key.D, Key.R).withIndex()) {
            key(key)
            drag((0..160).map { i -> at(70f + i * 2.6f, 150f + row * 62 + 20 * sin(i / 7f) * (0.4f + i / 200f)).let { Offset(it.x.toInt().toFloat(), it.y.toInt().toFloat()) } })
        }
        key(Key.P)
        drag(listOf(at(70f, 450f), at(200f, 455f), at(420f, 456f)), shift = true)
        key(Key.S)
        drag(listOf(at(80f, 480f), at(150f, 520f), at(220f, 560f)))
    }
}
