package com.example.fucknotes

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.lifecycle.ViewModelStore
import com.example.fucknotes.data.ink.InkCodec
import com.example.fucknotes.data.ink.InkStroke
import com.example.fucknotes.data.model.InkTool
import com.example.fucknotes.data.model.NoteType
import com.example.fucknotes.sync.Base
import com.example.fucknotes.sync.Kind
import com.example.fucknotes.sync.NoteDoc
import com.example.fucknotes.ui.editor.EditorScreen
import com.example.fucknotes.ui.editor.EditorViewModel
import com.example.fucknotes.ui.editor.tabs.OpenTabs
import com.example.fucknotes.ui.theme.FucknotesTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class EditorSyncTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun bothSplitEditorsReportDirtyInkAndRejectRemoteWritesUntilSaved() = withNotes(2) { notes ->
        val (first, second) = notes
        var split by mutableStateOf<EditorViewModel?>(second)
        compose.setContent {
            FucknotesTheme {
                EditorScreen(first, onBack = {}, onOpenNote = {}, splitViewModel = split, onCloseSplit = { split = null })
            }
        }
        compose.waitUntil(10_000) { notes.all { it.state.value.loaded && !it.inkLoad.loading } }
        val store = ServiceLocator.localStore(compose.activity)
        val ids = runBlocking { notes.map { uid(it.state.value.noteId) } }
        // Capture the exact busy window, before either delayed save can run.
        compose.runOnIdle { notes.forEach { it.commitStrokes(listOf(line(60f))) } }
        runBlocking {
            val listed = store.items().filter { it.uid in ids }
            assertEquals(2, listed.size)
            assertTrue(listed.all { it.busy })
            listed.forEach { item ->
                val doc = (store.load(Kind.NOTE, item.uid)!!.doc as NoteDoc).copy(title = "Remote")
                assertFalse(store.apply(doc, Base("remote", emptyList(), doc.hash()), item.stamp))
                assertFalse(store.applyRemoval(Kind.NOTE, item.uid, item.stamp))
            }
            notes.forEach { it.saveNow() }
            assertTrue(store.items().filter { it.uid in ids }.none { it.busy })
            assertTrue(ids.all { (store.load(Kind.NOTE, it)!!.doc as NoteDoc).drawingJson.isNotBlank() })
        }
    }

    @Test fun aWetStrokeKeepsTheNoteBusyBeforeTheInkCallback() = withNotes(1) { (editor) ->
        compose.setContent {
            FucknotesTheme {
                Box(Modifier.requiredSize(360.dp, 620.dp).testTag("editor")) {
                    EditorScreen(editor, onBack = {}, onOpenNote = {})
                }
            }
        }
        compose.waitUntil(10_000) { editor.state.value.loaded && !editor.inkLoad.loading }
        val store = ServiceLocator.localStore(compose.activity)
        val uid = runBlocking { uid(editor.state.value.noteId) }
        val surface = compose.onNodeWithTag("editor")
        surface.performTouchInput {
            down(Offset(centerX, height * .60f))
            moveBy(Offset(80f, 40f))
        }
        try {
            runBlocking {
                val item = store.items().single { it.uid == uid }
                assertTrue(item.busy)
                assertFalse(store.applyRemoval(Kind.NOTE, uid, item.stamp))
            }
        } finally {
            surface.performTouchInput { up() }
        }
        compose.waitUntil(10_000) { editor.strokes.isNotEmpty() }
        runBlocking {
            editor.saveNow()
            assertFalse(store.items().single { it.uid == uid }.busy)
        }
    }

    @Test fun cleanEditorReloadsInPlaceThenClosesItsTabOnRemoteRemoval() = withNotes(1) { (editor) ->
        var open by mutableStateOf(true)
        compose.setContent {
            FucknotesTheme {
                if (open) Box(Modifier.requiredSize(360.dp, 620.dp)) {
                    EditorScreen(editor, onBack = { open = false }, onOpenNote = {})
                }
            }
        }
        compose.waitUntil(10_000) {
            editor.state.value.loaded && !editor.inkLoad.loading && editor.readingPosition.camera.position() != null
        }
        val camera = editor.readingPosition.camera
        val position = compose.runOnIdle {
            editor.commitStrokes(listOf(line(60f)))
            editor.setTool(InkTool.ERASER)
            camera.goToPage(2, editor.state.value.page)
            camera.transformBy(1.5f, Offset(170f, 300f), Offset(-30f, -40f))
            camera.position()!!
        }
        val store = ServiceLocator.localStore(compose.activity)
        val uid = runBlocking { uid(editor.state.value.noteId) }
        val drawing = InkCodec.encode(listOf(InkStroke(line(180f), InkTool.PEN), InkStroke(line(240f), InkTool.PEN)))
        val remote = runBlocking {
            editor.saveNow()
            val known = store.load(Kind.NOTE, uid)!!
            val doc = (known.doc as NoteDoc).copy(title = "From another device", drawingJson = drawing, position = 4096)
            assertTrue(store.apply(doc, Base("new", emptyList(), doc.hash()), known.stamp))
            doc
        }
        compose.waitUntil(10_000) {
            editor.state.value.title == remote.title && !editor.inkLoad.loading && editor.strokes.size == 2
        }
        compose.runOnIdle {
            assertEquals(InkTool.ERASER, editor.state.value.tool)
            assertEquals(position, camera.position())
            assertFalse(editor.canUndoInk)
            assertFalse(editor.canRedoInk)
            editor.setTitle("Edited after sync")
        }
        runBlocking {
            editor.saveNow()
            val saved = store.load(Kind.NOTE, uid)!!
            val doc = saved.doc as NoteDoc
            assertEquals("Edited after sync", doc.title)
            assertEquals(drawing, doc.drawingJson)
            assertEquals(4096L, doc.position)
            assertTrue(store.applyRemoval(Kind.NOTE, uid, saved.stamp))
        }
        compose.waitUntil(10_000) { !open && OpenTabs.tabs.none { it.noteId == editor.state.value.noteId } }
    }

    private fun withNotes(count: Int, test: (List<EditorViewModel>) -> Unit) {
        val app = compose.activity.application as Application
        val repo = ServiceLocator.notes(app)
        val ids = runBlocking {
            List(count) { repo.createNote(NoteType.NOTEBOOK, null, "Sync test", pageCount = 5, pagesExplicitlyCreated = true) }
        }
        val viewModels = ViewModelStore()
        try {
            val editors = compose.runOnIdle { ids.map { EditorViewModel(app, it).also { vm -> viewModels.put("$it", vm) } } }
            test(editors)
        } finally {
            compose.runOnUiThread { viewModels.clear(); ids.forEach(OpenTabs::forget) }
            runBlocking { repo.deleteForever(ids) }
        }
    }

    private suspend fun uid(id: Long): String {
        val context = compose.activity
        ServiceLocator.localStore(context).items()
        return com.example.fucknotes.data.db.AppDatabase.get(context).syncDao().item(Kind.NOTE.key, id)!!.uid
    }

    private fun line(y: Float) = Stroke(
        InkCodec.brushFor(InkTool.PEN, 0xFF111111.toInt(), 3f, 1f),
        MutableStrokeInputBatch().apply {
            add(InputToolType.STYLUS, 20f, y, 0L)
            add(InputToolType.STYLUS, 110f, y, 40L)
        },
    )
}
