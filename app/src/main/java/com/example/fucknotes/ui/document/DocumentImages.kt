package com.example.fucknotes.ui.document

import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.example.fucknotes.data.document.DocumentRepository
import com.example.fucknotes.media.MediaStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Decoded pictures of documents, by the hash of their bytes: the same picture in two notes, or on
 * the shelf and in the editor, is decoded once. Sizes go in steps, so dragging a picture larger
 * does not decode it on every frame. Bitmaps stay in software so a PDF canvas can take them too.
 */
internal object DocumentImages {
    private val memory = object : LruCache<String, Sized>((Runtime.getRuntime().maxMemory() / 6).coerceAtMost(96L * 1024 * 1024).toInt()) {
        override fun sizeOf(key: String, value: Sized) = value.image.width * value.image.height * 4
    }

    /** [edge] is what was asked for, which a small picture never reaches. */
    private class Sized(val image: ImageBitmap, val edge: Int)

    private val workers = Dispatchers.IO.limitedParallelism(3)

    suspend fun load(documents: DocumentRepository, sha256: String, maxPixels: Int): ImageBitmap? {
        val edge = step(maxPixels)
        memory.get(sha256)?.takeIf { it.edge >= edge }?.let { return it.image }
        return withContext(workers) {
            memory.get(sha256)?.takeIf { it.edge >= edge }?.let { return@withContext it.image }
            val file = documents.pictureFile(sha256) ?: return@withContext null
            try {
                MediaStore.decodeImage(file, edge).asImageBitmap().also { memory.put(sha256, Sized(it, edge)) }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                null
            } catch (_: OutOfMemoryError) {
                memory.evictAll()
                null
            }
        }
    }

    internal fun step(pixels: Int): Int {
        var edge = 256
        while (edge < pixels && edge < 4096) edge *= 2
        return edge
    }
}
