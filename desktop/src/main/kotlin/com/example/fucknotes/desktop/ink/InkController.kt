package com.example.fucknotes.desktop.ink

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.example.fucknotes.desktop.InkBatch
import com.example.fucknotes.desktop.ReaderZoom
import com.example.fucknotes.desktop.union
import com.example.fucknotes.sync.MediaRef
import com.example.fucknotes.sync.NoteDoc
import kotlin.math.abs
import kotlin.math.hypot

/** Strokes and pictures picked to be moved, copied, coloured or removed together. */
internal class InkSelection(val strokes: List<InkStroke>, val pictures: List<MediaRef>, sheet: Sheet) {
    val bounds: Rect = (strokes.mapNotNull { it.bounds } + pictures.map { PictureGeometry.rectOf(it, sheet) }).reduce(Rect::union)

    /** A picture on its own can also be resized, cropped and turned. */
    val picture: MediaRef? get() = pictures.singleOrNull()?.takeIf { strokes.isEmpty() }
}

/** A finished red highlight on its way out. */
internal data class Trail(val points: List<Offset>, val finishedAt: Long) {
    fun alphaAt(now: Long): Float = (1f - (now - finishedAt - HOLD_MS).coerceAtLeast(0) / FADE_MS).coerceIn(0f, 1f)
    private companion object { const val HOLD_MS = 1500L; const val FADE_MS = 1000f }
}

