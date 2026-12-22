package com.example.fucknotes.document.ui.engine

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.ImageBitmap
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.ui.DocumentHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The pictures on the pages in sight, loaded when first drawn and dropped when long out of sight. */
internal class Pictures(private val host: DocumentHost, private val scope: CoroutineScope) {
    private class Entry(val pixels: Int) { val bitmap = mutableStateOf<ImageBitmap?>(null); var job: Job? = null }
    private val entries = object : LinkedHashMap<String, Entry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean = (size > KEPT).also { if (it) eldest?.value?.job?.cancel() }
    }

    /** Null until it is there; whoever asked while drawing is drawn again then. [scale] is pixels to the point. */
    fun get(image: ImageBlock, scale: Float): ImageBitmap? {
        val shown = maxOf(image.width / (image.cropRight - image.cropLeft).coerceAtLeast(0.05f), image.height / (image.cropBottom - image.cropTop).coerceAtLeast(0.05f)) * scale
        // In steps of two, so that zooming does not load the same picture again and again.
        var pixels = 256
        while (pixels < shown && pixels < MOST) pixels *= 2
        val known = entries[image.sha256]
        if (known != null && known.pixels >= pixels) return known.bitmap.value
        val entry = Entry(pixels).also { it.bitmap.value = known?.bitmap?.value }
        entries[image.sha256] = entry
        entry.job = scope.launch { host.loadImage(image.sha256, image.extension, pixels)?.let { entry.bitmap.value = it } ?: entries.remove(image.sha256, entry) }
        return entry.bitmap.value
    }

    private companion object { const val KEPT = 24; const val MOST = 4096 }
}
