package com.example.fucknotes.ui.editor.ink

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import com.example.fucknotes.data.ink.InkStroke
import com.example.fucknotes.data.ink.NotebookLayout
import com.example.fucknotes.data.ink.PageSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Collections
import java.util.IdentityHashMap
import java.util.WeakHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Finished handwriting, rasterised page by page away from the UI thread.
 *
 * The first draw of a stroke costs about a millisecond of outline work, so a full page met for
 * the first time in the middle of a fling used to hold up several frames. Two sizes are kept:
 *
 *  - a small preview of as many pages as the memory budget allows, built outwards from the page
 *    being read, so a fling always has something to show;
 *  - a sharp copy of the pages around the viewport, at the exact zoom where that fits the budget.
 *    It stands in for the vectors at rest too, so stopping costs nothing either.
 *
 * No edit ever discards a picture. New ink is drawn live on top of it; where ink was erased or
 * moved, a hole is cut and only the strokes that cross it are drawn live, until the page has been
 * rebuilt behind it. Everything but the building runs on the main thread.
 */
internal class PageInkLayers(private val spec: PageSpec, private val roomy: Boolean, private val dark: Boolean) {

    init { openLayers.add(this) }

    class Layer(val bitmap: Bitmap, val scale: Float) {
        /** Ink that landed on the page after the bitmap was made, oldest first. */
        val tail = ArrayList<InkStroke>()
        /** Where the bitmap no longer tells the truth. */
        val holes = ArrayList<RectF>()
        val stale: Boolean get() = tail.size > MAX_TAIL || holes.isNotEmpty()

        fun cut(ink: InkStroke) {
            val box = ink.bounds ?: return
            holes += RectF(box.xMin - 1f, box.yMin - 1f, box.xMax + 1f, box.yMax + 1f)
            if (holes.size > MAX_HOLES) {
                val all = RectF(holes[0])
                holes.forEach(all::union)
                holes.clear()
                holes += all
            }
        }
    }

    class Job(
        val page: Int, val sharp: Boolean, val scale: Float, val ink: List<InkStroke>,
        val snapshot: List<InkStroke>, val store: PageInkStore?,
    )

    var moving by mutableStateOf(false)
    /** Grows as pages are added, without giving up the ones already built. */
    var count = 0
    /** Moves on whenever a layer arrives, so the page on screen takes it up. */
    private var version by mutableIntStateOf(0)

    /** Whether this frame shows a page from its picture, and whether it lacks one still being built. */
    var showing = false
        private set
    var waiting = false
        private set

    fun beginFrame() {
        showing = false
        waiting = false
    }

    private val previews = HashMap<Int, Layer>()
    private val sharps = HashMap<Int, Layer>()
    private val running = HashSet<Int>()
    /** Pages whose strokes have been drawn live already, which makes drawing them again cheap. */
    private val live = HashSet<Int>()
    private val failed = HashSet<Int>()
    private var snapshot: List<InkStroke> = emptyList()
    private var loading = false
    private val index = StrokeIndex()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    private val previewScale = previewScale(spec)
    private val previewLimit = run {
        val bytes = 4L * (spec.widthDp * previewScale).toLong() * (spec.heightDp * previewScale).toLong()
        ((if (roomy) 96L else 24L) * 1024 * 1024 / bytes.coerceAtLeast(1)).toInt().coerceAtLeast(5)
    }
    private val sharpPixels = if (roomy) 8_000_000f else 2_800_000f

    /** The exact zoom, or the largest that fits the budget when the page is magnified past it. */
    private fun sharpScale(cameraScale: Float): Float = minOf(
        cameraScale,
        sqrt(sharpPixels / (spec.widthDp * spec.heightDp)),
        MAX_EDGE / maxOf(spec.widthDp, spec.heightDp),
    )

    // ---- keeping up with the ink ---------------------------------------------

    private fun onPage(ink: InkStroke, page: Int): Boolean {
        val box = ink.bounds ?: return true
        val top = NotebookLayout.topOf(page, spec)
        return box.yMax >= top && box.yMin <= top + spec.heightDp
    }

