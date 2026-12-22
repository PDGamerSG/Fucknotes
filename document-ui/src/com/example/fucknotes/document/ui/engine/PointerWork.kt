package com.example.fucknotes.document.ui.engine

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.splineBasedDecay
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.Density
import com.example.fucknotes.document.Block
import com.example.fucknotes.document.ContentsBlock
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.edit.DocPosition
import com.example.fucknotes.document.edit.DocSelection
import com.example.fucknotes.document.edit.formatAt
import com.example.fucknotes.document.edit.length
import com.example.fucknotes.document.edit.locate
import com.example.fucknotes.document.edit.moveBlock
import com.example.fucknotes.document.edit.moved
import com.example.fucknotes.document.edit.ordered
import com.example.fucknotes.document.edit.resizeColumn
import com.example.fucknotes.document.edit.selectBlock
import com.example.fucknotes.document.edit.updateImage
import com.example.fucknotes.document.edit.wordAround
import com.example.fucknotes.document.ui.PageRequest
import com.example.fucknotes.document.ui.SelectionInfo
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** What a drag is doing right now; the overlay draws it, and letting go makes it an edit. */
internal sealed interface Dragging {
    data class Reshape(val picture: ImageBlock, val frame: PictureFrame) : Dragging
    /** [at] is the finger, [index] the block it would stand in front of, [line] where that is on the page. */
    data class Move(val picture: ImageBlock, val frame: PictureFrame, val at: Offset, val index: Int, val page: Int, val line: Rect?) : Dragging
    data class Column(val table: String, val column: Int, val from: Offset, val by: Float) : Dragging
}

/** Mouse, finger and pen on the pages. */
internal class PointerWork(private val editing: Editing, private val scope: CoroutineScope, private val showKeyboard: () -> Unit) {
    private val view get() = editing.view
    var dragging by mutableStateOf<Dragging?>(null)
        private set
    val touch: Boolean get() = editing.touch
    /** The page has the keyboard, so caret and handles are to be seen. */
    var focused by mutableStateOf(false)
    /** The bar over the selection, after a finger selected something or tapped the caret. */
    var bar by mutableStateOf(false)
    /** Where the right button was pressed. */
    var menu by mutableStateOf<Offset?>(null)
    var hover by mutableStateOf<Target?>(null)
        private set
    var hoverGrip by mutableStateOf<Grip?>(null)
        private set
    /** The mouse is over a page and not the desk. */
    var overPage by mutableStateOf(false)
        private set
    private var fling: Job? = null

    private var taps = 0
    private var lastTap = 0L
    private var lastPlace = Offset.Zero

