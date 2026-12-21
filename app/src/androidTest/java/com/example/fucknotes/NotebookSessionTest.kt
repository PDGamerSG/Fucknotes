package com.example.fucknotes

import android.app.Application
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import com.example.fucknotes.data.model.NoteType
import com.example.fucknotes.media.PdfImporter
import com.example.fucknotes.ui.editor.EditorScreen
import com.example.fucknotes.ui.editor.EditorViewModel
import com.example.fucknotes.ui.editor.tabs.OpenTabs
import com.example.fucknotes.ui.theme.FucknotesTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class NotebookSessionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun pdfTabsRestoreAndPortraitSplitFreezesOnlyTheReference() {
        val app = compose.activity.application as Application
        val repo = ServiceLocator.notes(app)
        val store = ViewModelStore()
        val source = File.createTempFile("session", ".pdf", app.cacheDir)
        val ids = mutableListOf<Long>()
        val pdf = PdfDocument()
        try {
            repeat(8) { pdf.finishPage(pdf.startPage(PdfDocument.PageInfo.Builder(200, 300, it + 1).create())) }
            source.outputStream().use { pdf.writeTo(it) }
        } finally { pdf.close() }
        try {
            runBlocking {
                repeat(2) { i ->
                    val id = PdfImporter(app, repo).import(Uri.fromFile(source), null)
                    ids.add(id)
                    repo.rename(id, "Session $i")
                }
            }
            var primary by mutableStateOf<EditorViewModel?>(null)
            var second by mutableStateOf<EditorViewModel?>(null)
            fun open(id: Long) = EditorViewModel(app, id).also { store.put("vm-$id", it) }
            compose.runOnUiThread { primary = open(ids[0]) }
            compose.setContent {
                FucknotesTheme {
                    Box(Modifier.requiredSize(360.dp, 620.dp).testTag("work")) {
                        primary?.let { vm ->
                            key(vm) {
                                EditorScreen(vm, onBack = {}, onOpenNote = { primary = open(it) },
                                    splitViewModel = second, onCloseSplit = { second = null },
                                    onSplitNoteSelected = { second = open(it) })
                            }
                        }
                    }
                }
            }
            fun loaded(page: Int) {
                compose.waitUntil(10000) {
                    compose.onAllNodesWithContentDescription("Page $page of 8").fetchSemanticsNodes().isNotEmpty()
                }
            }
            loaded(1)
            compose.runOnIdle {
                OpenTabs.open(ids[1], "Session 1")
                val vm = checkNotNull(primary)
                val camera = vm.readingPosition.camera
                camera.goToPage(4, vm.state.value.page)
                camera.transformBy(1.6f, Offset(camera.viewportWidthPx / 2, camera.viewportHeightPx / 2), Offset(-40f,-620f))
            }
            val position = compose.runOnIdle { primary!!.readingPosition.camera.position()!! }
            compose.onNodeWithContentDescription("Session 1 tab").performScrollTo().performClick()
            loaded(1)
            compose.onNodeWithContentDescription("Session 0 tab").performScrollTo().performClick()
            loaded(5)
            compose.runOnIdle {
                val actual = primary!!.readingPosition.camera.position()!!
                assertEquals(position.zoom, actual.zoom, .001f)
                assertEquals(position.centreY, actual.centreY, .01f)
                assertEquals(position.centreX, actual.centreX, .01f)
            }
            compose.onNodeWithContentDescription("New notebook").performScrollTo().performTouchInput { longClick() }
            compose.onNodeWithContentDescription("More").assertDoesNotExist()
            compose.onNodeWithContentDescription("Eraser").assertDoesNotExist()
            compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
            compose.onNodeWithContentDescription("More").performClick()
            compose.onNodeWithText("Split screen").performClick()
            compose.onNode(hasText("Session 1") and hasAnyAncestor(isDialog())).performClick()
            loaded(1)
            compose.onNodeWithContentDescription("Lock bottom pane").performClick()
            compose.onNodeWithContentDescription("Unlock bottom pane").assertExists()
            val reference = compose.runOnIdle { second!!.readingPosition.camera.position()!! }
            compose.onNodeWithTag("work").performTouchInput {
                swipe(Offset(centerX, height * .86f), Offset(centerX, height * .63f))
            }
            compose.onNodeWithContentDescription("Next page").performClick()
            compose.runOnIdle {
                assertEquals(reference, second!!.readingPosition.camera.position())
                assertTrue(second!!.strokes.isEmpty())
                assertTrue(primary!!.readingPosition.camera.position()!!.centreY > position.centreY)
            }
            compose.onNodeWithContentDescription("Close split screen").performClick()
            compose.onNodeWithContentDescription("New notebook").performScrollTo().performClick()
            compose.waitUntil(10000) { primary?.state?.value?.let { it.loaded && it.noteId !in ids } == true }
            val created = primary!!.state.value
            ids.add(created.noteId)
            assertEquals(NoteType.NOTEBOOK, created.type)
        } finally {
            compose.runOnUiThread { store.clear() }
            ids.forEach { OpenTabs.forget(it) }
            runBlocking { repo.deleteForever(ids) }
            source.delete()
        }
    }
}