    private class Change(val removed: List<InkStroke>, val added: List<InkStroke>, val appended: Boolean)

    private fun change(from: List<InkStroke>, to: List<InkStroke>): Change {
        var head = 0
        val limit = minOf(from.size, to.size)
        while (head < limit && from[head] === to[head]) head++
        var end = 0
        while (end < limit - head && from[from.size - 1 - end] === to[to.size - 1 - end]) end++
        val removed = from.subList(head, from.size - end)
        val added = to.subList(head, to.size - end)
        if (removed.isEmpty() || added.isEmpty()) return Change(removed, added, appended = end == 0)
        // Erasing in several places reports one long section; most of it only moved along.
        val before = identities(removed)
        val after = identities(added)
        return Change(removed.filter { it !in after }, added.filter { it !in before }, appended = false)
    }

    /** Strokes compare by value otherwise, which costs far more than knowing which one it is. */
    private fun identities(strokes: List<InkStroke>): Set<InkStroke> =
        Collections.newSetFromMap(IdentityHashMap<InkStroke, Boolean>(strokes.size * 2)).apply { addAll(strokes) }

    /** False when so much of the page changed that patching it would cost more than waiting for it. */
    private fun Layer.follow(page: Int, change: Change): Boolean {
        if (change.removed.size > LIVE_STROKES && change.removed.count { onPage(it, page) } > LIVE_STROKES) return false
        for (ink in change.removed) if (onPage(ink, page) && !tail.removeAll { it === ink }) cut(ink)
        for (ink in change.added) if (onPage(ink, page)) { if (change.appended) tail.add(ink) else cut(ink) }
        return true
    }

    fun follow(strokes: List<InkStroke>, load: InkLoad) {
        if (load.loading) loading = true
        else if (loading) {
            // The stored ink has arrived, and it is what the pictures already show.
            loading = false
            snapshot = strokes
            val written = strokes.subList(load.stored.coerceAtMost(strokes.size), strokes.size)
            for (layers in listOf(previews, sharps)) layers.forEach { (page, layer) ->
                layer.tail.clear()
                written.filterTo(layer.tail) { onPage(it, page) }
            }
            return
        }
        if (strokes === snapshot) return
        val change = change(snapshot, strokes)
        snapshot = strokes
        if (change.removed.size > LIVE_STROKES) live.clear()
        for (layers in listOf(previews, sharps)) layers.entries.removeAll { (page, layer) -> !layer.follow(page, change) }
    }

    /** The finished preview of a page, for a thumbnail of exactly this ink. */
    fun previewOf(strokes: List<InkStroke>, page: Int, spec: PageSpec, dark: Boolean): Bitmap? =
        if (strokes !== snapshot || loading || spec != this.spec || dark != this.dark) null
        else previews[page]?.takeIf { it.tail.isEmpty() && it.holes.isEmpty() }?.bitmap

    // ---- drawing -------------------------------------------------------------

