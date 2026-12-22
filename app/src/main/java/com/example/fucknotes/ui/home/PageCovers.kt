package com.example.fucknotes.ui.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import com.example.fucknotes.ServiceLocator
import com.example.fucknotes.data.db.ListedNote
import com.example.fucknotes.data.ink.InkCodec
import com.example.fucknotes.data.ink.InkStroke
import com.example.fucknotes.data.ink.PageSpec
import com.example.fucknotes.data.model.AttachmentType
import com.example.fucknotes.data.model.NoteType
import com.example.fucknotes.export.DocumentExporter
import com.example.fucknotes.media.MediaStore
import com.example.fucknotes.ui.common.Milestones
import com.example.fucknotes.ui.editor.ink.PageInkStore
import com.example.fucknotes.ui.editor.ink.drawPageImage
import com.example.fucknotes.ui.editor.ink.forDarkReader
import com.example.fucknotes.ui.editor.ink.inkThreads
import com.example.fucknotes.ui.editor.ink.previewScale
import com.example.fucknotes.ui.editor.ink.rasterisePage
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.File

/**
 * What a note's first page looks like, for the shelf: its pictures and its handwriting on a clear
 * ground, laid over the paper the tile draws. Made once per edit, away from the main thread, and
 * kept with the note's other page pictures.
 */
internal object PageCovers {
    private val memory = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private val blank: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())
    private val threads = inkThreads(2, "covers")

    private val versions = MutableStateFlow<Map<Long, Long>>(emptyMap())

    fun version(id: Long) = versions.value[id] ?: 0
    fun observeVersion(id: Long) = versions.map { it[id] ?: 0 }.distinctUntilChanged()

    /** Remote edits can carry the same timestamp, including edits made on two different devices. */
    fun invalidate(context: Context, id: Long) = synchronized(this) {
        PageInkStore(context, id).forgetCovers()
        memory.snapshot().keys.filter { it.startsWith("$id/") }.forEach { memory.remove(it) }
        synchronized(blank) { blank.removeAll { it.startsWith("$id/") } }
        versions.value = versions.value + (id to version(id) + 1)
    }

    private fun keyOf(note: ListedNote, dark: Boolean, version: Long) =
        "cover-${if (dark) "d" else "l"}-${note.updatedAt}_$version"

    fun ready(note: ListedNote, dark: Boolean, version: Long): Bitmap? =
        memory.get("${note.id}/${keyOf(note, dark, version)}")

    suspend fun load(context: Context, note: ListedNote, dark: Boolean, version: Long): Bitmap? {
        val name = keyOf(note, dark, version)
        val key = "${note.id}/$name"
        if (key in blank) return null
        ready(note, dark, version)?.let { return it }
        return withContext(threads) {
            val store = PageInkStore(context, note.id)
            val saved = store.read(name)
            val result = saved ?: runCatching { draw(context, note.id, store, dark) }.getOrNull()
            synchronized(this@PageCovers) {
                if (version != version(note.id)) return@synchronized null
                if (result == null) blank += key
                else {
                    if (saved == null) store.writeCover(name, result)
                    memory.put(key, result)
                }
                result
            }
        }
    }

    private suspend fun draw(context: Context, id: Long, store: PageInkStore, dark: Boolean): Bitmap? {
        val repo = ServiceLocator.notes(context)
        val note = repo.getNote(id)?.takeIf { !it.locked } ?: return null
        val spec = PageSpec.decode(note.pageFormat)
        if (note.type == NoteType.DRAWING) return canvas(InkCodec.decode(note.drawingJson), dark)
        if (note.type == NoteType.DOCUMENT) return DocumentExporter(context).cover(note, dark, 498)
        if (note.type != NoteType.NOTEBOOK) return null

        val images = repo.attachmentsForNote(id).filter {
            it.type == AttachmentType.IMAGE && it.pageIndex == 0 && it.pageWidth > 0 && it.pageHeight > 0
        }
        val picture = store.open(PageInkStore.keyOf(note.drawingJson), spec, dark)?.pages?.get(0)
            ?.let { store.read(it) }?.copy(Bitmap.Config.ARGB_8888, false)
        val ink = picture ?: InkCodec.parse(note.drawingJson).mapNotNull { dto ->
            InkCodec.open(dto)?.takeIf { (InkCodec.startOf(it.inputs) ?: Float.MAX_VALUE) < spec.heightDp }
        }.takeIf { it.isNotEmpty() }?.let { rasterisePage(it, 0, spec, previewScale(spec), dark) { true } }
        if (images.isEmpty()) return ink
        val scale = previewScale(spec)
        val page = Bitmap.createBitmap((spec.widthDp * scale).toInt(), (spec.heightDp * scale).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(page)
        canvas.save()
        canvas.scale(scale, scale)
        images.forEach { image ->
            runCatching { MediaStore.decodeImage(File(image.path), 1024) }.getOrNull()?.let {
                drawPageImage(canvas, image, it, spec, darkReader = dark)
                it.recycle()
            }
        }
        canvas.restore()
        ink?.let { canvas.drawBitmap(it, null, android.graphics.Rect(0, 0, page.width, page.height), null) }
        return page
    }

    /** An endless canvas has no first page: all of it, fitted to the tile. */
    private fun canvas(ink: List<InkStroke>, dark: Boolean): Bitmap? {
        val boxes = ink.mapNotNull { it.bounds }
        if (boxes.isEmpty()) return null
        val left = boxes.minOf { it.xMin } - 16f
        val top = boxes.minOf { it.yMin } - 16f
        val width = boxes.maxOf { it.xMax } + 16f - left
        val height = boxes.maxOf { it.yMax } + 16f - top
        val target = Bitmap.createBitmap(498, 704, Bitmap.Config.ARGB_8888)
        val scale = minOf(target.width / width, target.height / height, 2f)
        val transform = Matrix().apply {
            setTranslate(-left, -top)
            postScale(scale, scale)
            postTranslate((target.width - width * scale) / 2, 0f)
        }
        val canvas = Canvas(target).apply { concat(transform) }
        val renderer = CanvasStrokeRenderer.create()
        ink.forEach { renderer.draw(canvas, if (dark) it.forDarkReader() else it.stroke, transform) }
        return target
    }
}

/** The cover of [note], or null while there is none; an older one stays until the new one is made. */
@Composable
internal fun rememberCover(note: ListedNote, dark: Boolean): Bitmap? {
    val context = LocalContext.current.applicationContext
    val version by remember(note.id) { PageCovers.observeVersion(note.id) }
        .collectAsState(initial = PageCovers.version(note.id))
    var cover by remember(note.id, dark, version) { mutableStateOf(PageCovers.ready(note, dark, version)) }
    LaunchedEffect(note.id, note.updatedAt, note.locked, dark, version) {
        cover = if (note.locked) null else PageCovers.load(context, note, dark, version)
        Milestones.reach("cover")
    }
    return cover
}
