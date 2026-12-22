package com.example.fucknotes.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.v2.ScrollbarAdapter
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.fucknotes.desktop.ui.Empty
import com.example.fucknotes.desktop.ui.quietScrollbar
import com.example.fucknotes.sync.MediaRef
import com.example.fucknotes.sync.NoteDoc
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.jetbrains.skia.Image as SkiaImage
import kotlin.math.exp
import kotlin.math.floor

/** One line of a checklist, as Android stores it. The id is what an edit finds the line by. */
@Serializable
internal data class ChecklistRow(val id: String = java.util.UUID.randomUUID().toString(), val text: String, val checked: Boolean = false)

internal fun rowsOf(checklistJson: String): List<ChecklistRow> =
    runCatching { desktopJson.decodeFromString<List<ChecklistRow>>(checklistJson) }.getOrDefault(emptyList())
internal fun NoteDoc.checklist(): List<ChecklistRow> = if (locked) emptyList() else rowsOf(checklistJson)

/** Android reads a line only when all three fields are written out. */
internal fun encodeRows(rows: List<ChecklistRow>): String = checklistJson.encodeToString(rows)
private val checklistJson = kotlinx.serialization.json.Json { encodeDefaults = true }

internal class ReaderAssets(
    private val store: FileLocalStore? = null,
    private val prepared: Map<String, InkPage> = emptyMap(),
) {
    private val ink = InkRepository()
    private val photoCache = object : LinkedHashMap<String, ImageBitmap>(16, 0.75f, true) {
        private var bytes = 0L

        @Synchronized fun find(sha256: String): ImageBitmap? = get(sha256)

        @Synchronized fun keep(sha256: String, photo: ImageBitmap) {
            bytes += photo.width.toLong() * photo.height * 4
            put(sha256, photo)?.let { bytes -= it.width.toLong() * it.height * 4 }
            val rows = entries.iterator()
            while (bytes > 96L * 1024 * 1024 && rows.hasNext()) {
                val image = rows.next().value
                bytes -= image.width.toLong() * image.height * 4
                rows.remove()
            }
        }
    }
    val generation = store?.blobGeneration
    private val arriving = store?.arriving

    /** The files that have yet to come from the account, which is not the same as still being read. */
    @Composable
    fun awaited(): Set<String> = arriving?.collectAsState()?.value?.files.orEmpty()

    @Composable
    fun inkPage(note: NoteDoc): InkPage? {
        val value by produceState(prepared[note.uid], this, note) {
            value = prepared[note.uid] ?: withContext(Dispatchers.Default) { ink.page(note) }
        }
        return value
    }

    @Composable
    fun images(refs: List<MediaRef>): Map<String, ImageBitmap> {
        val generation = generation?.collectAsState()?.value
        val result by produceState(emptyMap<String, ImageBitmap>(), this, refs, generation) {
            val source = store ?: return@produceState
            value = withContext(Dispatchers.IO) {
                refs.mapNotNull { ref ->
                    try {
                        val bitmap = photoCache.find(ref.sha256) ?: source.blob(ref)?.let { file ->
                            SkiaImage.makeFromEncoded(file.readBytes()).toComposeImageBitmap().also { photoCache.keep(ref.sha256, it) }
                        }
                        bitmap?.let { ref.sha256 to it }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                }.toMap()
            }
        }
        return result
    }
}

internal val LocalMagnification = staticCompositionLocalOf<Flow<Float>> { emptyFlow() }

internal class ReaderZoom {
    var value by mutableFloatStateOf(1f)
        private set
    fun change(factor: Float) { value = (value * factor).coerceIn(0.2f, 5f) }
    fun reset() { value = 1f }
}

@Composable
internal fun ReadingEmpty(title: String, message: String, glyph: Glyph, modifier: Modifier = Modifier) = Empty(title, message, glyph, modifier)

/** Camera coordinates stay in world units across library updates and window resizes. */
private class Camera(private val measuredSize: () -> IntSize) {
    val viewport: IntSize get() = measuredSize()
    var origin by mutableStateOf<Offset?>(null)

    fun position(page: InkPage, scale: Float): Offset {
        val bounds = page.bounds
        val size = extent(scale)
        val initial = if (page.notebook) Offset(0f, 0f) else bounds.topLeft
        val p = origin ?: initial
        if (!page.notebook) return p
        val x = if (size.x >= bounds.width) (bounds.width - size.x) / 2 else p.x.coerceIn(0f, bounds.width - size.x)
        return Offset(x, p.y.coerceIn(0f, (bounds.height - size.y).coerceAtLeast(0f)))
    }

    fun extent(scale: Float) = Offset(viewport.width / scale, viewport.height / scale)
    fun view(page: InkPage, scale: Float): Rect {
        val start = position(page, scale)
        val end = start + extent(scale)
        return Rect(start.x, start.y, end.x, end.y)
    }

    fun scroll(page: InkPage, scale: Float, distance: Offset) {
        origin = position(page, scale) + distance / scale
        origin = position(page, scale)
    }
}

@Composable
internal fun InkReader(page: InkPage, night: Boolean, assets: ReaderAssets, zoom: ReaderZoom, modifier: Modifier) {
    val colors = LocalColors.current
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxWidth().padding(top = 15.dp).clip(RoundedCornerShape(0.dp))) {
        val viewport by rememberUpdatedState(with(density) { IntSize(maxWidth.roundToPx(), maxHeight.roundToPx()) })
        val camera = remember { Camera { viewport } }
        val fit = ((viewport.width - 58f * density.density).coerceAtLeast(100f) / page.page.width)
            .coerceAtMost(1.25f * density.density)
        fun scale() = fit * zoom.value
        val model by rememberUpdatedState(page)
        val zoomScale by rememberUpdatedState({ scale() })
        fun zoomAt(p: Offset, factor: Float) {
            val old = zoomScale()
            val world = camera.position(model, old) + p / old
            zoom.change(factor)
            val now = zoomScale()
            camera.origin = world - p / now
            camera.origin = camera.position(model, now)
        }
        val visibleImages by remember(page, fit) {
            derivedStateOf {
                val view = camera.view(page, scale()).inflate(150f)
                page.images.filter { it.rect.overlaps(view) }.map { it.ref }.distinctBy { it.sha256 }
            }
        }
        val images = assets.images(visibleImages)
        val awaited = assets.awaited()
        Canvas(Modifier.fillMaxSize()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type != PointerEventType.Scroll) continue
                        val change = event.changes.first()
                        val scroll = change.scrollDelta
                        if (event.keyboardModifiers.isCtrlPressed || event.keyboardModifiers.isMetaPressed) {
                            zoomAt(change.position, exp(-scroll.y * 0.12f))
                        } else {
                            camera.scroll(model, zoomScale(), scroll * (48f * density.density))
                        }
                        change.consume()
                    }
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.any { it.isConsumed }) break
                        val factor = event.calculateZoom()
                        if (factor != 1f) zoomAt(event.calculateCentroid(), factor)
                        val pan = event.calculatePan()
                        if (pan != Offset.Zero) camera.scroll(model, zoomScale(), -pan)
                        if (pan != Offset.Zero || factor != 1f) event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                }
            }) {
            val factor = scale()
            val view = camera.view(page, factor)
            clipRect {
                withTransform({
                    scale(factor, factor, Offset.Zero)
                    translate(-view.left, -view.top)
                }) {
                    with(page) { paint(view, factor, night, images, awaited) }
                }
            }
        }
        if (page.notebook) {
            val yAdapter = remember(page, fit) { camera.adapter(page, { scale() }, true) }
            val xAdapter = remember(page, fit) { camera.adapter(page, { scale() }, false) }
            VerticalScrollbar(yAdapter, Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(5.dp), style = quietScrollbar())
            HorizontalScrollbar(xAdapter, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(5.dp), style = quietScrollbar())
            val y = camera.position(page, scale()).y
            val center = camera.extent(scale()).y / 2
            val current = (floor((y + center) / page.page.height).toInt() + 1).coerceIn(1, page.pageCount)
            if (page.pageCount > 1) Text("$current / ${page.pageCount}", Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp)
                .background(colors.chrome, RoundedCornerShape(20.dp)).border(1.dp, colors.line, RoundedCornerShape(20.dp))
                .padding(horizontal = 13.dp, vertical = 5.dp), color = colors.muted, style = Type.small)
        }
    }
}

private fun Camera.adapter(page: InkPage, scale: () -> Float, vertical: Boolean): ScrollbarAdapter =
    object : ScrollbarAdapter {
        override val contentSize get() = ((if (vertical) page.bounds.height else page.bounds.width) * scale()).toDouble()
        override val viewportSize get() = (if (vertical) viewport.height else viewport.width).toDouble()
        override val scrollOffset: Double get() {
            val current = position(page, scale())
            return ((if (vertical) current.y else current.x).coerceAtLeast(0f) * scale()).toDouble()
        }
        override suspend fun scrollTo(scrollOffset: Double) {
            val current = position(page, scale())
            val world = (scrollOffset / scale()).toFloat()
            origin = if (vertical) Offset(current.x, world) else Offset(world, current.y)
        }
    }