    /**
     * Draws the ink of the page at [top] into a canvas already in world space. False leaves the
     * page to the caller, to be drawn from its vectors.
     */
    fun draw(
        canvas: Canvas, strokes: List<InkStroke>, load: InkLoad, top: Float, camera: InkCamera,
        renderer: CanvasStrokeRenderer, transform: Matrix,
    ): Boolean {
        if (version < 0) return false // The read subscribes this frame to arriving layers.
        if (!inkLayersEnabled) return false
        follow(strokes, load)
        if (!loading && strokes.size < MIN_STROKES) return false
        val page = (top / NotebookLayout.strideOf(spec)).roundToInt()
        val sharp = sharps[page]
        val exact = sharp != null && sharp.scale == camera.scale
        // Magnified past what a picture can hold, few strokes are in view and vectors are crisper.
        if (!moving && !exact && !loading && camera.scale > sharpScale(camera.scale) && outlined(strokes, page, top)) return false
        val layer = sharp ?: previews[page] ?: return waitFor(canvas, page, top, renderer, transform)
        canvas.save()
        if (exact) canvas.translate(
            // One bitmap pixel per screen pixel: land on the grid, or filtering softens the ink.
            (camera.panX.roundToInt() - camera.panX) / camera.scale,
            ((top * camera.scale + camera.panY).roundToInt() - (top * camera.scale + camera.panY)) / camera.scale,
        )
        layer.holes.forEach { canvas.clipOutRect(it) }
        canvas.drawBitmap(
            layer.bitmap, null,
            RectF(0f, top, layer.bitmap.width / layer.scale, top + layer.bitmap.height / layer.scale), paint,
        )
        canvas.restore()
        layer.holes.forEachIndexed { i, hole ->
            canvas.save()
            canvas.clipRect(hole)
            // Holes may overlap; each part of the page is filled once, or highlighter would darken.
            for (earlier in 0 until i) canvas.clipOutRect(layer.holes[earlier])
            index.forEachVisible(strokes, WorldRect(hole.left, hole.top, hole.right, hole.bottom)) { ink, _, _ ->
                if (layer.tail.none { it === ink }) renderer.draw(canvas, ink.shown(), transform)
            }
            canvas.restore()
        }
        for (ink in layer.tail) renderer.draw(canvas, ink.shown(), transform)
        showing = true
        return true
    }

    /** Whether a worker has been over this page already, so drawing it live is quick. */
    private fun outlined(strokes: List<InkStroke>, page: Int, top: Float): Boolean {
        if (page in failed) return true
        var all = true
        index.forEachVisible(strokes, WorldRect(0f, top, spec.widthDp, top + spec.heightDp)) { ink, _, _ -> all = all && ink.built }
        return all
    }

    private fun InkStroke.shown() = if (dark) forDarkReader() else stroke

    /**
     * A full page nobody has drawn yet. Building it here would freeze the screen for a third of a
     * second, so it appears as soon as a worker has it; the latest strokes are shown meanwhile, so
     * the pen never seems dead.
     */
    private fun waitFor(canvas: Canvas, page: Int, top: Float, renderer: CanvasStrokeRenderer, transform: Matrix): Boolean {
        if (loading || page in live || page in failed) { live += page; return false }
        val ink = ArrayList<InkStroke>()
        index.forEachVisible(snapshot, WorldRect(0f, top, spec.widthDp, top + spec.heightDp)) { stroke, _, _ -> ink.add(stroke) }
        val built = ink.filter { it.built }
        if (ink.size <= LIVE_STROKES && built.size == ink.size) { live += page; return false }
        inkLayerMisses++
        waiting = true
        for (stroke in built.takeLast(MAX_TAIL)) renderer.draw(canvas, stroke.shown(), transform)
        return true
    }

    // ---- building ------------------------------------------------------------

    private var lastCentre = 0
    private var forward = true

