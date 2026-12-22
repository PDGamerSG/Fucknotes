package com.example.fucknotes.desktop.ink

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Paint
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.floor
import org.jetbrains.skia.Rect as SkRect

/** Threads that turn strokes into pictures of them, leaving the window its own thread and one to spare. */
internal val InkWorkers: Executor by lazy {
    Executors.newFixedThreadPool((Runtime.getRuntime().availableProcessors() - 2).coerceIn(2, 6)) { work ->
        Thread(work, "ink").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 }
    }
}

/**
 * The strokes of a page as ready-made squares of pixels at the zoom in use.
 *
 * Moving the page only places squares, whatever is written on them. A stroke that was just added is
 * drawn over its squares until they have caught up, so writing never waits for them. While zooming,
 * the squares are stretched; sharp ones replace them when the zoom comes to rest.
 *
 * All of it belongs to the thread that draws. The workers only see values that never change.
 */
internal class InkLayer(private val workers: Executor = InkWorkers) {
    private class Tile(val x: Int, val y: Int) {
        var image: Image? = null
        /** How many strokes of the current list [image] shows, from the start. Less than none: it is out of date. */
        var shows = -1
        /** Counts up when what is being drawn for this square is no longer wanted. */
        var edition = 0
        var working = false
        @Volatile var lastUse = 0L

        /** Frees the picture, unless a worker is still drawing on top of it. */
        fun drop() {
            if (!working) image?.close()
            image = null
        }
    }

    private class Level(val scale: Float) {
        val tiles = HashMap<Long, Tile>()
        fun tile(x: Int, y: Int) = tiles.getOrPut((x.toLong() shl 32) or (y.toLong() and 0xffffffffL)) { Tile(x, y) }
        fun area(tile: Tile) = (SIDE / scale).let { Rect(tile.x * it, tile.y * it, (tile.x + 1) * it, (tile.y + 1) * it) }
    }

    private class Ready(val level: Level, val tile: Tile, val edition: Int, val image: Image?, val shows: Int)

    private val ready = ConcurrentLinkedQueue<Ready>()
    private val arrived = AtomicInteger()
    private var arrivals by mutableIntStateOf(0)
    private var index = StrokeBlocks.Empty
    private var dark = false
    private var level = Level(1f)
    private var previous: Level? = null
    @Volatile private var frame = 0L

    /** False while part of the last picture is still coarse, missing or drawn stroke by stroke. */
    var complete = true
        private set

    /** Says what is on the page now. Cheap when nothing changed, and when strokes were only added. */
    fun show(strokes: List<InkStroke>, dark: Boolean) {
        if (dark != this.dark) {
            this.dark = dark
            forget()
        }
        val old = index.strokes
        if (strokes === old) return
        val start = commonStart(old, strokes)
        index = index.with(strokes)
        if (start == old.size) {
            val added = StrokeBlocks.Empty.with(strokes.subList(start, strokes.size))
            eachTile { level, tile ->
                if (tile.shows == start && added.count(level.area(tile), 1) == 0) tile.shows = strokes.size
            }
            return
        }
        var end = 0
        while (end < minOf(old.size, strokes.size) - start && old[old.size - 1 - end] === strokes[strokes.size - 1 - end]) end++
        val gone = old.subList(start, old.size - end)
        val come = strokes.subList(start, strokes.size - end)
        val before = identitySet(gone)
        val after = identitySet(come)
        val stayed = gone.filter { it in after }
        val moved = stayed.size != come.count { it in before } || stayed.zip(come.filter { it in before }).any { (a, b) -> a !== b }
        val changed = StrokeBlocks.Empty.with(if (moved) gone + come else gone.filter { it !in after } + come.filter { it !in before })
        eachTile { level, tile ->
            val area = level.area(tile)
            // A square that was still behind may lack any of the strokes, so it starts again too.
            if (tile.shows == old.size && changed.count(area, 1) == 0) tile.shows = strokes.size
            else { tile.shows = -1; tile.edition++ }
        }
    }

    private inline fun eachTile(action: (Level, Tile) -> Unit) {
        for (level in listOfNotNull(level, previous)) for (tile in level.tiles.values) action(level, tile)
    }

