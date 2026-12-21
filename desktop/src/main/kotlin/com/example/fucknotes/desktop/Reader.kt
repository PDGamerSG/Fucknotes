package com.example.fucknotes.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.Image
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.v2.ScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import kotlin.math.roundToInt

@Serializable
internal data class ChecklistRow(val text: String, val checked: Boolean = false)
internal fun NoteDoc.checklist(): List<ChecklistRow> = if (locked) emptyList() else
    runCatching { desktopJson.decodeFromString<List<ChecklistRow>>(checklistJson) }.getOrDefault(emptyList())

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
internal fun NoteReader(note: NoteDoc?, assets: ReaderAssets, zoom: ReaderZoom, modifier: Modifier = Modifier) {
    val colors = LocalColors.current
    Column(modifier.fillMaxHeight().background(colors.desk)) {
        if (note == null) {
            ReadingEmpty("Choose a note", "Select a note from the list to read it here.", Glyph.NOTE, Modifier.fillMaxSize())
            return@Column
        }
        val night = note.night(colors.dark)
        Row(
            Modifier.fillMaxWidth().height(66.dp).background(colors.chrome).padding(horizontal = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(note.firstTitle, style = MaterialTheme.typography.titleLarge, color = colors.text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(note.kindLabel(), style = MaterialTheme.typography.bodySmall, color = colors.muted)
            }
            if (!note.locked) ZoomControls(zoom)
        }
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
        if (note.locked) {
            ReadingEmpty("Locked. Open it on your phone or tablet.", "", Glyph.LOCK, Modifier.fillMaxSize())
        } else {
            key(note.uid) {
                val magnification = LocalMagnification.current
                LaunchedEffect(zoom, magnification) { magnification.collect { zoom.change(it) } }
                if (note.isInk) {
                    val page = assets.inkPage(note)
                    if (page == null) {
                        ReadingEmpty("Opening note…", "", Glyph.NOTE, Modifier.fillMaxSize())
                    } else {
                        InkReader(page, night, assets, zoom, Modifier.weight(1f))
                        val attachments = note.media.filter { it.pageIndex == null }
                        if (attachments.isNotEmpty()) {
                            Column(Modifier.fillMaxWidth().heightIn(max = 210.dp).background(colors.chrome)
                                .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp)) {
                                Attachments(attachments, assets, night)
                            }
                        }
                    }
                } else TextReader(note, night, assets, zoom)
            }
        }
    }
}

