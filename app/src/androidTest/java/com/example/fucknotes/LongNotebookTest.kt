package com.example.fucknotes

import android.os.Bundle
import androidx.activity.ComponentActivity
import android.view.Choreographer
import androidx.compose.ui.geometry.Offset
import androidx.activity.compose.setContent
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fucknotes.data.ink.InkCodec
import com.example.fucknotes.data.ink.PageSpec
import com.example.fucknotes.data.model.NoteType
import com.example.fucknotes.ui.editor.EditorChrome
import com.example.fucknotes.ui.editor.EditorUiState
import com.example.fucknotes.ui.editor.InkEditor
import com.example.fucknotes.ui.editor.ink.InkCamera
import com.example.fucknotes.ui.theme.FucknotesTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Runs without a Compose test rule: that rule drives animations and delays from a virtual clock,
 * which starves the background page cache and times something no reader ever sees.
 *
 * Opt in with -e benchmarkNoteId ID. Loads a read-only snapshot, outside the editor save path.
 */
class LongNotebookTest {
    @get:Rule val scenario = ActivityScenarioRule(ComponentActivity::class.java)

    @Test fun scrollLongNotebook() {
        val id = InstrumentationRegistry.getArguments().getString("benchmarkNoteId")?.toLongOrNull()
        assumeNotNull(id)
        val repo = ServiceLocator.notes(InstrumentationRegistry.getInstrumentation().targetContext)
        val note = runBlocking { requireNotNull(repo.getNote(requireNotNull(id))) }
        require(note.type == NoteType.NOTEBOOK && !note.locked)
        val images = runBlocking { repo.observeAttachments(note.id).first() }
        val strokes = InkCodec.decode(note.drawingJson)
        val camera = InkCamera(1f)
        // Dark is how the owner reads; night ink used to be rebuilt on the way.
        val appearance = if (InstrumentationRegistry.getArguments().getString("dark") != null)
            com.example.fucknotes.data.model.PageAppearance.DARK else note.appearance
        val state = EditorUiState(appearance = appearance, loaded = true, noteId = note.id, type = note.type,
            page = PageSpec.decode(note.pageFormat), inkMode = true, paperStyle = note.paperStyle)
        val done = CountDownLatch(1)
        val frameTimes = LongArray(181)
        scenario.scenario.onActivity { it.setContent {
            FucknotesTheme {
                InkEditor(state = state, strokes = { strokes }, camera = camera,
                    canUndo = false, canRedo = false, pageCount = { note.pageCount },
                    onStrokesFinished = {}, onErase = {}, onToggleEraser = {}, onUndo = {}, onRedo = {},
                    onSelectPen = {}, onEditPen = { _, _, _ -> }, onSelectTool = {}, onFingerInputMode = {},
                    onToggleZoomLock = {}, chrome = EditorChrome.READING, onCycleChrome = {},
                    onAppendPage = { error("Read only") }, onBack = {}, onPages = {}, attachments = images,
                    playingPath = null, onPlayAttachment = {}, onRemoveAttachment = {}, onMore = {})
            }
        } }
        // -e settleMs 1500 measures a note that was looked at for a moment before it is flung.
        Thread.sleep(InstrumentationRegistry.getArguments().getString("settleMs")?.toLongOrNull() ?: 300L)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val clock = Choreographer.getInstance()
            clock.postFrameCallback(object : Choreographer.FrameCallback {
                var i = -30
                override fun doFrame(nanos: Long) {
                    if (i >= 0) {
                        frameTimes[i] = System.nanoTime()
                        camera.panBy(Offset(0f, -camera.viewportHeightPx / 12))
                    }
                    if (++i < frameTimes.size) clock.postFrameCallback(this) else done.countDown()
                }
            })
        }
        assertTrue(done.await(45, TimeUnit.SECONDS))
        val frames = frameTimes.toList().zipWithNext { a, b -> (b - a) / 1e6 }
        val ms = frames.sorted()
        val slow = frames.withIndex().filter { it.value > 25 }.joinToString(",") { "${it.index}:${it.value.toInt()}" }
        val result = "misses=${com.example.fucknotes.ui.editor.ink.inkLayerMisses} strokes=${strokes.size} pages=${note.pageCount} meanMs=${ms.average()} medianMs=${ms[90]} p95Ms=${ms[171]} slowFrames=$slow"
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putString("scroll", result) })
        assertTrue(camera.pageAtCentre(state.page) > 1)
    }
}
