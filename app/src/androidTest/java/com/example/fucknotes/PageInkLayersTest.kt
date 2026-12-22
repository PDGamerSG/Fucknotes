package com.example.fucknotes

import android.graphics.Bitmap
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fucknotes.data.ink.InkCodec
import com.example.fucknotes.data.ink.InkStroke
import com.example.fucknotes.data.ink.PageSpec
import com.example.fucknotes.data.model.InkTool
import com.example.fucknotes.data.model.NoteType
import com.example.fucknotes.ui.editor.EditorChrome
import com.example.fucknotes.ui.editor.EditorUiState
import com.example.fucknotes.ui.editor.InkEditor
import com.example.fucknotes.ui.editor.ink.InkCamera
import com.example.fucknotes.ui.editor.ink.inkLayersEnabled
import com.example.fucknotes.ui.theme.FucknotesTheme
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

/** The cached page must look like the live one, and follow every edit in the frame it happens. */
class PageInkLayersTest {
    @get:Rule val scenario = ActivityScenarioRule(ComponentActivity::class.java)
    private val inst = InstrumentationRegistry.getInstrumentation()

    @After fun restore() = inst.runOnMainSync { inkLayersEnabled = true }

    private fun stroke(i: Int, color: Int, tool: InkTool = InkTool.PEN, width: Float = 2f) =
        stroke(30f + (i % 20) * 26f, 40f + (i / 20) * 34f, color, tool, width)

    private fun stroke(x: Float, y: Float, color: Int, tool: InkTool, width: Float): InkStroke {
        val batch = MutableStrokeInputBatch()
        repeat(12) { batch.add(InputToolType.STYLUS, x + it * 2f, y + sin(it.toFloat()) * 8f, it * 16L) }
        return InkStroke(Stroke(InkCodec.brushFor(tool, color, width, 1f), batch), tool)
    }

    private fun shot(): Bitmap {
        inst.waitForIdleSync()
        Thread.sleep(80)
        return inst.uiAutomation.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false)
    }

    /** Share of pixels that differ by more than an edge's worth of smoothing. */
    private fun differing(a: Bitmap, b: Bitmap): Float {
        val w = a.width; val h = a.height * 9 / 10; val top = a.height / 10
        val pa = IntArray(w * (h - top)); val pb = IntArray(pa.size)
        a.getPixels(pa, 0, w, 0, top, w, h - top); b.getPixels(pb, 0, w, 0, top, w, h - top)
        val n = pa.indices.count { i ->
            maxOf(abs(Color.red(pa[i]) - Color.red(pb[i])), abs(Color.green(pa[i]) - Color.green(pb[i])),
                abs(Color.blue(pa[i]) - Color.blue(pb[i]))) > 110
        }
        return n.toFloat() / pa.size
    }

    @Test fun cachedPageMatchesLiveInkThroughEdits() {
        val base = List(400) {
            if (it % 40 == 7) stroke(it, 0xFFFFE14D.toInt(), InkTool.HIGHLIGHTER, 14f) else stroke(it, 0xFF1B1B1F.toInt())
        }
        var ink by mutableStateOf(base)
        val camera = InkCamera(inst.targetContext.resources.displayMetrics.density)
        val state = EditorUiState(loaded = true, noteId = 1, type = NoteType.NOTEBOOK, page = PageSpec(), inkMode = true)
        scenario.scenario.onActivity { it.setContent { FucknotesTheme {
            InkEditor(state = state, strokes = { ink }, camera = camera,
                canUndo = false, canRedo = false, pageCount = { 3 },
                onStrokesFinished = {}, onErase = {}, onToggleEraser = {}, onUndo = {}, onRedo = {},
                onSelectPen = {}, onEditPen = { _, _, _ -> }, onSelectTool = {}, onFingerInputMode = {},
                onToggleZoomLock = {}, chrome = EditorChrome.READING, onCycleChrome = {},
                onAppendPage = { 3 }, onBack = {}, onPages = {}, attachments = emptyList(),
                playingPath = null, onPlayAttachment = {}, onRemoveAttachment = {}, onMore = {})
        } } }
        fun check(what: String) {
            val cached = shot()
            inst.runOnMainSync { inkLayersEnabled = false }
            val live = shot()
            inst.runOnMainSync { inkLayersEnabled = true }
            val share = differing(cached, live)
            assertTrue("$what: $share of the page differs", share < 0.0005f)
        }
        Thread.sleep(2500)
        // The emulator cannot capture the low-latency pen surface: its screenshots come out black.
        val seen = shot()
        val pixels = IntArray(seen.width * seen.height / 2).also { seen.getPixels(it, 0, seen.width, 0, seen.height / 4, seen.width, seen.height / 2) }
        org.junit.Assume.assumeTrue("needs a real screen", pixels.any { it != pixels[0] })
        check("at rest")
        // In the middle of what is on screen: the foot of the page is out of sight on a wide display.
        val inView = camera.visibleWorldBounds(camera.viewportWidthPx, camera.viewportHeightPx)
        val marker = stroke(
            minOf(inView.right, PageSpec().widthDp) / 2, (inView.top + inView.bottom) / 2,
            0xFFE23B3B.toInt(), InkTool.PEN, width = 9f,
        )
        val before = shot()
        inst.runOnMainSync { ink = base + marker }
        // Polled: a loaded emulator can take longer than one screenshot to show any frame at all.
        val shows = (1..5).any { differing(before, shot()) > 0.0002f }
        assertTrue("A new stroke must show at once", shows)
        check("after writing")
        inst.runOnMainSync { ink = base }
        check("after undo")
        inst.runOnMainSync { ink = base.filterIndexed { i, _ -> i !in 100..140 } }
        check("after erasing")
        Thread.sleep(1500)
        check("rebuilt")
        inst.runOnMainSync { camera.panBy(Offset(0f, -300f)) }
        check("after scrolling")
    }
}
