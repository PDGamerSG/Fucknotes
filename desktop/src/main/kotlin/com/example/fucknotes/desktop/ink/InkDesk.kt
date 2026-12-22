package com.example.fucknotes.desktop.ink

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.example.fucknotes.sync.MediaRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image
import org.jetbrains.skia.Surface
import java.awt.FileDialog
import java.awt.Frame
import java.awt.KeyboardFocusManager
import java.awt.image.BufferedImage
import java.io.File
import kotlin.math.ceil
import kotlin.math.sqrt

/** What is open over the page. */
internal enum class InkPanel { PEN, TRAY, SHAPES, ERASER, PAPER, MORE, PAGES, GO_TO }

/** The slower things the tool bar and the keys ask for: files, the clipboard, and pictures made anew. */
internal class InkDesk(
    val ink: InkController,
    private val session: InkSession,
    private val scope: CoroutineScope,
    private val clipboard: InkClipboard = InkClipboard(),
) {
    var panel: InkPanel? by mutableStateOf(null)
        private set

    /** The middle of the button the panel belongs to, in pixels from the editor's left edge. */
    var anchor by mutableStateOf(0f)
        private set

    /** How wide the bar may be, in dp. */
    var barRoom by mutableStateOf(0f)

    /** Pictures added while the note is open, which are on the page before they are on disk. */
    private val fresh = mutableStateMapOf<String, ImageBitmap>()
    var stored: Map<String, ImageBitmap> by mutableStateOf(emptyMap())
    /** Pictures that have yet to come to this computer. */
    var awaited: Set<String> by mutableStateOf(emptySet())
    fun bitmap(ref: MediaRef): ImageBitmap? = fresh[ref.sha256] ?: stored[ref.sha256]

    fun toggle(wanted: InkPanel, at: Float = anchor) {
        panel = if (panel == wanted) null else wanted
        anchor = at
    }

    fun close() { panel = null }

    // Pictures

    fun choosePictures() {
        close()
        scope.launch {
            val window = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow as? Frame
            val dialog = FileDialog(window, "Add pictures", FileDialog.LOAD)
            dialog.isMultipleMode = true
            dialog.setFilenameFilter { _, name -> name.substringAfterLast('.').lowercase() in PictureFiles.Extensions }
            // Windows ignores the filter and reads patterns here instead; elsewhere this would be a file name.
            if (System.getProperty("os.name").startsWith("Windows")) dialog.file = PictureFiles.Extensions.joinToString(";") { "*.$it" }
            dialog.isVisible = true
            val files = dialog.files.toList()
            if (files.isNotEmpty()) insertFiles(files, null)
        }
    }

    fun insertFiles(files: List<File>, at: Offset?): Job = scope.launch {
        val pictures = withContext(Dispatchers.IO) { InkClipboard.pictures(files) }
        if (pictures.isEmpty()) ink.notice = "Only pictures can be put on a page"
        else insert(pictures, at)
    }

    fun insertDropped(pictures: List<ByteArray>, at: Offset): Job = scope.launch { insert(pictures, at) }

    /** Puts pictures on the page around [at], or in the middle of what is in sight. */
    suspend fun insert(pictures: List<ByteArray>, at: Offset?) {
        val added = ArrayList<MediaRef>()
        for (bytes in pictures) {
            val picture = withContext(Dispatchers.Default) { PictureFiles.import(bytes) } ?: continue
            val ref = store(picture) ?: continue
            val by = 20f * added.size
            added.add(ink.land(ref, picture.image.width, picture.image.height, at).let {
                if (by == 0f) it else PictureGeometry.laidOn(it, PictureGeometry.rectOf(it, ink.state.sheet).translate(by, by), ink.state.sheet)
            })
        }
        if (added.isEmpty()) { if (ink.notice == null) ink.notice = "This picture could not be read" }
        else ink.add(emptyList(), added)
    }

    private suspend fun store(picture: PictureBytes): MediaRef? = try {
        val shown = withContext(Dispatchers.Default) { picture.image.toComposeImageBitmap() }
        session.addPicture(picture.bytes, picture.extension).also { fresh[it.sha256] = shown }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        ink.notice = "The picture could not be saved"
        null
    }

    fun turnPicture() {
        val picture = ink.selection?.picture ?: return
        bake(picture, null, 1) { PictureGeometry.turned(it, ink.state.sheet) }
    }

    fun applyCrop() {
        val crop = ink.crop ?: return
        val picture = ink.selection?.picture ?: return
        if (crop == Rect(0f, 0f, 1f, 1f)) { ink.cancelCrop(); return }
        bake(picture, crop, 0) { PictureGeometry.cropped(it, crop) }
    }

    private fun bake(picture: MediaRef, crop: Rect?, turns: Int, place: (Rect) -> Rect) {
        val bitmap = bitmap(picture) ?: run { ink.notice = "This picture has not been downloaded yet"; return }
        scope.launch {
            val made = withContext(Dispatchers.Default) { PictureFiles.bake(Image.makeFromBitmap(bitmap.asSkiaBitmap()), crop, turns) }
                ?: run { ink.notice = "The picture could not be changed"; return@launch }
            val ref = store(made) ?: return@launch
            val sheet = ink.state.sheet
            val rect = place(PictureGeometry.rectOf(picture, sheet))
            ink.replace(picture, PictureGeometry.laidOn(picture.copy(sha256 = ref.sha256, extension = ref.extension), rect, sheet))
        }
    }

    // Clipboard

    fun copy(): Boolean {
        val chosen = ink.selection ?: return false
        val clip = ink.clip() ?: return false
        val pictures = chosen.pictures.mapNotNull { ref -> bitmap(ref)?.let { it to PictureGeometry.rectOf(ref, ink.state.sheet) } }
        if (clipboard.put(clip) { picture(chosen, pictures) }) return true
        ink.notice = "The clipboard is in use by another app"
        return false
    }

    fun cut() { if (copy()) ink.delete() }

    fun paste(): Job = scope.launch {
        when (val found = withContext(Dispatchers.IO) { clipboard.take() }) {
            is Pasted.Ink -> ink.paste(found.clip)
            is Pasted.Pictures -> insert(found.files, ink.hover?.let(ink.camera::toPage))
            null -> ink.notice = "There is nothing on the clipboard for a page"
        }
    }

    /** What other apps get: the selection on nothing, at twice its size unless that would be huge. */
    private fun picture(chosen: InkSelection, pictures: List<Pair<ImageBitmap, Rect>>): BufferedImage? {
        val box = chosen.bounds.inflate(4f)
        val scale = minOf(2f, sqrt(24_000_000f / (box.width * box.height)))
        return Surface.makeRasterN32Premul(ceil(box.width * scale).toInt().coerceAtLeast(1), ceil(box.height * scale).toInt().coerceAtLeast(1)).use { surface ->
            val canvas = surface.canvas
            canvas.scale(scale, scale)
            canvas.translate(-box.left, -box.top)
            for ((bitmap, rect) in pictures) Image.makeFromBitmap(bitmap.asSkiaBitmap()).use {
                canvas.drawImageRect(it, org.jetbrains.skia.Rect.makeXYWH(rect.left, rect.top, rect.width, rect.height))
            }
            paintStrokes(canvas, StrokeBlocks.Empty.with(chosen.strokes), box, dark = false)
            surface.makeImageSnapshot().toComposeImageBitmap().toAwtImage()
        }
    }
}
