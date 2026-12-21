package com.example.fucknotes

import android.app.Application
import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fucknotes.data.ink.InkCache
import com.example.fucknotes.data.ink.InkCodec
import com.example.fucknotes.data.ink.InkShape
import com.example.fucknotes.data.ink.InkStroke
import com.example.fucknotes.data.model.InkTool
import com.example.fucknotes.data.model.NoteType
import com.example.fucknotes.ui.editor.EditorViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** An autosave writes only what moved, and leaves exactly what writing everything would have left. */
class IncrementalSaveTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app = inst.targetContext.applicationContext as Application
    private val repo = ServiceLocator.notes(app)

    private fun stroke(i: Int, tool: InkTool = InkTool.PEN): Stroke {
        val batch = MutableStrokeInputBatch()
        repeat(6 + i % 20) { batch.add(InputToolType.STYLUS, 20f + (i % 25) * 20f + it, 40f + i / 25 * 20f + it % 5, it * 8L, pressure = 0.3f + it % 4 * 0.1f) }
        return Stroke(InkCodec.brushFor(tool, 0xFF171B23.toInt() + i, 2f + i % 3, 2.75f), batch)
    }

    private fun page(count: Int) = List(count) { i ->
        val tool = if (i % 9 == 0) InkTool.HIGHLIGHTER else InkTool.PEN
        InkStroke(stroke(i, tool), tool, InkShape.LINE.takeIf { i % 13 == 0 })
    }

    /** The same ink with nothing remembered from an earlier save. */
    private fun fresh(strokes: List<InkStroke>) = InkCodec.encode(strokes.map { InkStroke(it.stroke, it.tool, it.shape) })

    private fun <T> main(block: () -> T): T { var out: T? = null; inst.runOnMainSync { out = block() }; @Suppress("UNCHECKED_CAST") return out as T }

    private fun until(what: String, ready: () -> Boolean) {
        val end = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < end) { if (main(ready)) return; Thread.sleep(20) }
        throw AssertionError("Timed out: $what")
    }

    @Test fun rememberedInkEqualsInkEncodedFromNothing() {
        val strokes = page(400)
        val first = InkCodec.encode(strokes)
        assertEquals(fresh(strokes), first)
        val opened = InkCodec.decode(first)
        assertEquals(first, InkCodec.encode(opened))
        val edited = opened.filterIndexed { i, _ -> i % 5 != 2 } + page(3)
        assertEquals(fresh(edited), InkCodec.encode(edited))
        val recoloured = edited.map { InkCodec.recolor(it, 0xFF2386DC.toInt()) }
        assertEquals(fresh(recoloured), InkCodec.encode(recoloured))
        assertEquals(InkCodec.encode(opened + strokes), InkCodec.append(first, strokes))
    }

    @Test fun aContentSaveLeavesTheInkAloneUnlessItIsGivenNewInk() = runBlocking {
        val ink = InkCodec.encode(page(30))
        val id = repo.createNote(NoteType.NOTEBOOK, null, title = "Saved")
        repo.save(repo.getNote(id)!!.copy(drawingJson = ink))
        val before = repo.getNote(id)!!

        assertTrue(repo.saveContent(id, null) { it })
        assertEquals("reading is not an edit", before, repo.getNote(id))

        assertTrue(repo.saveContent(id, null) { assertEquals("", it.drawingJson); it.copy(body = "typed", pinned = true) })
        val typed = repo.getNote(id)!!
        assertEquals(before.copy(body = "typed", updatedAt = typed.updatedAt), typed)
        assertTrue(typed.updatedAt > before.updatedAt)

        val more = InkCodec.encode(page(31))
        assertTrue(repo.saveContent(id, more) { it })
        assertEquals(more, repo.getNote(id)!!.drawingJson)
        assertTrue(repo.saveContent(id, "") { it })
        assertEquals("", repo.getNote(id)!!.drawingJson)

        repo.deleteForever(listOf(id))
        assertFalse(repo.saveContent(id, more) { it })
        assertEquals(null, repo.getNote(id))
    }

    @Test fun theEditorStoresEveryStepOfWritingErasingAndTyping() {
        val id = runBlocking {
            repo.createNote(NoteType.NOTEBOOK, null, title = "Steps", pageCount = 2, pagesExplicitlyCreated = true).also {
                repo.save(repo.getNote(it)!!.copy(drawingJson = InkCodec.encode(page(200))))
            }
        }
        InkCache.evict(id)
        val store = ViewModelStore()
        val vm = main { EditorViewModel(app, id).also { store.put("editor", it) } }
        fun saved(step: String) {
            runBlocking { vm.saveNow() }
            assertEquals(step, fresh(main { vm.strokes }), runBlocking { repo.getNote(id)!!.drawingJson })
        }
        try {
            until("loaded") { vm.state.value.loaded && !vm.inkLoad.loading }
            main { vm.commitStrokes(listOf(stroke(901), stroke(902))) }; saved("two strokes")
            main { vm.eraseStrokes(setOf(0, 77, 201)) }; saved("erased")
            main { vm.setBody("typed beside the ink") }; saved("typed")
            main { vm.moveStrokes(setOf(3, 4), 12f, 30f) }; saved("moved")
            main { vm.undo(); vm.undo() }; saved("undone")
            main { vm.clearInk() }; saved("cleared")
            val note = runBlocking { repo.getNote(id)!! }
            runBlocking { vm.saveNow() }
            assertEquals("nothing left to save", note, runBlocking { repo.getNote(id) })
            assertEquals("typed beside the ink", note.body)
        } finally {
            main { store.clear() }
            runBlocking { repo.deleteForever(listOf(id)) }
        }
    }
}