@Composable
internal fun ReadingEmpty(title: String, message: String, glyph: Glyph, modifier: Modifier = Modifier) {
    val c = LocalColors.current
    Box(modifier.padding(20.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Box(Modifier.size(44.dp).background(c.selected, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
                GlyphIcon(glyph, c.accent)
            }
            Text(title, style = MaterialTheme.typography.titleMedium, color = c.text)
            if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall, color = c.muted,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

@Composable
private fun ZoomControls(zoom: ReaderZoom) {
    val colors = LocalColors.current
    Row(Modifier.border(1.dp, colors.line, RoundedCornerShape(9.dp)), verticalAlignment = Alignment.CenterVertically) {
        ZoomButton("Zoom out", Glyph.MINUS) { zoom.change(1f / 1.2f) }
        Box(Modifier.width(52.dp).height(30.dp).clickable(role = Role.Button, onClickLabel = "Reset zoom") { zoom.reset() },
            contentAlignment = Alignment.Center) {
            Text("${(zoom.value * 100).roundToInt()}%", style = MaterialTheme.typography.bodySmall, color = colors.text)
        }
        ZoomButton("Zoom in", Glyph.PLUS) { zoom.change(1.2f) }
    }
}

@Composable
private fun ZoomButton(label: String, glyph: Glyph, action: () -> Unit) {
    Box(Modifier.size(31.dp).clickable(role = Role.Button, onClick = action)
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        GlyphIcon(glyph, LocalColors.current.muted)
    }
}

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
private fun InkReader(page: InkPage, night: Boolean, assets: ReaderAssets, zoom: ReaderZoom, modifier: Modifier) {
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
                    with(page) { paint(view, factor, night, images) }
                }
            }
        }
        if (page.notebook) {
            val yAdapter = remember(page, fit) { camera.adapter(page, { scale() }, true) }
            val xAdapter = remember(page, fit) { camera.adapter(page, { scale() }, false) }
            VerticalScrollbar(yAdapter, Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(5.dp))
            HorizontalScrollbar(xAdapter, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(5.dp))
            val y = camera.position(page, scale()).y
            val center = camera.extent(scale()).y / 2
            val current = (floor((y + center) / page.page.height).toInt() + 1).coerceIn(1, page.pageCount)
            Text("$current / ${page.pageCount}", Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp)
                .background(colors.chrome, RoundedCornerShape(20.dp)).border(1.dp, colors.line, RoundedCornerShape(20.dp))
                .padding(horizontal = 13.dp, vertical = 5.dp), color = colors.muted, style = MaterialTheme.typography.bodySmall)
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

@Composable
private fun TextReader(note: NoteDoc, night: Boolean, assets: ReaderAssets, zoom: ReaderZoom) {
    val text = if (night) Color(0xffE8E8EF) else Color(0xff1B1B1F)
    val paper = if (night) Color.Black else Color(note.colorArgb.takeIf { it != 0 } ?: 0xffFFFFFF.toInt())
    val scroll = rememberScrollState()
    val annotation = if (note.drawingJson.isNotBlank()) assets.inkPage(note) else null
    var viewport by remember { mutableIntStateOf(0) }
    Box(Modifier.fillMaxSize().onSizeChanged { viewport = it.height }.pointerInput(zoom) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                if (event.type == PointerEventType.Scroll &&
                    (event.keyboardModifiers.isCtrlPressed || event.keyboardModifiers.isMetaPressed)) {
                    val change = event.changes.first()
                    zoom.change(exp(-change.scrollDelta.y * 0.12f))
                    change.consume()
                }
            }
        }
    }.pointerInput(zoom) { detectTransformGestures { _, _, factor, _ -> zoom.change(factor) } }) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val minimum = maxOf(420f, (annotation?.annotationBottom ?: 0f) * zoom.value + 20f).coerceAtMost(40_000f)
            Box(Modifier.widthIn(max = 730.dp).fillMaxWidth().heightIn(min = minimum.dp).background(paper)) {
                val rule = if (night) Color(0xff4A5566) else Color(note.lineColorArgb.takeIf { it != 0 } ?: 0xffD5DBE4.toInt())
                Canvas(Modifier.matchParentSize()) {
                    val factor = density * zoom.value
                    val top = ((scroll.value - 28.dp.toPx()) / factor).coerceAtLeast(0f)
                    val view = Rect(0f, top, size.width / factor, minOf(size.height / factor, top + viewport / factor))
                    withTransform({ scale(factor, factor, Offset.Zero) }) {
                        rules(note, view, Offset.Zero, 0f, factor, rule)
                    }
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = 23.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val font = (16 * zoom.value).sp
                    if (note.type == "CHECKLIST") {
                        val rows = remember(note.checklistJson) { note.checklist() }
                        for (row in rows) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Box(Modifier.size(18.dp).border(1.dp, text.copy(alpha = 0.45f), RoundedCornerShape(4.dp)),
                                    contentAlignment = Alignment.Center) {
                                    if (row.checked) GlyphIcon(Glyph.CHECK, text)
                                }
                                Text(row.text, color = if (row.checked) text.copy(alpha = 0.65f) else text,
                                    textDecoration = if (row.checked) TextDecoration.LineThrough else null,
                                    fontSize = font, lineHeight = font * 1.5)
                            }
                        }
                        if (rows.isEmpty()) Text("This checklist is empty.", color = text.copy(alpha = 0.65f), fontSize = font)
                    } else if (note.body.isNotBlank()) {
                        Text(note.body, color = text, fontSize = font, lineHeight = font * 1.55)
                    } else if (note.media.isEmpty()) {
                        Text("This note is empty.", color = text.copy(alpha = 0.65f), fontSize = font)
                    }
                    Attachments(note.media, assets, night)
                }
                if (annotation != null) Canvas(Modifier.matchParentSize()) {
                    val factor = density * zoom.value
                    val top = ((scroll.value - 28.dp.toPx()) / factor).coerceAtLeast(0f)
                    val view = Rect(0f, top, size.width / factor, minOf(size.height / factor, top + viewport / factor))
                    clipRect {
                        withTransform({ scale(factor, factor, Offset.Zero) }) {
                            with(annotation) { paintAnnotation(view, night) }
                        }
                    }
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(5.dp))
    }
}

@Composable
private fun Attachments(refs: List<MediaRef>, assets: ReaderAssets, night: Boolean) {
    val images = assets.images(refs.filter { it.type == "IMAGE" }.distinctBy { it.sha256 })
    val ink = if (night) Color(0xffE8E8EF) else Color(0xff414050)
    for ((index, ref) in refs.withIndex()) {
        if (ref.type == "IMAGE") {
            val photo = images[ref.sha256]
            if (photo != null) {
                Image(photo, "Attached image ${index + 1}", Modifier.fillMaxWidth().heightIn(max = 420.dp),
                    contentScale = ContentScale.Fit, colorFilter = if (night) nightImage else null)
            } else {
                Text("Image attachment · Waiting for download", color = ink, style = MaterialTheme.typography.bodySmall)
            }
        } else if (ref.type == "AUDIO") {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(Glyph.HEADPHONES, ink)
                val duration = if (ref.durationMs > 0) {
                    val seconds = ref.durationMs / 1000
                    " · ${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
                } else ""
                Text("Audio recording$duration", color = ink)
            }
        }
    }
}

internal fun NoteDoc.kindLabel() = when {
    locked -> "Locked note"
    type == "NOTEBOOK" -> "Notebook"
    type == "DRAWING" -> "Canvas"
    type == "CHECKLIST" -> "Checklist"
    else -> "Text note"
}