    suspend fun PointerInputScope.run() {
        val slop = viewConfiguration.touchSlop
        val held = viewConfiguration.longPressTimeoutMillis
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.first()
                when (event.type) {
                    PointerEventType.Scroll -> scrolled(event)
                    PointerEventType.Press -> if (!change.isConsumed) {
                        fling?.cancel()
                        // A finger may only want to scroll, for which no keyboard needs to come up; so it asks later.
                        if (change.type == PointerType.Mouse) { editing.touch = false; bar = false; editing.focusPage(); mouse(event) } else {
                            val handles = editing.touch && focused
                            editing.touch = true
                            finger(change, slop, held, handles)
                        }
                    }
                    PointerEventType.Move, PointerEventType.Enter -> if (change.type == PointerType.Mouse && !change.pressed) hovered(change.position)
                    PointerEventType.Exit -> { hover = null; hoverGrip = null; overPage = false }
                    else -> Unit
                }
            }
        }
    }

    private fun scrolled(event: PointerEvent) {
        val change = event.changes.first()
        val delta = change.scrollDelta
        val keys = event.keyboardModifiers
        if (if (editing.host.isMac) keys.isMetaPressed || keys.isCtrlPressed else keys.isCtrlPressed) view.zoomTo(view.zoom * (1f - delta.y * 0.08f).coerceIn(0.7f, 1.4f), change.position)
        else {
            val step = WHEEL * view.density
            if (keys.isShiftPressed && delta.x == 0f) view.scrollBy(delta.y * step, 0f) else view.scrollBy(delta.x * step, delta.y * step)
        }
        change.consume()
        hovered(change.position)
    }

    private fun hovered(point: Offset) {
        val frame = editing.pictureFrame()
        hoverGrip = if (editing.readOnly) null else frame?.gripAt(point, 9f * view.density)
        val (_, at) = view.toPage(point)
        val sheet = editing.document.setup
        overPage = at.x in 0f..sheet.width && at.y in 0f..sheet.height
        hover = if (overPage) targetAt(point) else null
    }

    fun targetAt(point: Offset, area: SelectionInfo.Area? = null, reach: Float = 3f): Target? {
        val (page, at) = view.toPage(point)
        val shown = editing.geometry ?: return null
        val real = shown.areaAt(page, at.y)
        // Notes are one click away; the header is not, so that a click above the text lands in the text.
        val wanted = area ?: when {
            real == SelectionInfo.Area.FOOTNOTE -> real
            editing.area == real -> real
            else -> SelectionInfo.Area.BODY
        }
        return shown.hit(page, at.x, at.y, wanted, reach / view.zoom)
    }

    private fun count(point: Offset, time: Long, near: Float): Int {
        taps = if (time - lastTap < 400 && (point - lastPlace).getDistance() < near) taps % 3 + 1 else 1
        lastTap = time
        lastPlace = point
        return taps
    }

    private fun wordAt(position: DocPosition): DocSelection {
        val text = (editing.document.locate(position.block)?.block as? Paragraph)?.text ?: return DocSelection(position)
        val word = wordAround(text, position.offset)
        return DocSelection(DocPosition(position.block, word.first), DocPosition(position.block, word.last + 1))
    }
    private fun paragraphAt(position: DocPosition): DocSelection =
        DocSelection(DocPosition(position.block, 0), DocPosition(position.block, editing.document.locate(position.block)?.block?.length ?: 0))

    /** Grows from the unit first pressed by whole units: letters, words or paragraphs. */
    private fun stretch(first: DocSelection, to: DocPosition, unit: Int): DocSelection {
        if (unit == 1) return DocSelection(first.anchor, to)
        val there = if (unit == 2) wordAt(to) else paragraphAt(to)
        val (start, _) = editing.document.ordered(DocSelection(first.anchor, to))
        val forward = start == first.anchor || to == first.anchor
        return if (forward) DocSelection(first.anchor, there.focus) else DocSelection(first.focus, there.anchor)
    }

    // ---- mouse -------------------------------------------------------------

    private suspend fun AwaitPointerEventScope.mouse(down: PointerEvent) {
        val change = down.changes.first()
        val point = change.position
        change.consume()
        if (down.buttons.isSecondaryPressed) {
            val target = targetAt(point)
            if (target is Target.Object) editing.select(editing.state.selectBlock(target.block), reveal = false)
            else if (target is Target.Text && !isSelected(point)) editing.select(DocSelection(target.position), reveal = false)
            menu = point
            return
        }
        if (!down.buttons.isPrimaryPressed) return
        val frame = editing.pictureFrame()
        if (frame != null && !editing.readOnly) {
            frame.gripAt(point, 9f * view.density)?.let { return pull(frame, it, down.keyboardModifiers.isShiftPressed) }
            if (frame.contains(point) && count(point, change.uptimeMillis, 6f * view.density) == 1) return carry(frame, point)
        }
        val clicks = if (frame?.contains(point) == true) taps else count(point, change.uptimeMillis, 6f * view.density)
        val (page, at) = view.toPage(point)
        val pressedArea = editing.geometry?.areaAt(page, at.y) ?: return
        if (clicks == 2 && switchArea(pressedArea, page)) return
        if (pressedArea == SelectionInfo.Area.HEADER || pressedArea == SelectionInfo.Area.FOOTER) { if (editing.area == pressedArea) editing.marginPage = page }
        val target = targetAt(point) ?: return
        val keys = down.keyboardModifiers
        val main = if (editing.host.isMac) keys.isMetaPressed else keys.isCtrlPressed
        when (target) {
            is Target.Check -> { editing.check(target.block); return }
            is Target.Border -> if (!editing.readOnly) return column(target, point)
            is Target.Entry -> if (main || editing.readOnly || clicks == 2) { editing.goTo(target.heading); return }
                else { editing.document.blocks.filterIsInstance<ContentsBlock>().firstOrNull()?.let { editing.select(editing.state.selectBlock(it), reveal = false) }; return }
            is Target.Object -> {
                editing.select(editing.state.selectBlock(target.block), reveal = false)
                // Picked up in the same press, a picture can be dragged at once.
                editing.pictureFrame()?.let { if (!editing.readOnly) carry(it, point) }
                return
            }
            is Target.Text -> Unit
        }
        val text = target as? Target.Text ?: return
        text.look.link?.let { if (text.over && (main || editing.readOnly)) { editing.follow(it); return } }
        if (text.over && text.look.equation != null && clicks == 2 && !editing.readOnly) { editEquation(text); return }
        val first = when {
            keys.isShiftPressed -> DocSelection(editing.state.selection.anchor, text.position)
            clicks == 2 -> wordAt(text.position)
            clicks == 3 -> paragraphAt(text.position)
            else -> DocSelection(text.position)
        }
        editing.select(first, reveal = false)
        drag(first, if (keys.isShiftPressed) 1 else clicks)
        if (editing.painted != null) editing.paintSelection()
    }

    private fun isSelected(point: Offset): Boolean {
        val (page, at) = view.toPage(point)
        val (parts, cells) = editing.covered
        return editing.geometry?.selectionOn(page, parts, cells, editing.marginPage)?.any { it.contains(at) } == true
    }

    /** Double click in the margin goes to write there, and double click in the text comes back. */
    private fun switchArea(pressed: SelectionInfo.Area, page: Int): Boolean {
        val margin = pressed == SelectionInfo.Area.HEADER || pressed == SelectionInfo.Area.FOOTER
        if (margin && editing.area != pressed) { if (editing.readOnly) return false; editing.editArea(pressed, page); return true }
        return false
    }

    private fun editEquation(text: Target.Text) {
        val paragraph = editing.document.locate(text.position.block)?.block as? Paragraph ?: return
        val at = listOf(text.position.offset - 1, text.position.offset).firstOrNull { it in paragraph.text.indices && paragraph.formatAt(it).equation == text.look.equation } ?: return
        editing.select(DocSelection(DocPosition(paragraph.id, at), DocPosition(paragraph.id, at + 1)))
        editing.ask(PageRequest.Equation(text.look.equation))
    }

    /** Selects as far as the pointer goes, scrolling while it is held past an edge. */
    private suspend fun AwaitPointerEventScope.drag(first: DocSelection, unit: Int) {
        val area = editing.area
        var point: Offset
        follow { change, _ ->
            point = change.position
            val inside = Offset(point.x, point.y.coerceIn(1f, view.height - 1f))
            val to = when (val target = targetAt(inside, area)) {
                is Target.Text -> target.position
                is Target.Check -> DocPosition(target.block, 0)
                is Target.Object -> DocPosition(target.block.id, if (isBelowAnchor(target.block)) 1 else 0)
                else -> null
            }
            if (to != null) { val next = stretch(first, to, unit); if (next != editing.state.selection) editing.select(next, reveal = false) }
        }
    }

    private fun isBelowAnchor(block: Block): Boolean {
        val ids = editing.document.blocks
        val anchor = editing.state.selection.anchor.block
        return ids.indexOfFirst { it.id == block.id } >= ids.indexOfFirst { it.id == anchor }
    }

    /** Runs [moved] for each move until the button or finger is up, and again and again while it waits past the top or bottom edge. */
    private suspend inline fun AwaitPointerEventScope.follow(crossinline moved: (PointerInputChange, PointerEvent) -> Unit): PointerInputChange? {
        var last: Pair<PointerInputChange, PointerEvent>? = null
        while (true) {
            val held = last
            val beyond = held?.first?.position?.y?.let { y -> if (y < 0f) y else if (y > view.height) y - view.height else 0f } ?: 0f
            val event = if (beyond == 0f) awaitPointerEvent() else withTimeoutOrNull(16) { awaitPointerEvent() }
            if (event == null) {
                view.scrollBy(0f, beyond.coerceIn(-240f, 240f) * 0.2f)
                moved(held!!.first, held.second)
                continue
            }
            val change = event.changes.first()
            change.consume()
            if (!change.pressed) return change
            last = change to event
            moved(change, event)
        }
    }

    private suspend fun AwaitPointerEventScope.pull(frame: PictureFrame, grip: Grip, free: Boolean) {
        var next: ImageBlock? = null
        follow { change, event ->
            val pulled = frame.pulled(grip, change.position, frame.width / frame.block.width.coerceAtLeast(1f), editing.document.setup.contentWidth, free || event.keyboardModifiers.isShiftPressed)
            next = pulled
            dragging = Dragging.Reshape(pulled, frame)
        }
        dragging = null
        next?.let { editing.commit(editing.state.updateImage(it)) }
    }

    /** Takes the picture along; it can be put down between any two blocks. */
    private suspend fun AwaitPointerEventScope.carry(frame: PictureFrame, from: Offset) {
        var move: Dragging.Move? = null
        follow { change, _ ->
            if (move != null || (change.position - from).getDistance() > 6f * view.density) {
                move = placeFor(frame, change.position)
                dragging = move
            }
        }
        dragging = null
        move?.let { editing.commit(editing.state.moveBlock(it.picture.id, it.index)) }
    }

    private fun placeFor(frame: PictureFrame, point: Offset): Dragging.Move {
        val (page, at) = view.toPage(point)
        val shown = editing.geometry!!
        val items = shown.layout.pages[page].items.filter { it.block.id != frame.block.id }
        val below = items.firstOrNull { at.y < it.y + it.height / 2 }
        val beside = below ?: items.lastOrNull()
        val index = beside?.let { b -> editing.document.blocks.indexOfFirst { it.id == b.block.id } + if (below == null) 1 else 0 } ?: editing.document.blocks.indexOfFirst { it.id == frame.block.id }
        val setup = editing.document.setup
        val y = beside?.let { if (below != null) it.y - 2f else it.y + it.height + 2f }
        return Dragging.Move(frame.block, frame, point, index, page, y?.let { Rect(setup.marginLeft, it - 1f, setup.width - setup.marginRight, it + 1f) })
    }

    private suspend fun AwaitPointerEventScope.column(border: Target.Border, from: Offset) {
        var by = 0f
        follow { change, _ ->
            by = (change.position.x - from.x) / view.scale
            dragging = Dragging.Column(border.table, border.column, from, by)
        }
        dragging = null
        if (abs(by) > 0.5f) editing.commit(editing.state.resizeColumn(border.table, border.column, by))
    }

    // ---- finger and pen ----------------------------------------------------

    private suspend fun AwaitPointerEventScope.finger(down: PointerInputChange, slop: Float, held: Long, handles: Boolean) {
        val start = down.position
        val frame = editing.pictureFrame()
        if (frame != null && !editing.readOnly) frame.gripAt(start, 22f * view.density)?.let { down.consume(); return pull(frame, it, free = false) }
        if (handles) handleAt(start)?.let { down.consume(); return dragHandle(it, start, slop) }
        val tracker = VelocityTracker().also { it.addPosition(down.uptimeMillis, start) }
        val deadline = down.uptimeMillis + held
        var last = start
        while (true) {
            val event = withTimeoutOrNull(maxOf(1L, deadline - down.uptimeMillis)) { awaitPointerEvent() }
            if (event == null) { longPress(start, frame); return }
            if (event.changes.count { it.pressed } > 1) return pinch(event)
            val change = event.changes.firstOrNull { it.id == down.id } ?: return
            tracker.addPosition(change.uptimeMillis, change.position)
            if (!change.pressed) { change.consume(); return tapped(start, change.uptimeMillis) }
            if ((change.position - start).getDistance() > slop) { last = change.position; change.consume(); break }
        }
        pan(down.id, last, tracker)
    }

    private suspend fun AwaitPointerEventScope.pan(id: PointerId, from: Offset, tracker: VelocityTracker) {
        var last = from
        bar = false
        while (true) {
            val event = awaitPointerEvent()
            if (event.changes.count { it.pressed } > 1) return pinch(event)
            val change = event.changes.firstOrNull { it.id == id } ?: return
            tracker.addPosition(change.uptimeMillis, change.position)
            change.consume()
            if (!change.pressed) break
            view.scrollBy(last.x - change.position.x, last.y - change.position.y)
            last = change.position
        }
        val velocity = tracker.calculateVelocity()
        fling = scope.launch {
            launch { glide(-velocity.y) { view.scrollBy(0f, it).y } }
            if (view.maxScrollX > 0f) launch { glide(-velocity.x) { view.scrollBy(it, 0f).x } }
        }
    }

    private suspend fun glide(velocity: Float, scroll: (Float) -> Float) {
        if (abs(velocity) < 50f) return
        var before = 0f
        AnimationState(0f, velocity).animateDecay(splineBasedDecay(Density(view.density))) {
            val step = value - before
            before = value
            if (abs(scroll(step) - step) > 0.5f) cancelAnimation()
        }
    }

    private suspend fun AwaitPointerEventScope.pinch(first: PointerEvent) {
        var event = first
        while (true) {
            val fingers = event.changes.filter { it.pressed }
            if (fingers.size < 2) break
            val center = (fingers[0].position + fingers[1].position) / 2f
            val before = (fingers[0].previousPosition + fingers[1].previousPosition) / 2f
            val now = (fingers[0].position - fingers[1].position).getDistance()
            val then = (fingers[0].previousPosition - fingers[1].previousPosition).getDistance()
            view.scrollBy(before.x - center.x, before.y - center.y)
            if (then > 1f && now > 1f) view.zoomTo(view.zoom * now / then, center)
            event.changes.forEach { it.consume() }
            event = awaitPointerEvent()
        }
        // The finger left behind does not go on to scroll or tap.
        while (event.changes.any { it.pressed }) { event = awaitPointerEvent(); event.changes.forEach { it.consume() } }
    }

    private fun tapped(point: Offset, time: Long) {
        val clicks = count(point, time, 24f * view.density)
        val (page, at) = view.toPage(point)
        val pressedArea = editing.geometry?.areaAt(page, at.y) ?: return
        if (clicks == 2 && switchArea(pressedArea, page)) return showKeyboard()
        when (val target = targetAt(point, reach = 0f)) {
            is Target.Check -> editing.check(target.block)
            is Target.Object -> { editing.focusPage(); editing.select(editing.state.selectBlock(target.block), reveal = false); bar = true }
            is Target.Entry -> editing.goTo(target.heading)
            is Target.Text -> {
                val link = target.look.link
                if (link != null && target.over && editing.readOnly) return editing.follow(link)
                if (target.over && target.look.equation != null && clicks == 2 && !editing.readOnly) return editEquation(target)
                val again = editing.state.selection.collapsed && editing.state.caret == target.position && clicks == 1
                editing.select(if (clicks == 2) wordAt(target.position) else if (clicks == 3) paragraphAt(target.position) else DocSelection(target.position), reveal = false)
                // A second tap on the caret asks for Paste; a tap on a link offers to open it.
                bar = clicks > 1 || again && !bar || link != null && target.over
                if (editing.painted != null) editing.paintSelection()
                editing.focusPage()
                if (!editing.readOnly) showKeyboard()
            }
            is Target.Border, null -> Unit
        }
    }

    private suspend fun AwaitPointerEventScope.longPress(point: Offset, frame: PictureFrame?) {
        if (frame?.contains(point) == true && !editing.readOnly) { bar = false; return carry(frame, point) }
        editing.focusPage()
        when (val target = targetAt(point, reach = 0f)) {
            is Target.Object -> {
                editing.select(editing.state.selectBlock(target.block), reveal = false)
                editing.pictureFrame()?.let { if (!editing.readOnly) carry(it, point) }
            }
            is Target.Text -> {
                val first = wordAt(target.position)
                editing.select(first, reveal = false)
                bar = false
                drag(first, 2)
            }
            else -> follow { _, _ -> }
        }
        bar = true
    }

    /** The drops under a touch selection. With nothing selected there is one, under the caret. */
    enum class Handle { CARET, ANCHOR, FOCUS }

    fun handlePlaces(): Map<Handle, Offset> {
        if (!touch || !focused || editing.selectedImage != null) return emptyMap()
        val shown = editing.geometry ?: return emptyMap()
        fun foot(position: DocPosition) = shown.caret(position, editing.marginPage)?.let { view.toScreen(it.page, it.x, it.bottom) }
        val selection = editing.state.selection
        if (selection.collapsed) return if (editing.readOnly) emptyMap() else listOfNotNull(foot(selection.focus)?.let { Handle.CARET to it }).toMap()
        return listOfNotNull(foot(selection.anchor)?.let { Handle.ANCHOR to it }, foot(selection.focus)?.let { Handle.FOCUS to it }).toMap()
    }

    private fun handleAt(point: Offset): Handle? {
        val reach = 24f * view.density
        return handlePlaces().map { (handle, at) -> handle to (at + Offset(0f, HANDLE * view.density) - point).getDistance() }.filter { it.second < reach }.minByOrNull { it.second }?.first
    }

    private suspend fun AwaitPointerEventScope.dragHandle(handle: Handle, start: Offset, slop: Float) {
        // The finger is under the line it means, by as much as it was when it took the handle.
        val lift = (handlePlaces()[handle] ?: return) - start - Offset(0f, 6f * view.density)
        val area = editing.area
        val still = if (handle == Handle.ANCHOR) editing.state.selection.focus else editing.state.selection.anchor
        val before = bar
        bar = false
        var dragged = false
        val end = follow { change, _ ->
            if (!dragged && (change.position - start).getDistance() <= slop) return@follow
            dragged = true
            val target = targetAt(change.position + lift, area) as? Target.Text ?: return@follow
            val next = if (handle == Handle.CARET) DocSelection(target.position) else if (target.position == still) return@follow else DocSelection(still, target.position)
            if (next != editing.state.selection) editing.select(next, reveal = false)
        }
        if (!dragged) {
            // A handle hangs over the line below, where a tap may mean the words. On the drop itself it asks for the bar.
            val drop = handlePlaces()[handle]?.plus(Offset(0f, HANDLE * view.density))
            if (drop == null || (drop - start).getDistance() > HANDLE * view.density) { if (end != null) tapped(start, end.uptimeMillis); return }
            if (handle == Handle.CARET) { bar = !before; editing.focusPage(); if (!editing.readOnly) showKeyboard(); return }
        }
        bar = true
    }

    companion object {
        /** Down from the end of the selection to the middle of its handle. */
        const val HANDLE = 10f
        private const val WHEEL = 52f
    }
}