    private fun forget() {
        for (old in listOfNotNull(level, previous)) for (tile in old.tiles.values) { tile.drop(); tile.edition++ }
        level = Level(level.scale)
        previous = null
    }

    /**
     * Draws what is in a window of [size] pixels whose corner is at [origin] on the page.
     * [resting] says the zoom is not changing, so sharp squares at this scale are worth making.
     */
    fun draw(canvas: Canvas, origin: Offset, scale: Float, size: Size, resting: Boolean) {
        arrivals
        frame++
        receive()
        val ratio = scale / level.scale
        if (ratio != 1f && (resting || ratio !in 0.6f..1.8f)) {
            if (level.tiles.values.any { it.image != null }) { previous?.let(::close); previous = level }
            level = Level(scale)
        }
        val level = level
        val view = Rect(origin, Size(size.width / scale, size.height / scale))
        val side = SIDE / level.scale
        val rows = floor(view.top / side).toInt()..floor(view.bottom / side).toInt()
        val columns = floor(view.left / side).toInt()..floor(view.right / side).toInt()
        val sharp = scale == level.scale
        var budget = VECTORS
        complete = sharp
        canvas.save()
        canvas.translate(-origin.x * scale, -origin.y * scale)
        Paint().use { paint ->
            paint.isAntiAlias = false
            for (y in rows) for (x in columns) {
                val tile = level.tile(x, y)
                tile.lastUse = frame
                val area = level.area(tile)
                if (tile.shows < 0 && index.count(area, 1) == 0) {
                    tile.drop()
                    tile.shows = index.strokes.size
                }
                val target = SkRect.makeXYWH(x * SIDE * scale / level.scale, y * SIDE * scale / level.scale,
                    SIDE * scale / level.scale, SIDE * scale / level.scale)
                val image = tile.image
                if (tile.shows >= 0) {
                    if (image != null) canvas.drawImageRect(image, WHOLE, target, if (sharp) SamplingMode.DEFAULT else SMOOTH, paint, true)
                    if (tile.shows < index.strokes.size) vectors(canvas, target, scale, area, tile.shows)
                } else {
                    complete = false
                    val old = previous?.takeIf { covers(it, area) }
                    val count = if (old == null && budget > 0) index.count(area, budget + 1) else Int.MAX_VALUE
                    // Right after a zoom the old squares are a little soft, which no one sees in so short a time.
                    if (old != null) stretched(canvas, old, area, target, scale, paint)
                    else if (count <= budget) {
                        budget -= count
                        vectors(canvas, target, scale, area, 0)
                    } else if (image != null) canvas.drawImageRect(image, WHOLE, target, SMOOTH, paint, true)
                    else previous?.let { stretched(canvas, it, area, target, scale, paint) }
                }
                if (tile.shows < index.strokes.size) request(level, tile)
            }
        }
        canvas.restore()
        // The next squares up and down, so that scrolling finds them made.
        if (resting) for (y in listOf(rows.last + 1, rows.first - 1)) for (x in columns) {
            val tile = level.tile(x, y)
            tile.lastUse = frame
            if (tile.shows < 0 && index.count(level.area(tile), 1) > 0) request(level, tile)
        }
        if (complete) { previous?.let(::close); previous = null }
        trim()
    }

    private fun vectors(canvas: Canvas, target: SkRect, scale: Float, area: Rect, from: Int) {
        canvas.save()
        canvas.clipRect(target)
        canvas.scale(scale, scale)
        paintStrokes(canvas, index, area, dark, from)
        canvas.restore()
    }

    /** Whether the squares of [from] show all there is in [area]. */
    private fun covers(from: Level, area: Rect): Boolean {
        val side = SIDE / from.scale
        for (y in floor(area.top / side).toInt()..floor(area.bottom / side).toInt())
            for (x in floor(area.left / side).toInt()..floor(area.right / side).toInt()) {
                val tile = from.tile(x, y)
                if (tile.shows < index.strokes.size && index.count(from.area(tile), 1) > 0) return false
            }
        return true
    }