/** What the pointer and the keys do to the page. Used from the window's thread only. */
internal class InkController(
    session: InkSession,
    opened: NoteDoc,
    drawing: DrawingText,
    val settings: ToolSettings,
    zoom: ReaderZoom,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val keeper = InkKeeper(session, opened, drawing)
    val state: InkState get() = keeper.state
    val camera = InkCamera(zoom) { keeper.state }
    val choice: ToolChoice get() = settings.choice

    var gesture: Gesture? by mutableStateOf(null)
        private set

    /** Counts the places added to the stroke being written, for whoever draws it. */
    var written by mutableIntStateOf(0)
        private set
    var selection: InkSelection? by mutableStateOf(null)
        private set

    /** What is being cropped away from the selected picture, in fractions of it. */
    var crop: Rect? by mutableStateOf(null)
        private set
    val trails = mutableStateListOf<Trail>()

    /** Where the mouse is over the page, for the eraser's ring and for what gets pasted. */
    var hover: Offset? by mutableStateOf(null)
    var spaceHeld by mutableStateOf(false)
    var notice: String? by mutableStateOf(null)

    private var index = StrokeBlocks.Empty
    val blocks: StrokeBlocks get() = index.with(state.strokes).also { index = it }

    /** What the page shows without the strokes that are being erased or moved right now. */
    val resting: List<InkStroke> by derivedStateOf {
        val away = when (val now = gesture) {
            is Gesture.Erase -> now.gone
            is Gesture.Move -> selection?.strokes?.let(::identitySet).orEmpty()
            else -> emptySet()
        }
        val all = keeper.state.strokes
        if (away.isEmpty()) all else all.filter { it !in away }
    }

    // Pointer

    /** What of the selection a press at [at] takes hold of. */
    fun holdAt(at: Offset): Grip? {
        crop?.let { crop -> return cropOnScreen(crop)?.let { PictureGeometry.gripAt(at, it, reach, sideRoom) } }
        val selected = selection ?: return null
        val box = camera.toScreen(selected.bounds)
        return if (selected.picture != null) PictureGeometry.gripAt(at, box, reach, sideRoom)
            else Grip.MOVE.takeIf { box.inflate(GRAB * camera.density).contains(at) }
    }

    /** [eraser] is the far end of a pen, which erases whatever tool is in hand. */
    fun press(pointer: InkPointer, pan: Boolean, eraser: Boolean = false) {
        release(null)
        notice = null
        val at = camera.toPage(pointer.at)
        if (pan || spaceHeld || choice.tool == InkTool.PAN) { gesture = Gesture.Pan(pointer.at); return }
        val hold = if (eraser) null else holdAt(pointer.at)
        crop?.let { crop ->
            if (hold != null) gesture = Gesture.CropEdge(hold, at, crop)
            return
        }
        val selected = selection
        if (selected != null && hold != null) {
            val picture = selected.picture
            if (picture != null) { gesture = Gesture.Resize(picture, hold, at, selected.bounds, selected.bounds); return }
            if (!pointer.shift) { gesture = Gesture.Move(at, Offset.Zero); return }
        }
        val tool = if (eraser) InkTool.ERASER else choice.tool
        when (tool) {
            InkTool.ERASER -> gesture = erased(Gesture.Erase(at, emptySet()), at)
            InkTool.LASSO -> gesture = Gesture.Loop(listOf(at), pointer.shift)
            InkTool.SHAPE -> if (writable(at)) gesture = Gesture.Draw(at, emptyList(), choice.preset.colorArgb, shapeSize)
            InkTool.LASER -> gesture = Gesture.Glow(Hand(pointer, at, camera.density), listOf(at))
            InkTool.PAN -> Unit
            else -> if (writable(at)) {
                val hand = Hand(pointer, at, camera.density)
                gesture = Gesture.Write(hand, live(tool)).also { put(it, hand.begin) }
            }
        }
        if (tool != InkTool.LASSO) unselect()
    }

    fun move(pointer: InkPointer) {
        val at = camera.toPage(pointer.at)
        when (val now = gesture) {
            null -> Unit
            is Gesture.Pan -> { camera.moveBy(pointer.at - now.last); now.last = pointer.at }
            is Gesture.Write -> if (pointer.shift) ruled(now, at, pointer.at) else now.hand.next(pointer) { put(now, it) }
            is Gesture.Draw -> gesture = shaped(now, at, pointer.shift)
            is Gesture.Erase -> gesture = erased(now, at)
            is Gesture.Loop -> if ((at - now.points.last()).getDistance() * camera.scale >= 1.5f) gesture = Gesture.Loop(now.points + at, now.adding)
            is Gesture.Move -> gesture = Gesture.Move(now.from, at - now.from)
            is Gesture.Resize -> gesture = Gesture.Resize(now.picture, now.grip, now.from, now.start, resized(now, at, pointer.shift))
            is Gesture.CropEdge -> crop = cropped(now, at)
            is Gesture.Glow -> {
                val points = now.points.toMutableList()
                now.hand.next(pointer) { place -> camera.toPage(place.at).let { if ((it - points.last()).getDistance() * camera.scale >= 3 * camera.density) points.add(it) } }
                if (points.size > now.points.size) gesture = Gesture.Glow(now.hand, points)
            }
        }
    }

    /** The hand let go at [pointer]; null drops what it was doing. */
    fun release(pointer: InkPointer?) {
        val now = gesture ?: return
        if (pointer == null) {
            gesture = null
            if (now is Gesture.Write) now.stroke.close()
            if (now is Gesture.CropEdge) crop = now.start
            return
        }
        if (now is Gesture.Write) {
            if (!pointer.shift) now.hand.end(pointer) { put(now, it) }
            val stroke = now.stroke.finish()
            keeper.change(state.copy(strokes = state.strokes + stroke))
            gesture = null
            now.stroke.close()
            return
        }
        move(pointer)
        when (val done = gesture) {
            is Gesture.Draw -> addShape(done)
            is Gesture.Erase -> if (done.gone.isNotEmpty()) keeper.change(state.copy(strokes = state.strokes.filter { it !in done.gone }))
            is Gesture.Loop -> pick(done)
            is Gesture.Move -> moveSelection(done.by)
            is Gesture.Resize -> if (done.rect != done.start) replace(done.picture, PictureGeometry.laidOn(done.picture, done.rect, state.sheet))
            is Gesture.Glow -> {
                // The words written so far belong together: all of them wait for the last one.
                val time = clock()
                for (i in trails.indices) trails[i] = trails[i].copy(finishedAt = time)
                trails.add(Trail(done.points, time))
            }
            else -> Unit
        }
        gesture = null
    }

    // Writing

    fun writable(at: Offset): Boolean = !state.notebook || state.bounds.contains(at)

    /** The tablet's rule: as fine as the zoom shows, and no coarser than a point. */
    private val epsilon: Float get() = (0.1f / camera.scale).coerceIn(0.001f, 1f)
    private val shapeSize: Float get() = choice.preset.let { if (it.tool == InkTool.HIGHLIGHTER) 2.5f else it.widthDp }.coerceAtLeast(0.5f)

    private fun live(tool: InkTool) = choice.preset.let { LiveStroke(tool, it.colorArgb, it.widthDp.coerceAtLeast(0.5f), epsilon, 0f) }

    private fun put(now: Gesture.Write, place: Hand.Place) {
        val at = camera.toPage(place.at)
        now.stroke.add(at.x, at.y, place.seconds, place.pressure)
        written++
    }

    /** With Shift the stroke is a straight line from where it began. */
    private fun ruled(now: Gesture.Write, to: Offset, screen: Offset) {
        val from = now.hand.start
        val end = straightened(from, to)
        val steps = ((end - from).getDistance() / 2).toInt().coerceIn(1, 400)
        val line = live(now.stroke.tool)
        for (i in 0..steps) (from + (end - from) * (i / steps.toFloat())).let { line.add(it.x, it.y, i * 0.004f, Hand.EVEN) }
        now.stroke.close()
        now.stroke = line
        written++
    }

    private fun shaped(now: Gesture.Draw, at: Offset, regular: Boolean): Gesture.Draw {
        var end = if (regular) regular(choice.shape, now.from, at) else at
        if (state.notebook) {
            val page = state.sheet.pageRect(state.sheet.pageAt(now.from.y))!!
            end = Offset(end.x.coerceIn(page.left, page.right), end.y.coerceIn(page.top, page.bottom))
        }
        return Gesture.Draw(now.from, dragPoints(choice.shape, now.from, end, !choice.cleanShapes), now.color, now.size)
    }

    private fun addShape(done: Gesture.Draw) {
        val points = done.points.ifEmpty { return }
        val batch = InkBatch(FloatArray(points.size) { points[it].x }, FloatArray(points.size) { points[it].y },
            FloatArray(points.size) { it * 0.016f }, tool = InkBatch.STYLUS)
        val stroke = InkStroke.written(InkTool.MARKER, done.color, done.size, epsilon, batch, choice.shape)
        keeper.change(state.copy(strokes = state.strokes + stroke))
    }

    // Erasing

    private fun erased(now: Gesture.Erase, to: Offset): Gesture.Erase {
        val radius = choice.eraserRadius.toFloat()
        val swept = Rect(minOf(now.last.x, to.x), minOf(now.last.y, to.y), maxOf(now.last.x, to.x), maxOf(now.last.y, to.y)).inflate(radius)
        val hit = blocks.inside(swept).filter { it !in now.gone && it.touches(now.last, to, radius) }
        return Gesture.Erase(to, if (hit.isEmpty()) now.gone else identitySet(now.gone + hit))
    }

    // Selecting

    private val reach: Float get() = 13 * camera.density
    private val sideRoom: Float get() = 60 * camera.density

    private fun pick(loop: Gesture.Loop) {
        val xs = loop.points.map { it.x }
        val ys = loop.points.map { it.y }
        val area = Rect(xs.min(), ys.min(), xs.max(), ys.max())
        val before = selection?.takeIf { loop.adding }
        if (maxOf(area.width, area.height) * camera.scale < 6 * camera.density) {
            val at = loop.points.first()
            val near = 4 * camera.density / camera.scale
            val stroke = blocks.inside(Rect(at, at).inflate(near)).lastOrNull { it.touches(at, at, near) }
            val picture = if (stroke == null) PictureGeometry.pick(state.pictures, at, state.sheet) else null
            // A second Shift-click takes something out again.
            val strokes = before?.strokes.orEmpty().let { if (stroke == null) it else if (it.any { one -> one === stroke }) it - stroke else it + stroke }
            val pictures = before?.pictures.orEmpty().let { if (picture == null) it else if (picture in it) it - picture else it + picture }
            select(strokes, pictures)
            return
        }
        val strokes = blocks.inside(area).filter { it.shareInside(loop.points) >= 0.5f }
        val pictures = state.pictures.filter {
            val rect = PictureGeometry.rectOf(it, state.sheet)
            !PictureGeometry.isBackground(it, state.sheet) && loopContains(loop.points, rect.center.x, rect.center.y) &&
                (rect.intersect(area).let { part -> part.width > 0 && part.height > 0 && part.width * part.height >= rect.width * rect.height / 2 })
        }
        val known = identitySet(before?.strokes.orEmpty())
        select(before?.strokes.orEmpty() + strokes.filter { it !in known }, before?.pictures.orEmpty() + pictures.filter { it !in before?.pictures.orEmpty() })
    }

    private fun select(strokes: List<InkStroke>, pictures: List<MediaRef>) {
        crop = null
        selection = if (strokes.isEmpty() && pictures.isEmpty()) null else InkSelection(strokes, pictures, state.sheet)
    }

    fun unselect() { selection = null; crop = null }

    fun selectAll() {
        if (choice.tool != InkTool.LASSO) use(InkTool.LASSO)
        select(state.strokes.filter { it.bounds != null }, state.pictures.filter { !PictureGeometry.isBackground(it, state.sheet) })
    }

    fun nudge(by: Offset) { if (selection != null && gesture == null && crop == null) moveSelection(by) }

    private fun moveSelection(by: Offset) {
        val chosen = selection ?: return
        if (by == Offset.Zero) return
        val sheet = state.sheet
        change(chosen, { it.moved(by.x, by.y) }) {
            PictureGeometry.laidOn(it, PictureGeometry.rectOf(it, sheet).translate(by), sheet)
        }
    }

    fun recolor(argb: Int) { selection?.let { chosen -> change(chosen, { it.recolored(argb) }) { it } } }

    /** Puts changed strokes and pictures in place of the selected ones, which stay selected. */
    private fun change(chosen: InkSelection, stroke: (InkStroke) -> InkStroke, picture: (MediaRef) -> MediaRef) {
        val away = identitySet(chosen.strokes)
        val strokes = ArrayList<InkStroke>()
        val pictures = ArrayList<MediaRef>()
        val next = state.copy(
            strokes = if (away.isEmpty()) state.strokes else state.strokes.map { if (it in away) stroke(it).also(strokes::add) else it },
            media = if (chosen.pictures.isEmpty()) state.media else state.media.map { if (it in chosen.pictures) picture(it).also(pictures::add) else it },
        )
        keeper.change(next)
        select(strokes, pictures)
    }

    fun delete() {
        val chosen = selection ?: return
        val away = identitySet(chosen.strokes)
        keeper.change(state.copy(strokes = state.strokes.filter { it !in away }, media = state.media.filter { it !in chosen.pictures }))
        unselect()
    }

    fun duplicate() {
        val chosen = selection ?: return
        val sheet = state.sheet
        val by = if (chosen.strokes.isEmpty()) 16f else 24f
        add(chosen.strokes.map { it.moved(by, by) },
            chosen.pictures.map { PictureGeometry.laidOn(it, PictureGeometry.rectOf(it, sheet).translate(by, by), sheet) })
    }

    /** Adds strokes and pictures on top of everything else and selects them. */
    fun add(strokes: List<InkStroke>, pictures: List<MediaRef>) {
        if (strokes.isEmpty() && pictures.isEmpty()) return
        // Pictures lie in the order of their dates, so each gets one of its own.
        val from = maxOf(clock(), (state.media.maxOfOrNull { it.createdAt } ?: 0) + 1)
        val dated = pictures.mapIndexed { i, ref -> ref.copy(createdAt = from + i) }
        keeper.change(state.copy(strokes = state.strokes + strokes, media = state.media + dated))
        if (choice.tool != InkTool.LASSO) use(InkTool.LASSO)
        select(strokes, dated)
    }

    // Copying

    fun clip(): InkClip? = selection?.let { InkClip(it.strokes.map { stroke -> stroke.text }, it.pictures, state.spec.height) }

    /** Lays [clip] under the mouse, or where it came from when the mouse is elsewhere and that place is in sight. */
    fun paste(clip: InkClip) {
        val strokes = clip.strokes.map(InkStroke::stored).filter { it.bounds != null }
        // Rectangles as on the page the pictures were copied from, whatever that page's size.
        val rects = clip.pictures.map { Rect(it.x, (it.pageIndex ?: 0) * clip.pageHeight + it.y, it.x + it.width, (it.pageIndex ?: 0) * clip.pageHeight + it.y + it.height) }
        val box = (strokes.mapNotNull { it.bounds } + rects).reduceOrNull(Rect::union) ?: return
        val target = hover?.let(camera::toPage)?.takeIf(::writable)
            ?: camera.view.takeIf { it.contains(box.center) }?.let { box.center + Offset(24f, 24f) } ?: visibleCenter()
        val by = target - box.center
        add(strokes.map { it.moved(by.x, by.y) }, clip.pictures.zip(rects) { ref, rect -> PictureGeometry.laidOn(ref, rect.translate(by), state.sheet) })
    }

    // Pictures

    private fun visibleCenter(): Offset {
        val seen = camera.view
        val room = camera.topRoom / camera.scale
        val at = Offset(seen.center.x, seen.center.y + room / 2)
        val all = state.bounds
        return if (state.notebook) Offset(at.x.coerceIn(all.left, all.right), at.y.coerceIn(all.top, all.bottom - 1)) else at
    }

    /** Where a new picture of this size lands: around [at] on the page, or in the middle of what is in sight. */
    fun land(ref: MediaRef, width: Int, height: Int, at: Offset?): MediaRef {
        val sheet = state.sheet
        val centre = at?.takeIf(::writable) ?: visibleCenter()
        val seen = camera.view
        val room = sheet.pageRect(sheet.pageAt(centre.y)) ?: seen
        return PictureGeometry.laidOn(ref.copy(type = "IMAGE"), PictureGeometry.landing(width, height, centre, room, sheet, seen), sheet)
    }

    fun fitPicture() = selection?.picture?.let { picture ->
        replace(picture, PictureGeometry.laidOn(picture, PictureGeometry.fitted(PictureGeometry.rectOf(picture, state.sheet), state.sheet), state.sheet))
    }

    /** Swaps one picture for its changed self, if it is still there: baking one takes a moment. */
    fun replace(old: MediaRef, new: MediaRef) {
        if (old !in state.media) return
        keeper.change(state.copy(media = state.media.map { if (it == old) new else it }))
        select(emptyList(), listOf(new))
    }

    fun startCrop() { if (selection?.picture != null) crop = Rect(0f, 0f, 1f, 1f) }
    fun cancelCrop() { crop = null }

    fun cropOnScreen(crop: Rect): Rect? = selection?.picture?.let {
        camera.toScreen(PictureGeometry.cropped(PictureGeometry.rectOf(it, state.sheet), crop))
    }

    private fun cropped(now: Gesture.CropEdge, at: Offset): Rect {
        val rect = selection?.picture?.let { PictureGeometry.rectOf(it, state.sheet) } ?: return now.start
        val dx = (at.x - now.from.x) / rect.width
        val dy = (at.y - now.from.y) / rect.height
        if (now.grip == Grip.MOVE) return now.start.translate(
            dx.coerceIn(-now.start.left, 1 - now.start.right), dy.coerceIn(-now.start.top, 1 - now.start.bottom))
        return PictureGeometry.resize(now.start, now.grip, dx, dy, Rect(0f, 0f, 1f, 1f), free = true, minSide = 0.05f)
    }

    private fun resized(now: Gesture.Resize, at: Offset, free: Boolean): Rect {
        val by = at - now.from
        // A click that trembles is not a move.
        if (now.rect == now.start && hypot(by.x, by.y) * camera.scale < 3 * camera.density) return now.start
        if (now.grip == Grip.MOVE) return PictureGeometry.keepOnPage(now.start.translate(by), state.sheet)
        val page = state.sheet.pageRect(state.sheet.pageAt(now.start.center.y))
        return PictureGeometry.resize(now.start, now.grip, by.x, by.y, page, free)
    }

    /** The picture as it is being dragged. */
    fun shownRect(picture: MediaRef): Rect {
        val rect = PictureGeometry.rectOf(picture, state.sheet)
        return when (val now = gesture) {
            is Gesture.Resize -> if (now.picture == picture) now.rect else rect
            is Gesture.Move -> if (selection?.pictures?.contains(picture) == true) rect.translate(now.by) else rect
            else -> rect
        }
    }

    // Pages and paper

    fun editPages(edit: PageEdit): Boolean {
        val next = state.edited(edit)
        if (next == null) {
            if (edit is PageEdit.Insert) notice = "This notebook already has $MAX_PAGES pages"
            return false
        }
        unselect()
        keeper.change(next)
        return true
    }

    fun doublePage(index: Int): Boolean {
        val next = state.withPageDoubled(index, maxOf(clock(), (state.media.maxOfOrNull { it.createdAt } ?: 0) + 1))
        if (next == null) { notice = "This notebook already has $MAX_PAGES pages"; return false }
        unselect()
        keeper.change(next)
        return true
    }

    /** Adds a page after [index] and goes to it. */
    fun addPage(index: Int = camera.page) { if (editPages(PageEdit.Insert(index + 1))) camera.showPage(index + 1) }

    fun paper(edit: (PaperSettings) -> PaperSettings) { unselect(); keeper.change(state.copy(paper = edit(state.paper))) }

    // Tools and history

    fun use(tool: InkTool) = choose { if (tool.isBrush) it.withKind(tool) else it.copy(tool = tool) }
    fun usePen(slot: Int) = choose { it.withPen(slot) }

    fun choose(edit: (ToolChoice) -> ToolChoice) {
        release(null)
        val before = choice.tool
        settings.change(edit)
        if (choice.tool != before) unselect()
    }

    /** One step wider or narrower, for whatever is in hand. */
    fun resizeNib(up: Boolean) = settings.change {
        val by = if (up) 1 else -1
        if (it.tool == InkTool.ERASER) it.copy(eraserRadius = (it.eraserRadius + by * 2).coerceIn(EraserRadiusRange))
        else it.withPreset(it.preset.copy(widthDp = it.preset.widthDp + by * if (it.preset.tool == InkTool.HIGHLIGHTER) 2f else 0.5f))
    }

    fun undo() { release(null); unselect(); keeper.undo() }
    fun redo() { release(null); unselect(); keeper.redo() }

    /** Lets go of one thing at a time. False when there was nothing to let go of. */
    fun escape(): Boolean {
        when {
            gesture != null -> release(null)
            crop != null -> crop = null
            selection != null -> unselect()
            else -> return false
        }
        return true
    }

    /** The note changed elsewhere: what is selected may no longer be there. */
    fun adopt(doc: NoteDoc) {
        val before = state
        keeper.adopt(doc)
        if (state === before) return
        if (gesture !is Gesture.Write && gesture !is Gesture.Pan) release(null)
        unselect()
    }

    private companion object {
        /** How far around a selection a drag still takes hold of it, in dp. */
        const val GRAB = 10f
    }
}
