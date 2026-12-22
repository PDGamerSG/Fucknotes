package com.example.fucknotes.ui.editor.ink

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RectF
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import com.example.fucknotes.data.db.AttachmentEntity
import com.example.fucknotes.data.ink.NotebookLayout
import com.example.fucknotes.data.ink.PageSpec
import com.example.fucknotes.media.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Decoded page backgrounds, by path and size.
 *
 * A quarter of the heap rather than a fixed 32 MB: an imported PDF page at 2048 px is ~12 MB, so
 * the old cap held two pages and every scroll past a third re-decoded the first. The budget scales
 * with the device, and the cache is shared by the editor, the pages sheet and the shelf.
 */
private val imageCache = object : LruCache<String, Bitmap>(
    (Runtime.getRuntime().maxMemory() / 4).coerceIn(48L * 1024 * 1024, 512L * 1024 * 1024).toInt(),
) {
    override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
}

/** Decodes one picture into the cache, so it can be shown without a gap. */
internal suspend fun loadPageImage(path: String, maxEdge: Int = 2048): Bitmap? = withContext(Dispatchers.IO) {
    val key = "$path:$maxEdge"
    imageCache.get(key) ?: runCatching {
        MediaStore.decodeImage(File(path), maxEdge).also {
            it.prepareToDraw()
            imageCache.put(key, it)
        }
    }.getOrNull()
}

/** Only visible pages are decoded; a long PDF never allocates a bitmap for every page. */
@Composable
internal fun rememberPageImages(
    attachments: List<AttachmentEntity>, maxEdge: Int = 2048,
    /** Of these pictures, the files that have yet to come. One is decoded as soon as it leaves this set. */
    awaited: Set<String> = rememberAwaited(attachments),
): Map<Long, Bitmap> {
    val images by produceState<Map<Long, Bitmap>>(emptyMap(), attachments, maxEdge, awaited) {
        // Publish the visible page immediately. A fling can change the band before all its
        // neighbours decode, so never hold a cache hit back behind a slow file.
        val ready = mutableMapOf<Long, Bitmap>()
        val missing = attachments.filter { image ->
            if (image.path in awaited) return@filter false
            val hit = imageCache.get("${image.path}:$maxEdge")
            if (hit != null) ready[image.id] = hit
            hit == null
        }
        value = ready.toMap()
        for (image in missing) {
            val bitmap = loadPageImage(image.path, maxEdge) ?: continue
            ready[image.id] = bitmap
            value = ready.toMap()
        }
    }
    return images
}

@Composable
internal fun PageImages(
    attachments: List<AttachmentEntity>,
    camera: InkCamera,
    page: PageSpec,
    notebook: Boolean,
    darkReader: Boolean = false,
    /** The picture under the hand, as it looks this frame; it stands in for its stored self. */
    held: () -> AttachmentEntity? = { null },
) {
    val byPage = remember(attachments) {
        attachments.filter { it.pageIndex != null && it.pageWidth > 0 && it.pageHeight > 0 }
            .groupBy { it.pageIndex!! }
    }
    if (byPage.isEmpty()) return
    val band by remember(camera, page, notebook) {
        derivedStateOf {
            if (!notebook) 0..0 else {
                val bounds = camera.visibleWorldBounds(camera.viewportWidthPx, camera.viewportHeightPx)
                val start = NotebookLayout.pageIndexAt(bounds.top, page).coerceAtLeast(0)
                val end = NotebookLayout.pageIndexAt(bounds.bottom, page).coerceAtLeast(start)
                start..end
            }
        }
    }
    val heldId by remember(held) { derivedStateOf { held()?.id } }
    val near = remember(byPage, band, heldId) {
        buildList {
            for (i in band) addAll(byPage[i].orEmpty())
            addAll(byPage[band.last + 1].orEmpty())
            addAll(byPage[band.first - 1].orEmpty())
            // Carried far from the page it is stored on, it still has to be drawn.
            if (heldId != null && none { it.id == heldId }) attachments.firstOrNull { it.id == heldId }?.let(::add)
        }
    }
    // At overview zoom a viewport can show dozens of pages. Decode at a matching resolution.
    val edge by remember(camera, page, notebook) {
        derivedStateOf {
            val pixels = maxOf(page.widthDp, page.heightDp) * camera.scale
            when {
                !notebook || pixels > 1024f -> 2048
                pixels > 512f -> 1024
                else -> 512
            }
        }
    }
    val awaited = rememberAwaited(near)
    val bitmaps = rememberPageImages(near, edge, awaited)
    Canvas(Modifier.fillMaxSize()) {
        val bounds = camera.visibleWorldBounds(size.width, size.height)
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            native.save()
            native.concat(camera.worldToScreen())
            val moving = held()
            near.forEach { stored ->
                val image = moving?.takeIf { it.id == stored.id } ?: stored
                val top = NotebookLayout.topOf(image.pageIndex ?: 0, page) + image.pageY
                if (!bounds.overlaps(image.pageX, top, image.pageX + image.pageWidth, top + image.pageHeight)) return@forEach
                if (image.path in awaited) drawAwaitedImage(native, image, page, notebook, darkReader)
                else bitmaps[image.id]?.let { bitmap -> drawPageImage(native, image, bitmap, page, notebook, darkReader) }
            }
            native.restore()
        }
    }
}

internal fun drawPageImage(
    canvas: Canvas,
    image: AttachmentEntity,
    bitmap: Bitmap,
    page: PageSpec,
    notebook: Boolean = true,
    darkReader: Boolean = false,
) {
    val top = if (notebook) NotebookLayout.topOf(image.pageIndex ?: 0, page) else 0f
    canvas.save()
    if (notebook) canvas.clipRect(0f, top, page.widthDp, top + page.heightDp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    if (darkReader) paint.colorFilter = ColorMatrixColorFilter(ColorMatrix(NightPalette.imageMatrix))
    canvas.drawBitmap(
        bitmap,
        null,
        RectF(image.pageX, top + image.pageY,
            image.pageX + image.pageWidth, top + image.pageY + image.pageHeight),
        paint,
    )
    canvas.restore()
}