    private fun next(centre: Int, camera: InkCamera, urgent: Boolean, store: PageInkStore?): Job? {
        val strokes = snapshot
        if (loading || strokes.size < MIN_STROKES || camera.scale <= 0f) return null
        val scale = sharpScale(camera.scale)
        fun free(page: Int) = page in 0 until count && page !in running && page !in failed
        fun wantsSharp(page: Int) = free(page) && sharps[page].let { it == null || it.scale != scale || it.stale }
        fun wantsPreview(page: Int) = free(page) && previews[page].let { it == null || it.stale }
        fun job(page: Int, sharp: Boolean): Job {
            val top = NotebookLayout.topOf(page, spec)
            val ink = ArrayList<InkStroke>()
            index.forEachVisible(strokes, WorldRect(0f, top, spec.widthDp, top + spec.heightDp)) { stroke, _, _ -> ink.add(stroke) }
            return Job(page, sharp, if (sharp) scale else previewScale, ink, strokes, store)
        }

        val ahead = if (forward) 1 else -1
        val visible = camera.visibleWorldBounds(camera.viewportWidthPx, camera.viewportHeightPx)
        val near = (NotebookLayout.pageIndexAt(visible.top, spec)..NotebookLayout.pageIndexAt(visible.bottom, spec)).toList()
            .sortedBy { abs(it - centre) }.take(sharpLimit(scale))
        // Something to look at first, then the pages a fling is about to reach.
        near.firstOrNull { free(it) && sharps[it] == null && previews[it] == null }?.let { return job(it, false) }
        if (urgent) return null
        if (!moving) near.firstOrNull(::wantsSharp)?.let { return job(it, true) }
        for (step in 0..LEAD) (centre + step * ahead).takeIf(::wantsPreview)?.let { return job(it, false) }
        near.firstOrNull(::wantsSharp)?.let { return job(it, true) }
        if (near.size + 2 <= sharpLimit(scale)) {
            listOf(centre + ahead, centre - ahead).firstOrNull(::wantsSharp)?.let { return job(it, true) }
        }
        if (!moving) for (step in 1..previewLimit / 2) {
            // The rest of the book, outwards, for as many pages as may be kept.
            (centre + step).takeIf(::wantsPreview)?.let { return job(it, false) }
            (centre - step).takeIf(::wantsPreview)?.let { return job(it, false) }
        }
        return null
    }

    /** How many sharp pages fit: at least the three around the reader, more when zoomed out. */
    private fun sharpLimit(scale: Float): Int =
        (3 * sharpPixels / (spec.widthDp * scale * spec.heightDp * scale)).toInt().coerceIn(3, 24)

    private fun put(into: HashMap<Int, Layer>, page: Int, layer: Layer, limit: Int, centre: Int) {
        into[page] = layer
        while (into.size > limit) into.remove(into.keys.maxBy { abs(it - centre) })
    }

    private fun accept(job: Job, made: Made, centre: Int, cameraScale: Float) {
        // Ink may have changed while the page was being drawn.
        val since = if (job.snapshot !== snapshot) change(job.snapshot, snapshot) else null
        if (since != null && since.removed.size > LIVE_STROKES) return
        fun layer(bitmap: Bitmap, scale: Float) = Layer(bitmap, scale).also { if (since != null) it.follow(job.page, since) }
        made.preview?.let { put(previews, job.page, layer(it, it.width / spec.widthDp), previewLimit, centre) }
        if (made.sharp != null && job.scale == sharpScale(cameraScale)) {
            put(sharps, job.page, layer(made.sharp, job.scale), sharpLimit(job.scale), centre)
        }
        version++
    }

    /** Starts as many pages as there are free workers; each one starts the next when it is done. */
    fun pump(scope: CoroutineScope, camera: InkCamera, settled: () -> Boolean, store: () -> PageInkStore?) {
        val centre = camera.pageAtCentre(spec)
        if (centre != lastCentre) forward = centre > lastCentre
        lastCentre = centre
        while (running.size < WORKERS) {
            val job = next(centre, camera, urgent = !settled(), store()) ?: return
            running += job.page
            scope.launch {
                try {
                    val made = withContext(InkThreads) { runCatching { build(job) { isActive } } }
                    made.getOrNull()?.let { accept(job, it, camera.pageAtCentre(spec), camera.scale) }
                    if (made.isFailure) { failed += job.page; version++ }
                } finally {
                    running -= job.page
                }
                pump(scope, camera, settled, store)
            }
        }
    }


    private class Made(val sharp: Bitmap?, val preview: Bitmap?)

