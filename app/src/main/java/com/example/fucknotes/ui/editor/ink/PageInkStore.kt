package com.example.fucknotes.ui.editor.ink

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import com.example.fucknotes.data.ink.InkCodec
import com.example.fucknotes.data.ink.InkStroke
import com.example.fucknotes.data.ink.NotebookLayout
import com.example.fucknotes.data.ink.PageSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Pictures of finished pages, kept between openings of a note.
 *
 * Building ten thousand strokes takes seconds; a picture of the page being opened takes a few
 * milliseconds. So a note opens on its pictures and the strokes arrive behind them. Each file is
 * named after the ink it shows, so a picture can be missing but never wrong, and the list that
 * ties pages to files only counts for exactly the stored ink it was written for. It all lives in
 * the cache directory: Android may clear it, and the next opening simply builds it again.
 */
internal class PageInkStore(context: Context, noteId: Long) {
    @Serializable
    class Pictures(
        val key: String, val spec: String, val pages: Map<Int, String>,
        /** The page last read, at the exact zoom it was read at. */
        val sharpPage: Int = -1, val sharpScale: Float = 0f, val sharp: String = "",
    )

    private val dir = File(root(context), noteId.toString())

    fun open(key: String, spec: PageSpec, dark: Boolean): Pictures? = runCatching {
        Json.decodeFromString<Pictures>(list(dark).readText())
            .takeIf { it.key == key && it.spec == spec.encode() }
            ?.also { dir.setLastModified(System.currentTimeMillis()) }
    }.getOrNull()

    fun nameOf(page: Int, ink: List<InkStroke>, dark: Boolean): String {
        var hash = if (dark) 17L else 31L
        hash = hash * 1099511628211L + page
        for (stroke in ink) hash = (hash xor InkCodec.stamp(stroke)) * 1099511628211L
        return java.lang.Long.toHexString(hash) + "-" + ink.size
    }

    fun sharpName(name: String, scale: Float) = "$name@${(scale * 1000).toInt()}"

    fun read(name: String): Bitmap? {
        val file = File(dir, name).takeIf { it.isFile } ?: return null
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.HARDWARE }
        return runCatching { BitmapFactory.decodeFile(file.path, options) }.getOrNull()
    }

    /** One cover for light and one for dark; the one it replaces goes. */
    fun writeCover(name: String, bitmap: Bitmap) {
        dir.listFiles()?.filter { it.name.startsWith(name.substringBeforeLast('-')) && it.name != name }?.forEach { it.delete() }
        write(name, bitmap)
    }

    fun forgetCovers() {
        dir.listFiles()?.filter { it.name.startsWith("cover-") }?.forEach { it.delete() }
    }

    /** Written beside and moved into place, so a killed process never leaves half a picture. */
    fun write(name: String, bitmap: Bitmap) {
        val file = File(dir, name)
        if (file.exists()) return
        runCatching {
            dir.mkdirs()
            val part = File.createTempFile("page", ".part", dir)
            val saved = part.outputStream().buffered().use {
                if (Build.VERSION.SDK_INT >= 30) bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSLESS, 0, it)
                else bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            if (!saved || !part.renameTo(file)) part.delete()
        }
    }

    /**
     * Brings the pictures up to date with ink that was just stored. Only pages whose ink changed
     * are drawn; it runs outside the editor, so leaving a note does not wait for it.
     */
    fun publish(key: String, strokes: List<InkStroke>, spec: PageSpec, count: Int, dark: Boolean, readPage: Int, readScale: Float) {
        if (strokes.size < PageInkLayers.MIN_STROKES) return
        work.launch {
            val byPage = List(count) { ArrayList<InkStroke>() }
            for (ink in strokes) {
                val box = ink.bounds ?: continue
                val first = NotebookLayout.pageIndexAt(box.yMin, spec).coerceAtLeast(0)
                for (page in first..NotebookLayout.pageIndexAt(box.yMax, spec).coerceAtMost(count - 1)) byPage[page].add(ink)
            }
            val names = byPage.mapIndexed { page, ink -> nameOf(page, ink, dark) }
            names.mapIndexed { page, name ->
                async {
                    if (!File(dir, name).exists()) {
                        rasterisePage(byPage[page], page, spec, previewScale(spec), dark) { true }?.let { write(name, it); it.recycle() }
                    }
                }
            }.awaitAll()
            var sharp = ""
            if (readPage in 0 until count && readScale > 0f && readScale * spec.widthDp * readScale * spec.heightDp <= 8_000_000f) {
                sharp = sharpName(names[readPage], readScale)
                if (!File(dir, sharp).exists()) {
                    rasterisePage(byPage[readPage], readPage, spec, readScale, dark) { true }?.let { write(sharp, it); it.recycle() }
                }
            }
            val pages = names.withIndex().filter { File(dir, it.value).exists() }.associate { it.index to it.value }
            val text = Json.encodeToString(Pictures.serializer(), Pictures(key, spec.encode(), pages, readPage, readScale, sharp))
            runCatching {
                val part = File.createTempFile("list", ".part", dir)
                part.writeText(text)
                part.renameTo(list(dark))
            }
            // What neither the light nor the dark list mentions belongs to ink that is gone.
            val kept = listOf(true, false).flatMap { d ->
                runCatching { Json.decodeFromString<Pictures>(list(d).readText()) }.getOrNull()?.let { it.pages.values + it.sharp }.orEmpty()
            }.toSet()
            dir.listFiles()?.forEach { if (it.name !in kept && !it.name.startsWith("cover") && it.extension != "json" && it.extension != "part") it.delete() }
            prune()
        }
    }

    private fun list(dark: Boolean) = File(dir, if (dark) "dark.json" else "light.json")

    private fun prune() {
        val notes = dir.parentFile?.listFiles()?.sortedByDescending { it.lastModified() }.orEmpty()
        var total = 0L
        notes.forEach { note ->
            total += note.listFiles()?.sumOf { it.length() } ?: 0L
            if (total > MAX_BYTES && note != dir) note.deleteRecursively()
        }
    }

    companion object {
        private const val MAX_BYTES = 400L * 1024 * 1024
        private val work = CoroutineScope(SupervisorJob() + InkThreads)

        private fun root(context: Context) = File(context.cacheDir, "page-ink")

        fun keyOf(json: String) = "${json.length}:${json.hashCode()}"

        /** A note deleted for good takes its pictures with it. */
        fun forget(context: Context, ids: Collection<Long>) = ids.forEach { File(root(context), it.toString()).deleteRecursively() }
    }
}

/** Where a note's ink stands: still being built behind its pictures, or all there. */
internal class InkLoad(
    val loading: Boolean, val store: PageInkStore? = null, val pictures: PageInkStore.Pictures? = null,
    /** How many strokes came from storage; anything after them was written while they loaded. */
    val stored: Int = 0,
) {
    companion object { val Done = InkLoad(loading = false) }
}
