package com.example.fucknotes.desktop.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import com.example.fucknotes.desktop.InkRepository
import com.example.fucknotes.desktop.LocalColors
import com.example.fucknotes.desktop.NoteHead
import com.example.fucknotes.desktop.PageSize
import com.example.fucknotes.desktop.digest
import com.example.fucknotes.desktop.interfaceFont
import com.example.fucknotes.desktop.isInk
import com.example.fucknotes.desktop.edit.nightPaper
import com.example.fucknotes.desktop.night
import com.example.fucknotes.desktop.rowsOf
import com.example.fucknotes.desktop.writeAtomically
import com.example.fucknotes.document.DocumentCodec
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.sync.NoteDoc
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.roundToInt

/**
 * Small pictures of first pages. Drawing one means reading the whole note, so each is kept on disk
 * under the note's version and drawn again only when that changes. Locked notes never get one.
 */
internal class Covers(
    private val folder: Path?,
    private val images: suspend (NoteDoc) -> Map<String, ImageBitmap>,
    /** Counts up when a picture arrives from another device. */
    private val arrivals: StateFlow<Long>,
    private val read: suspend (String) -> NoteDoc?,
) {
    private val ink = InkRepository()
    private val text by lazy { TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr, cacheSize = 0) }
    private val turn = Semaphore(2)
    private val ready = object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>) = size > 160
    }

    @Composable
    fun of(note: NoteHead): ImageBitmap? {
        val night = note.night(LocalColors.current.dark)
        val key = if (note.locked) null else key(note, night)
        val cover by produceState(key?.let(::recall), this, key) {
            if (key == null) { value = null; return@produceState }
            recall(key)?.let { value = it; return@produceState }
            // A note being written changes every moment. The last cover will do until it rests.
            if (value != null) delay(SETTLE_MS)
            while (true) {
                val seen = arrivals.value
                val drawn = load(note, key, night) ?: break
                value = drawn.image
                if (drawn.complete) break
                arrivals.first { it != seen }
            }
        }
        return cover
    }

    private class Drawn(val image: ImageBitmap, val complete: Boolean)

    private fun recall(key: String) = synchronized(ready) { ready[key] }
    private fun remember(key: String, cover: ImageBitmap) = synchronized(ready) { ready[key] = cover }

    private suspend fun load(note: NoteHead, key: String, night: Boolean): Drawn? = turn.withPermit {
        withContext(Dispatchers.IO) {
            recall(key)?.let { return@withContext Drawn(it, true) }
            val file = folder?.resolve("$key.png")
            try {
                val stored = file?.takeIf(Files::isRegularFile)
                    ?.let { runCatching { Image.makeFromEncoded(Files.readAllBytes(it)).toComposeImageBitmap() }.getOrNull() }
                if (stored != null) return@withContext Drawn(stored, true).also { remember(key, stored) }
                val doc = read(note.uid)?.takeUnless { it.locked } ?: return@withContext null
                ensureActive()
                val pictures = images(doc)
                val cover = draw(doc, night, pictures)
                val complete = doc.media.none { it.pageIndex == 0 && it.type == "IMAGE" && it.sha256 !in pictures }
                if (complete) {
                    remember(key, cover)
                    if (file != null) store(file, note.uid, cover)
                }
                Drawn(cover, complete)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun store(file: Path, uid: String, cover: ImageBitmap) {
        val png = Image.makeFromBitmap(cover.asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG) ?: return
        Files.createDirectories(file.parent)
        val own = prefix(uid)
        val night = file.fileName.toString().substringAfterLast('-')
        Files.newDirectoryStream(file.parent, "$own-*-$night").use { old -> old.forEach { Files.deleteIfExists(it) } }
        writeAtomically(file, png.bytes)
    }

    /** Drops covers of notes that are gone, changed or locked since. */
    suspend fun tidy(notes: List<NoteHead>) = withContext(Dispatchers.IO) {
        val folder = folder?.takeIf(Files::isDirectory) ?: return@withContext
        val valid = notes.filterNot { it.locked }.flatMapTo(HashSet()) { listOf("${key(it, true)}.png", "${key(it, false)}.png") }
        Files.newDirectoryStream(folder).use { files -> files.filter { it.fileName.toString() !in valid }.forEach { runCatching { Files.delete(it) } } }
    }

    private fun prefix(uid: String) = digest(uid.toByteArray()).take(20)
    private fun key(note: NoteHead, night: Boolean) = "${prefix(note.uid)}-${digest(note.stamp.toByteArray()).take(16)}-${if (night) "d" else "l"}"

    fun draw(note: NoteDoc, night: Boolean, pictures: Map<String, ImageBitmap>): ImageBitmap {
        val page = if (note.isInk) ink.page(note) else null
        val size = if (page?.notebook == true) page.page else if (note.type == "DOCUMENT") documentPage(note) else PageSize(PLAIN_WIDTH, PLAIN_HEIGHT)
        val scale = WIDTH / size.width
        val bitmap = ImageBitmap(WIDTH.toInt(), (size.height * scale).roundToInt().coerceIn(1, 1200))
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap), Size(bitmap.width.toFloat(), bitmap.height.toFloat())) {
            when {
                page == null -> withTransform({ scale(scale, scale, Offset.Zero) }) { writing(note, size, night) }
                page.notebook -> withTransform({ scale(scale, scale, Offset.Zero) }) {
                    with(page) { paint(Rect(0f, 0f, size.width, size.height), scale, night, pictures) }
                }
                else -> {
                    // A canvas has no first page: show all of it.
                    val all = page.bounds
                    val fit = minOf(this.size.width / all.width, this.size.height / all.height)
                    val view = Rect(Offset(all.center.x - this.size.width / fit / 2, all.center.y - this.size.height / fit / 2), this.size / fit)
                    withTransform({ scale(fit, fit, Offset.Zero); translate(-view.left, -view.top) }) { with(page) { paint(view, fit, night, pictures) } }
                }
            }
        }
        return bitmap
    }

    private fun documentPage(note: NoteDoc): PageSize = document(note)?.setup?.let { PageSize(it.width, it.height) } ?: PageSize(595f, 842f)
    private fun document(note: NoteDoc): RichDocument? = runCatching { DocumentCodec.decode(note.documentJson) }.getOrNull()

    private fun DrawScope.writing(note: NoteDoc, page: PageSize, night: Boolean) {
        val paper = if (night) nightPaper(note.appearance) else if (note.type != "DOCUMENT" && note.colorArgb != 0) Color(note.colorArgb) else Color.White
        val ink = if (night) Color(0xffDDDDE6) else Color(0xff2A2933)
        drawRect(paper, size = Size(page.width, page.height))
        fun line(text: String, x: Float, y: Float, size: Float, bold: Boolean = false, color: Color = ink): Float {
            val width = (page.width - x - (if (note.type == "DOCUMENT") x else 22f)).toInt().coerceAtLeast(40)
            val lines = this@Covers.text.measure(text.take(1200), TextStyle(fontFamily = interfaceFont, fontSize = size.sp, lineHeight = (size * 1.42f).sp,
                fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal), constraints = Constraints(maxWidth = width))
            drawText(lines, color, Offset(x, y))
            return y + lines.size.height
        }
        when (note.type) {
            "CHECKLIST" -> {
                var y = 24f
                for (row in rowsOf(note.checklistJson)) {
                    if (y > page.height) break
                    val quiet = if (row.checked) ink.copy(alpha = 0.45f) else ink
                    drawRoundRect(quiet, Offset(24f, y + 3f), Size(13f, 13f), androidx.compose.ui.geometry.CornerRadius(3.5f), style = Stroke(1.4f))
                    if (row.checked) {
                        drawLine(quiet, Offset(27f, y + 10f), Offset(30f, y + 13f), 1.6f)
                        drawLine(quiet, Offset(30f, y + 13f), Offset(34.5f, y + 6.5f), 1.6f)
                    }
                    y = line(row.text, 47f, y, 14f, color = quiet) + 7f
                }
            }
            "DOCUMENT" -> {
                val document = document(note) ?: return
                var y = document.setup.marginTop
                for (block in document.blocks) {
                    if (y > page.height) break
                    if (block !is Paragraph) continue
                    val size = when (block.format.style) { "Title" -> 28f; "Heading 1" -> 20f; "Heading 2" -> 16f; "Heading 3" -> 13f; else -> 11f }
                    y = line(block.text.replace('\uFFFC', ' ').ifEmpty { " " }, document.setup.marginLeft, y, size, bold = size in 13f..20f) + 7f
                }
            }
            else -> line(note.body.take(1200), 24f, 24f, 14f)
        }
    }

    companion object {
        /** Wide enough for the grid on a dense screen. */
        private const val WIDTH = 320f
        private const val PLAIN_WIDTH = 300f
        private const val PLAIN_HEIGHT = 400f
        private const val SETTLE_MS = 1_500L
    }
}
