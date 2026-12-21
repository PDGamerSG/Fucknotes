package com.example.fucknotes

import android.app.Application
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fucknotes.data.db.AttachmentEntity
import com.example.fucknotes.data.ink.InkCodec
import com.example.fucknotes.data.ink.PageSpec
import com.example.fucknotes.data.model.AttachmentType
import com.example.fucknotes.data.model.InkTool
import com.example.fucknotes.ui.editor.EditorViewModel
import com.example.fucknotes.ui.editor.PagesSheet
import com.example.fucknotes.ui.theme.FucknotesTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class NotebookPagesTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun longPressMovesAndDeletesInkWithItsBackgroundButKeepsSharedFiles() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val repo = ServiceLocator.notes(app)
        val page = PageSpec(customWidth = 600f, customHeight = 400f)
        val files = List(2) { File.createTempFile("page-test", ".png", app.cacheDir) }
        val pixel = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        files.forEach { file -> file.outputStream().use { pixel.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        pixel.recycle()
        val images = files.mapIndexed { index, file ->
            AttachmentEntity(noteId = 0, path = file.absolutePath, type = AttachmentType.IMAGE,
                pageIndex = index, pageWidth = page.widthDp, pageHeight = page.heightDp)
        }
        val id = runBlocking { repo.createImportedNotebook("Page edit test", null, page, images) }
        val copy = runBlocking { checkNotNull(repo.duplicate(id)) }
        val store = ViewModelStore()
        lateinit var vm: EditorViewModel
        try {
            compose.runOnUiThread { vm = EditorViewModel(app, id); store.put("editor", vm) }
            compose.waitUntil(10_000) { vm.state.value.loaded && vm.state.value.attachments.size == 2 }
            val brush = InkCodec.brushFor(InkTool.PEN, 0xFF171B23.toInt(), 3f, 1f)
            val lines = listOf(60f, 490f).map { y ->
                Stroke(brush, MutableStrokeInputBatch().apply {
                    add(InputToolType.STYLUS, 20f, y, 0L)
                    add(InputToolType.STYLUS, 120f, y, 40L)
                })
            }
            compose.runOnUiThread { vm.commitStrokes(lines) }
            compose.setContent {
                val state by vm.state.collectAsState()
                FucknotesTheme {
                    PagesSheet(
                        pageCount = vm.pageCount, currentPage = 0, style = state.paperStyle,
                        paperColorArgb = 0, lineColorArgb = 0, spacingDp = 20f, page = page,
                        strokes = vm.strokes, attachments = state.attachments,
                        onGoToPage = {}, onDismiss = {}, onEdit = { vm.editPages(it) },
                    )
                }
            }
            fun firstPage() = compose.onNodeWithContentDescription("Page 1")
            fun storedY() = runBlocking {
                repo.inkOf(checkNotNull(repo.getNote(id))).map {
                    val bounds = checkNotNull(it.stroke.shape.computeBoundingBox())
                    (bounds.yMin + bounds.yMax) / 2f
                }
            }

            // Hold until it lifts, then carry it: page one goes to the second place and back.
            fun drag(from: String, right: Boolean, lands: Int) {
                compose.onNodeWithContentDescription(from).performTouchInput {
                    down(center)
                    advanceEventTime(700)
                    repeat(12) { moveBy(androidx.compose.ui.geometry.Offset((if (right) 1f else -1f) * width / 10f, 0f), 16) }
                    up()
                }
                compose.waitUntil(10_000) {
                    !vm.editingPages && vm.state.value.attachments.any { it.path == files[0].absolutePath && it.pageIndex == lands }
                }
                compose.waitForIdle()
            }
            drag("Page 1", right = true, lands = 1)
            assertEquals(460f, storedY()[0], 1f)
            drag("Page 2", right = false, lands = 0)
            assertEquals(60f, storedY()[0], 1f)

            firstPage().performTouchInput { longClick() }
            compose.waitUntil(5_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasSetTextAction()).performTextInput("2")
            compose.onNodeWithText("Move").performClick()
            compose.waitUntil(10_000) {
                !vm.editingPages && vm.state.value.attachments.any { it.path == files[0].absolutePath && it.pageIndex == 1 }
            }
            assertFalse(vm.canUndoInk)
            val moved = storedY()
            assertEquals(460f, moved[0], 1f)
            assertEquals(90f, moved[1], 1f)

            firstPage().performTouchInput { longClick() }
            compose.onNodeWithText("Delete page").performClick()
            compose.onNodeWithText("Cancel").performClick()
            assertEquals(2, vm.pageCount)
            firstPage().performTouchInput { longClick() }
            compose.onNodeWithText("Delete page").performClick()
            compose.onNodeWithText("Delete").performClick()
            compose.waitUntil(10_000) { !vm.editingPages && vm.pageCount == 1 }
            assertEquals(60f, storedY().single(), 1f)
            runBlocking {
                assertEquals(1, checkNotNull(repo.getNote(id)).pageCount)
                val image = repo.attachmentsForNote(id).single()
                assertEquals(files[0].absolutePath, image.path)
                assertEquals(0, image.pageIndex)
                assertEquals(2, repo.attachmentsForNote(copy).size)
                assertTrue(files[1].exists())
            }
        } finally {
            compose.runOnUiThread { store.clear() }
            runBlocking { repo.deleteForever(listOf(id, copy)) }
            files.forEach { it.delete() }
        }
    }
}