    /** The page as a bitmap, and for a sharp page its preview too, made from the same outlines. */
    private fun build(job: Job, alive: () -> Boolean): Made? {
        val name = job.store?.nameOf(job.page, job.ink, dark)
        if (name != null) {
            if (!job.sharp) job.store.read(name)?.let { return Made(null, it) }
            else job.store.read(job.store.sharpName(name, job.scale))?.let {
                job.ink.forEach { it.stroke }
                return Made(it, job.store.read(name))
            }
        }
        // The pages being read are also the ones about to be written on, erased and zoomed into.
        val target = rasterisePage(job.ink, job.page, spec, job.scale, dark, keep = job.sharp, alive) ?: return null
        val small = if (!job.sharp) target else Bitmap.createScaledBitmap(
            target, floor(spec.widthDp * previewScale).toInt().coerceAtLeast(1),
            floor(spec.heightDp * previewScale).toInt().coerceAtLeast(1), true,
        )
        if (name != null) job.store.write(name, small)
        if (small === target) return if (job.sharp) Made(upload(target), null) else Made(null, upload(target))
        return Made(upload(target), upload(small))
    }

    /** Puts the stored pictures up, the page being read first, before a single stroke is built. */
    suspend fun restore(store: PageInkStore, pictures: PageInkStore.Pictures, camera: InkCamera) {
        fun place(page: Int, bitmap: Bitmap?, sharp: Boolean) {
            bitmap ?: return
            val into = if (sharp) sharps else previews
            if (page in into) return
            val layer = Layer(bitmap, if (sharp) pictures.sharpScale else bitmap.width / spec.widthDp)
            // Written while the pictures were on their way.
            if (loading) snapshot.filterTo(layer.tail) { onPage(it, page) }
            into[page] = layer
            version++
        }
        val centre = camera.pageAtCentre(spec)
        val order = pictures.pages.entries.sortedBy { abs(it.key - centre) }.take(previewLimit)
        for (group in listOf(order.take(2), order.drop(2))) coroutineScope {
            group.forEach { (page, name) ->
                launch { val bitmap = withContext(InkThreads) { store.read(name) }; if (loading) place(page, bitmap, false) }
            }
            if (group.size == 2 && pictures.sharp.isNotEmpty()) launch {
                val bitmap = withContext(InkThreads) { store.read(pictures.sharp) }
                if (loading) place(pictures.sharpPage, bitmap, true)
            }
        }
    }

    fun begin(load: InkLoad) { if (load.loading) loading = true }

    companion object {
        /** Below this a notebook is quick enough to draw live. */
        const val MIN_STROKES = 256
        private const val MAX_TAIL = 24
        private const val MAX_HOLES = 12
        private const val LIVE_STROKES = 60
        private const val MAX_EDGE = 4096f
        private const val LEAD = 8
    }
}

internal fun previewScale(spec: PageSpec) = PREVIEW_EDGE / maxOf(spec.widthDp, spec.heightDp)

private const val WORKERS = 4
private const val PREVIEW_EDGE = 704f

/** The page caches of the notebooks on screen. Main thread only. */
private val openLayers: MutableSet<PageInkLayers> = Collections.newSetFromMap(WeakHashMap())

internal fun rasterisePage(
    strokes: List<InkStroke>, page: Int, spec: PageSpec, scale: Float, dark: Boolean, keep: Boolean = false,
    alive: () -> Boolean,
): Bitmap? {
    val target = Bitmap.createBitmap(
        floor(spec.widthDp * scale).toInt().coerceAtLeast(1), floor(spec.heightDp * scale).toInt().coerceAtLeast(1),
        Bitmap.Config.ARGB_8888,
    )
    val canvas = Canvas(target)
    val transform = Matrix().apply {
        setScale(scale, scale)
        postTranslate(0f, -NotebookLayout.topOf(page, spec) * scale)
    }
    canvas.concat(transform)
    // A renderer keeps every outline it has built, so it lives no longer than its page.
    val renderer = CanvasStrokeRenderer.create()
    for (ink in strokes) {
        if (!alive()) { target.recycle(); return null }
        renderer.draw(canvas, if (!keep) ink.once(dark) else if (dark) ink.forDarkReader() else ink.stroke, transform)
    }
    return target
}

/** Uploaded here, so the first frame that shows the page does not pay for the transfer. */
private fun upload(bitmap: Bitmap): Bitmap {
    val hardware = runCatching { bitmap.copy(Bitmap.Config.HARDWARE, false) }.getOrNull() ?: return bitmap
    bitmap.recycle()
    return hardware
}

