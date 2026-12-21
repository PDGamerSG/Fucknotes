package com.example.fucknotes

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fucknotes.data.db.AttachmentEntity
import com.example.fucknotes.data.model.FingerInputMode
import com.example.fucknotes.data.model.InkTool
import com.example.fucknotes.data.model.NoteType
import com.example.fucknotes.ui.editor.EditorChrome
import com.example.fucknotes.ui.editor.EditorViewModel
import com.example.fucknotes.ui.editor.InkEditor
import com.example.fucknotes.ui.editor.PictureActions
import com.example.fucknotes.ui.editor.ink.Grip
import com.example.fucknotes.ui.editor.ink.InkCamera
import com.example.fucknotes.ui.editor.ink.PictureEditState
import com.example.fucknotes.ui.editor.ink.PictureGeometry
import com.example.fucknotes.ui.editor.ink.Sheet
import com.example.fucknotes.ui.editor.ink.toScreen
import com.example.fucknotes.ui.theme.FucknotesTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/** An imported picture arrives selected, and is sized, moved, turned, cropped and undone by hand. */
@RunWith(AndroidJUnit4::class)
class PictureEditTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
    private val repo by lazy { ServiceLocator.notes(app) }
    private val store = ViewModelStore()
    private val camera = InkCamera(1f)
    private val pictures = PictureEditState()
    private lateinit var vm: EditorViewModel
    private lateinit var source: File
    private var id = 0L
    private var strokesDrawn = 0

    @Before fun open() {
        source = File.createTempFile("picture-test", ".png", app.cacheDir)
        // Red on the left, blue on the right: a turn or a crop shows in the colours.
        val bitmap = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888)
        for (x in 0 until 400) for (y in 0 until 200) bitmap.setPixel(x, y, if (x < 200) Color.RED else Color.BLUE)
        source.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        id = runBlocking { repo.createNote(NoteType.NOTEBOOK, null, "Picture edit test") }
        compose.runOnUiThread { vm = EditorViewModel(app, id); store.put("editor", vm) }
        compose.waitUntil(10_000) { vm.state.value.loaded && !vm.inkLoad.loading }
        compose.setContent {
            val state by vm.state.collectAsState()
            FucknotesTheme {
                InkEditor(
                    state = state.copy(fingerInputMode = FingerInputMode.HAND, tool = InkTool.PEN),
                    strokes = { vm.strokes }, camera = camera, canUndo = vm.canUndoInk, canRedo = vm.canRedoInk,
                    pageCount = { vm.pageCount }, onStrokesFinished = { strokesDrawn += it.size }, onErase = {}, onToggleEraser = {},
                    onUndo = vm::undo, onRedo = vm::redo, onSelectPen = {}, onEditPen = { _, _, _ -> }, onSelectTool = {},
                    onFingerInputMode = {}, onToggleZoomLock = {}, chrome = EditorChrome.FULL, onCycleChrome = {},
                    onAppendPage = { 0 }, onBack = {}, onPages = {}, attachments = state.attachments, playingPath = null,
                    onPlayAttachment = {}, onRemoveAttachment = {}, onMore = {}, modifier = Modifier.fillMaxSize(),
                    pictures = pictures,
                    pictureActions = PictureActions(
                        onChange = vm::changePicture,
                        onCrop = { image, part, done -> vm.cropPicture(image, part, done) },
                        onTurn = { image, done -> vm.turnPicture(image, done) },
                        onDuplicate = { image, done -> vm.duplicatePicture(image, done) },
                        onRemove = vm::removePicture,
                    ),
                )
            }
        }
        compose.waitForIdle()
        compose.runOnUiThread { vm.attachImage(Uri.fromFile(source), 0, camera.centre(), camera.view(), pictures::select) }
        compose.waitUntil(10_000) { pictures.active }
        compose.waitForIdle()
    }

    @After fun close() {
        compose.runOnUiThread { store.clear() }
        runBlocking { repo.deleteForever(listOf(id)) }
        source.delete()
    }

    private fun sheet() = Sheet(vm.state.value.page, true, vm.pageCount)
    private fun shown() = vm.state.value.attachments.single()
    private fun stored() = runBlocking { repo.attachmentsForNote(id) }
    private fun at(image: AttachmentEntity, grip: Grip) = grip.on(camera.toScreen(PictureGeometry.rectOf(image, sheet())))

    private fun send(tool: Int, action: Int, start: Long, time: Long, point: Offset) {
        val properties = MotionEvent.PointerProperties().apply { id = 0; toolType = tool }
        val coords = MotionEvent.PointerCoords().apply { x = point.x; y = point.y; pressure = if (action == MotionEvent.ACTION_UP) 0f else 0.6f }
        val event = MotionEvent.obtain(start, time, action, 1, arrayOf(properties), arrayOf(coords), 0, 0, 1f, 1f, 0, 0,
            if (tool == MotionEvent.TOOL_TYPE_STYLUS) InputDevice.SOURCE_STYLUS else InputDevice.SOURCE_TOUCHSCREEN, 0)
        try { compose.runOnUiThread { compose.activity.window.decorView.dispatchTouchEvent(event) } } finally { event.recycle() }
    }

    private fun drag(from: Offset, by: Offset, tool: Int = MotionEvent.TOOL_TYPE_FINGER, holdMs: Long = 0) {
        val start = SystemClock.uptimeMillis()
        send(tool, MotionEvent.ACTION_DOWN, start, start, from)
        if (holdMs > 0) { compose.mainClock.advanceTimeBy(holdMs); compose.waitForIdle() }
        for (i in 1..8) send(tool, MotionEvent.ACTION_MOVE, start, start + holdMs + i * 12L, from + by * (i / 8f))
        send(tool, MotionEvent.ACTION_UP, start, start + holdMs + 110L, from + by)
        compose.waitForIdle()
    }

    private fun savedAs(check: (List<AttachmentEntity>) -> Boolean) = compose.waitUntil(10_000) { check(stored()) }

    @Test fun cornerResizesDragMovesAndUndoBringsItBack() {
        val first = shown()
        assertEquals(first, pictures.selected)
        assertEquals(2f, first.pageWidth / first.pageHeight, 0.02f)
        assertTrue(first.pageWidth < vm.state.value.page.widthDp * 0.7f)

        drag(at(first, Grip.BOTTOM_RIGHT), Offset(-first.pageWidth * camera.scale / 2, -first.pageHeight * camera.scale / 2))
        val smaller = shown()
        assertEquals(first.pageWidth / 2, smaller.pageWidth, 2f)
        assertEquals(2f, smaller.pageWidth / smaller.pageHeight, 0.02f)
        assertEquals(first.pageX, smaller.pageX, 0.1f)

        // The pen carries it too, and leaves no ink.
        drag(at(smaller, Grip.MOVE), Offset(0f, 60f * camera.scale), MotionEvent.TOOL_TYPE_STYLUS)
        val moved = shown()
        assertEquals(smaller.pageY + 60f, moved.pageY, 1f)
        assertEquals(smaller.pageWidth, moved.pageWidth, 0.1f)
        assertEquals(0, strokesDrawn)
        savedAs { it.single() == moved }

        compose.runOnUiThread { vm.undo() }
        assertEquals(smaller, shown())
        compose.runOnUiThread { vm.undo() }
        assertEquals(first, shown())
        compose.waitForIdle()
        assertEquals(first, pictures.selected)
        compose.runOnUiThread { vm.redo() }
        savedAs { it.single() == smaller }
    }

    @Test fun penBesideThePictureWritesAndHoldingThePictureLiftsItAgain() {
        val image = shown()
        val below = at(image, Grip.BOTTOM) + Offset(0f, 90f * camera.density)
        drag(below, Offset(120f, 0f), MotionEvent.TOOL_TYPE_STYLUS)
        compose.waitUntil(5_000) { strokesDrawn == 1 }
        assertFalse(pictures.active)

        // A resting palm right after writing must not lift it.
        drag(at(image, Grip.MOVE), Offset(0f, 0f), holdMs = 700)
        assertFalse(pictures.active)

        SystemClock.sleep(1_600)
        drag(at(image, Grip.MOVE), Offset(0f, 40f * camera.scale), holdMs = 700)
        assertTrue(pictures.active)
        assertEquals(image.pageY + 40f, shown().pageY, 1f)

        // A finger tap on the page puts it down.
        drag(at(shown(), Grip.BOTTOM) + Offset(0f, 90f * camera.density), Offset.Zero)
        assertFalse(pictures.active)
    }

    @Test fun turnCropDuplicateAndDelete() {
        // Half the size, so that turned upright it still fits a wide screen.
        drag(at(shown(), Grip.BOTTOM_RIGHT), Offset(-shown().pageWidth * camera.scale / 2, -shown().pageHeight * camera.scale / 2))
        val first = shown()
        compose.onNodeWithContentDescription("Rotate picture").performClick()
        compose.waitUntil(10_000) { shown().path != first.path }
        compose.waitForIdle()
        val turned = shown()
        assertEquals(first.pageWidth, turned.pageHeight, 0.5f)
        // Clockwise: the red left half is now the top.
        assertColours(turned, top = Color.RED, bottom = Color.BLUE)

        compose.onNodeWithContentDescription("Crop").performClick()
        compose.waitForIdle()
        drag(at(turned, Grip.BOTTOM), Offset(0f, -turned.pageHeight * camera.scale / 2 - 8f))
        assertTrue(pictures.crop!!.bottom < 0.52f)
        assertEquals(turned, shown())
        compose.onNodeWithContentDescription("Crop picture").performClick()
        compose.waitUntil(10_000) { shown().path != turned.path }
        compose.waitForIdle()
        assertNull(pictures.crop)
        val cropped = shown()
        assertTrue(abs(cropped.pageHeight - turned.pageHeight / 2) < 6f)
        assertColours(cropped, top = Color.RED, bottom = Color.RED)

        compose.onNodeWithContentDescription("Duplicate picture").performClick()
        compose.waitUntil(10_000) { vm.state.value.attachments.size == 2 && pictures.selected?.id != cropped.id }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Delete picture").performClick()
        savedAs { it.size == 1 }
        assertTrue(File(cropped.path).exists())

        // Every step comes back, with its file.
        repeat(4) { compose.runOnUiThread { vm.undo() } }
        savedAs { it.singleOrNull() == first }
        assertTrue(File(first.path).exists())

        // Closing the note deletes only the files nothing shows.
        compose.runOnUiThread { store.clear() }
        compose.waitUntil(10_000) { !File(turned.path).exists() && !File(cropped.path).exists() }
        assertTrue(File(first.path).exists())
    }

    private fun assertColours(image: AttachmentEntity, top: Int, bottom: Int) {
        val bitmap = android.graphics.BitmapFactory.decodeFile(image.path)
        fun near(expected: Int, y: Int) {
            val got = bitmap.getPixel(bitmap.width / 2, y)
            assertTrue("$y", abs(Color.red(got) - Color.red(expected)) < 24 && abs(Color.blue(got) - Color.blue(expected)) < 24)
        }
        near(top, bitmap.height / 8)
        near(bottom, bitmap.height * 7 / 8)
        bitmap.recycle()
    }
}