    private fun stretched(canvas: Canvas, from: Level, area: Rect, target: SkRect, scale: Float, paint: Paint) {
        val side = SIDE / from.scale
        canvas.save()
        canvas.clipRect(target)
        for (y in floor(area.top / side).toInt()..floor(area.bottom / side).toInt())
            for (x in floor(area.left / side).toInt()..floor(area.right / side).toInt()) {
                val tile = from.tile(x, y)
                val image = tile.image ?: continue
                tile.lastUse = frame
                canvas.drawImageRect(image, WHOLE, SkRect.makeXYWH(x * side * scale, y * side * scale, side * scale, side * scale), SMOOTH, paint, true)
            }
        canvas.restore()
    }

    private fun request(level: Level, tile: Tile) {
        if (tile.working) return
        tile.working = true
        val index = index
        val dark = dark
        val edition = tile.edition
        val area = level.area(tile)
        // A square that only lacks the newest strokes keeps its picture and gets those on top.
        val from = tile.shows.coerceAtLeast(0)
        val base = tile.image?.takeIf { tile.shows >= 0 }
        workers.execute {
            // Scrolled past before its turn came.
            val stale = frame - tile.lastUse > 3
            val image = if (stale) null else runCatching {
                Surface.makeRasterN32Premul(SIDE.toInt(), SIDE.toInt()).use { surface ->
                    val canvas = surface.canvas
                    base?.let { canvas.drawImage(it, 0f, 0f) }
                    canvas.translate(-tile.x * SIDE, -tile.y * SIDE)
                    canvas.scale(level.scale, level.scale)
                    paintStrokes(canvas, index, area, dark, from)
                    surface.makeImageSnapshot()
                }
            }.getOrNull()
            ready.add(Ready(level, tile, edition, image, index.strokes.size))
            arrivals = arrived.incrementAndGet()
        }
    }

    private fun receive() {
        while (true) {
            val made = ready.poll() ?: return
            val tile = made.tile
            tile.working = false
            if (made.image == null) continue
            if (made.edition != tile.edition || (made.level !== level && made.level !== previous)) {
                made.image?.close()
                continue
            }
            tile.image?.close()
            tile.image = made.image
            tile.shows = made.shows
        }
    }

    private fun trim() {
        val all = listOfNotNull(level, previous).flatMap { level -> level.tiles.values.map { level to it } }
        if (all.size <= MOST_TILES) return
        for ((level, tile) in all.sortedBy { it.second.lastUse }.take(all.size - MOST_TILES * 3 / 4)) {
            if (tile.lastUse == frame || tile.working) continue
            tile.drop()
            level.tiles.values.remove(tile)
        }
    }

    private fun close(level: Level) { for (tile in level.tiles.values) { tile.drop(); tile.edition++ } }

    /** Frees the squares at once rather than when the collector gets to them. */
    fun close() = forget()

    private companion object {
        const val SIDE = 512f
        /** A quarter of a gigabyte of squares, some ten screens of the largest kind. */
        const val MOST_TILES = 256
        /** As many strokes as can be drawn one by one without missing a frame. */
        const val VECTORS = 500
        val WHOLE = SkRect.makeWH(SIDE, SIDE)
        val SMOOTH = FilterMipmap(FilterMode.LINEAR, MipmapMode.NONE)
    }
}

/** Draws the strokes in [area], leaving out the first [from] of the page. */
internal fun paintStrokes(canvas: Canvas, index: StrokeBlocks, area: Rect, dark: Boolean, from: Int = 0) {
    Paint().use { paint ->
        paint.isAntiAlias = true
        index.each(area, from) { stroke -> paintStroke(canvas, stroke, dark, paint); true }
    }
}

internal fun paintStroke(canvas: Canvas, stroke: InkStroke, dark: Boolean, paint: Paint) {
    val path = stroke.geometry?.path ?: return
    paint.color = if (dark) stroke.night else stroke.day
    val moved = abs(stroke.dx) + abs(stroke.dy) > 0f
    if (moved) { canvas.save(); canvas.translate(stroke.dx, stroke.dy) }
    canvas.drawPath(path, paint)
    if (moved) canvas.restore()
}