/**
 * The ink of one page as a thumbnail: the editor's own preview when it has one, otherwise drawn
 * in the background, so opening the pages of a long notebook never holds up the screen.
 */
@Composable
internal fun rememberPageInk(
    strokes: List<InkStroke>, onPage: List<InkStroke>, page: Int, spec: PageSpec, dark: Boolean, load: InkLoad = InkLoad.Done,
): Bitmap? {
    val ready = remember(strokes, page, spec, dark, load) {
        openLayers.firstNotNullOfOrNull { it.previewOf(strokes, page, spec, dark) }
    }
    val made by produceState<Bitmap?>(null, ready, onPage, page, spec, dark, load) {
        value = null
        if (ready == null && load.loading) value = load.pictures?.pages?.get(page)?.let { name ->
            withContext(InkThreads) { load.store?.read(name) }
        } else if (ready == null && onPage.isNotEmpty()) value = withContext(InkThreads) {
            rasterisePage(onPage, page, spec, PREVIEW_EDGE / maxOf(spec.widthDp, spec.heightDp), dark) { isActive }?.let(::upload)
        }
    }
    return ready ?: made
}

/** Off only in tests, which compare the cached page with the live one. */
internal var inkLayersEnabled by mutableStateOf(true)

/** Pages that had to be drawn live during a scroll. Only the scrolling benchmark reads it. */
internal var inkLayerMisses = 0

/** Below the UI's priority, but not so low that Android parks the work on the slowest cores. */
internal fun inkThreads(count: Int, name: String) = ThreadPoolExecutor(count, count, 5, TimeUnit.SECONDS, LinkedBlockingQueue()) { work ->
    Thread({
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT + 4)
        work.run()
    }, name)
}.apply { allowCoreThreadTimeOut(true) }.asCoroutineDispatcher()

/** Draws pages. */
internal val InkThreads = inkThreads(WORKERS, "page-ink")

/** Builds stored strokes, apart from [InkThreads] so a page can still be fetched meanwhile. */
internal val InkBuilders = inkThreads(6, "ink-build")

@Composable
internal fun rememberInkLayers(
    strokes: () -> List<InkStroke>, load: () -> InkLoad, camera: InkCamera, spec: PageSpec, count: Int, dark: Boolean,
    contentVersion: Long = 0,
): PageInkLayers {
    val context = LocalContext.current
    val roomy = remember(context) {
        val memory = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
        memory.totalMem >= 5L * 1024 * 1024 * 1024
    }
    val latest by rememberUpdatedState(strokes)
    val progress by rememberUpdatedState(load)
    val pages by rememberUpdatedState(count)
    val layers = remember(camera, spec, dark, roomy, contentVersion) { PageInkLayers(spec, roomy, dark).also { it.begin(load()) } }
    LaunchedEffect(layers) {
        val start = progress()
        if (start.loading && start.store != null && start.pictures != null) layers.restore(start.store, start.pictures, camera)
    }
    LaunchedEffect(layers) {
        var first = true
        snapshotFlow { Triple(camera.panY, camera.panX, camera.scale) }.collectLatest {
            // The value the page opened with is not a movement.
            if (first) { first = false; return@collectLatest }
            layers.moving = true
            delay(140)
            layers.moving = false
        }
    }
    // Handwriting comes first: nothing is built while strokes are still arriving.
    var settled by remember(layers) { mutableStateOf<List<InkStroke>?>(null) }
    LaunchedEffect(layers) {
        snapshotFlow { latest() }.collectLatest { ink ->
            delay(120)
            settled = ink
        }
    }
    LaunchedEffect(layers) {
        snapshotFlow { listOf(settled, latest(), camera.pageAtCentre(spec), camera.scale, layers.moving, pages, progress()) }.collect {
            layers.count = pages
            layers.follow(latest(), progress())
            layers.pump(this, camera, { settled != null && settled === latest() }, { progress().store })
        }
    }
    return layers
}
