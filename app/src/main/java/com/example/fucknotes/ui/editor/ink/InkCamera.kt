package com.example.fucknotes.ui.editor.ink

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.spring
import androidx.compose.animation.splineBasedDecay
import androidx.compose.ui.unit.Density
import kotlin.math.abs
import androidx.compose.runtime.Composable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.platform.LocalDensity
import com.example.fucknotes.data.ink.NotebookLayout
import com.example.fucknotes.data.ink.PageSpec

/** Each editor entry saves its own viewport across activity and process recreation. */
@Composable
fun rememberInkCamera(noteId: Long): InkCamera {
    val density = LocalDensity.current.density
    return rememberSaveable(noteId, saver = InkCamera.saver(density)) { InkCamera(density) }
}

/**
 * The "camera" over the infinite page.
 *
 * World coordinates are density-independent (1 world unit == 1 dp), so a note drawn on a phone and
 * reopened on a tablet keeps its physical size. The camera maps world to screen pixels:
 *
 * ```
 * screenPx = world * (density * zoom) + pan
 * ```
 *
 * Ink needs the reverse of that for [androidx.ink.authoring.compose.InProgressStrokes], and the
 * forward form for drawing finished strokes, so both are exposed.
 */
@Stable
class InkCamera(density: Float) {

    var density: Float = density
        internal set(value) {
            if (field == value) return
            pendingPosition = position()
            field = value
        }

    var zoom: Float by mutableFloatStateOf(1f)
        private set

    var panX: Float by mutableFloatStateOf(0f)
        private set

    var panY: Float by mutableFloatStateOf(0f)
        private set

    /**
     * Width of the page column the camera is confined to, in world units.
     *
     * Zero is canvas mode — an endless sheet with nothing to bump into. Anything larger is notebook
     * mode, where the column is centred when it fits on screen and cannot be dragged off the edge
     * when it does not, so the page always stays under the pen.
     */
    var columnWidthDp: Float = 0f
        private set

    var viewportWidthPx by mutableFloatStateOf(0f)
        private set

    /** Read by the page counter, which has to know how much of the column is on screen. */
    var viewportHeightPx: Float by mutableFloatStateOf(0f)
        private set

    private var columnHeightDp = 0f
    private var topInsetPx = 0f

    /** A notebook opens with its page fitted to the window; after that the user's zoom stands. */
    private var fittedColumn = false

    /** [fitted]: the page filled its window, so it should fill the next one too, whatever its size. */
    internal data class Position(
        val zoom: Float, val centreX: Float, val centreY: Float, val fitted: Boolean = false,
    )
    private var pendingPosition: Position? = null

    internal fun restore(position: Position) {
        if (position.zoom !in MIN_ZOOM..MAX_ZOOM || !position.centreX.isFinite() || !position.centreY.isFinite()) return
        zoom = position.zoom
        pendingPosition = position
    }

    internal fun position(): Position? = pendingPosition ?: if (viewportWidthPx > 0f && viewportHeightPx > 0f) {
        val centre = screenToWorld(Offset(viewportWidthPx / 2f, viewportHeightPx / 2f))
        Position(zoom, centre.x, centre.y, columnWidthDp > 0f && kotlin.math.abs(columnWidthDp * scale - viewportWidthPx) < 2f)
    } else null

    /** Combined world-unit to screen-pixel factor. */
    val scale: Float get() = density * zoom

    /** Told by the surface on every layout; re-clamps in case the window or the mode changed. */
    fun configure(columnWidthDp: Float, viewportWidthPx: Float, viewportHeightPx: Float, columnHeightDp: Float = 0f, topInsetPx: Float = 0f, pageStrideDp: Float = 0f) {
        // A restored camera waits for real bounds; a transient zero-size layout must not consume
        // its saved position or mark the initial page-width fit as complete.
        if (viewportWidthPx <= 0f || viewportHeightPx <= 0f) return
        val resized = this.viewportWidthPx != viewportWidthPx || this.viewportHeightPx != viewportHeightPx
        val changed = this.columnWidthDp != columnWidthDp ||
            resized || this.topInsetPx != topInsetPx || this.columnHeightDp != columnHeightDp || pendingPosition != null
        if (!changed) return
        pullTo(0f)
        val opening = !fittedColumn
        val anchor = pendingPosition ?: if (resized) position() else null
        this.columnWidthDp = columnWidthDp
        this.viewportWidthPx = viewportWidthPx
        this.viewportHeightPx = viewportHeightPx
        this.columnHeightDp = columnHeightDp
        this.topInsetPx = topInsetPx
        if (columnWidthDp <= 0f) {
            fittedColumn = false
        } else if (!fittedColumn) {
            if (anchor == null) { fitColumnWidth(); panY = topInsetPx }
            fittedColumn = true
        }
        if (anchor != null) {
            zoom = anchor.zoom
            if (anchor.fitted) fitColumnWidth()
            panX = viewportWidthPx / 2f - anchor.centreX * scale
            panY = viewportHeightPx / 2f - anchor.centreY * scale
            pendingPosition = null
            if (opening) clearBars(pageStrideDp)
        }
        clampToColumn()
    }

    /**
     * A note opens with the top of its page in the clear. Scrolling may take a page under the
     * bars; coming back to one that was left with its first lines behind them should not.
     */
    private fun clearBars(pageStrideDp: Float) {
        if (columnWidthDp <= 0f || topInsetPx <= 0f) return
        val stride = pageStrideDp * scale
        val page = if (stride > 0f) kotlin.math.floor((topInsetPx - panY) / stride).coerceAtLeast(0f) else 0f
        val top = panY + page * stride
        if (top > topInsetPx - 2f * topInsetPx && top < topInsetPx) panY += topInsetPx - top
    }

    /** Sets the zoom so a page fills the window's width, the way a notebook is meant to be read. */
    fun fitColumnWidth() {
        if (columnWidthDp <= 0f || viewportWidthPx <= 0f) return
        zoom = (viewportWidthPx / (columnWidthDp * density)).coerceIn(MIN_ZOOM, MAX_ZOOM)
    }

    /** Applies a pinch: [factor] around [centroid], plus a drag of [panDelta]. All in pixels. */
    fun transformBy(factor: Float, centroid: Offset, panDelta: Offset) {
        if (factor == 1f) { dragBy(panDelta); return }
        pullTo(0f)
        val target = (zoom * factor).coerceIn(MIN_ZOOM, MAX_ZOOM)
        // Recompute the effective factor after clamping so the centroid stays put at the limits.
        val applied = target / zoom
        panX = centroid.x - (centroid.x - panX) * applied + panDelta.x
        panY = centroid.y - (centroid.y - panY) * applied + panDelta.y
        zoom = target
        clampToColumn()
    }

    private var momentum: Job? = null

    internal fun stopFling() {
        momentum?.cancel()
        momentum = null
    }

    /** The hand is gone without a flick: anything pulled past the end springs back. */
    internal val pulled: Boolean get() = over != 0f

    /** How far the finger has pulled past the first or last page; [stretch] is what is shown of it. */
    private var over = 0f
    private val stretch: Float get() = rubber(over, viewportHeightPx)

    private fun pullTo(value: Float) {
        val base = panY - stretch
        over = value
        panY = base + stretch
    }

    /** A drag by hand: at either end of the notebook the page gives, more and more reluctantly. */
    internal fun dragBy(delta: Offset) {
        if (columnWidthDp <= 0f) { panBy(delta); return }
        var dy = delta.y
        if (over != 0f) {
            val next = over + dy
            if (next * over > 0f) { pullTo(next); panBy(Offset(delta.x, 0f)); return }
            pullTo(0f)
            dy = next
        }
        val before = panY
        panBy(Offset(delta.x, dy))
        val left = dy - (panY - before)
        if (abs(left) > 0.01f) pullTo(left)
    }

    /**
     * Lets the page go with the speed the hand gave it. The curve is the one every Android list
     * uses, so a flick carries as far here as anywhere else on the tablet, and a flick that
     * reaches the end of the notebook spends what is left of it against the edge.
     */
    internal fun fling(scope: CoroutineScope, velocity: Offset) {
        momentum?.cancel()
        momentum = null
        if (columnWidthDp <= 0f) return
        if (over != 0f) { momentum = scope.launch(RealTime) { settle(0f) }; return }
        val slow = MIN_FLING_DP * density
        if (abs(velocity.y) < slow && abs(velocity.x) < slow) return
        val decay = splineBasedDecay<Float>(Density(density))
        momentum = scope.launch(RealTime) {
            if (abs(velocity.x) >= slow) launch {
                var previous = 0f
                AnimationState(0f, velocity.x).animateDecay(decay) {
                    val before = panX
                    panBy(Offset(value - previous, 0f))
                    if (before == panX && value != previous) cancelAnimation()
                    previous = value
                }
            }
            if (abs(velocity.y) >= slow) {
                var previous = 0f
                var edge = 0f
                AnimationState(0f, velocity.y.coerceIn(-MAX_FLING_DP * density, MAX_FLING_DP * density)).animateDecay(decay) {
                    val before = panY
                    val step = value - previous
                    panBy(Offset(0f, step))
                    if (abs(step - (panY - before)) > 0.5f) { edge = this.velocity; cancelAnimation() }
                    previous = value
                }
                if (edge != 0f) settle(edge)
            }
        }
    }

    private suspend fun settle(velocity: Float) {
        AnimationState(over, velocity).animateTo(0f, spring(Spring.DampingRatioNoBouncy, 170f)) { pullTo(value) }
        pullTo(0f)
    }

    /** Single-finger / two-finger drag with no scaling. */
    fun panBy(delta: Offset) {
        panX += delta.x
        panY += delta.y
        clampToColumn()
    }

    /** Typed content owns its scroll position; annotations use exactly the same pixel offset. */
    fun followContentScroll(offsetPx: Int) {
        pendingPosition = null
        zoom = 1f
        panX = 0f
        panY = -offsetPx.toFloat()
    }

    /**
     * Which page is under the middle of the window, counting from zero.
     *
     * Taken at the centre rather than at the top edge so the counter changes when the page you are
     * actually writing on changes, not the moment a previous page's last line leaves the screen.
     */
    fun pageAtCentre(spec: PageSpec): Int {
        val stride = NotebookLayout.strideOf(spec)
        if (stride <= 0f || scale <= 0f) return 0
        val centreWorld = pendingPosition?.centreY ?: ((viewportHeightPx / 2f - panY) / scale)
        return NotebookLayout.pageIndexAt(centreWorld, spec).coerceAtLeast(0)
    }

    /** Puts the top of [index] just below the top of the window. */
    fun goToPage(index: Int, spec: PageSpec) {
        stopFling()
        pullTo(0f)
        val target = index.coerceAtLeast(0)
        // Page controls may append immediately before the layout reports its new height.
        columnHeightDp = maxOf(columnHeightDp, NotebookLayout.topOf(target, spec) + spec.heightDp)
        panY = topInsetPx - NotebookLayout.topOf(target, spec) * scale
        clampToColumn()
    }

    fun reset() {
        stopFling()
        pullTo(0f)
        pendingPosition = null
        zoom = 1f
        panX = 0f
        panY = topInsetPx
        // In a notebook "reset" means back to a full page, not back to 100%.
        fitColumnWidth()
        clampToColumn()
    }

    /**
     * Keeps a notebook page in view.
     *
     * Sideways the column is pinned: centred while it is narrower than the window, otherwise held
     * so neither margin can be dragged past the edge. Downwards nothing stops the user — a notebook
     * grows a page at a time — but the first page cannot be pushed off the top.
     */
    private fun clampToColumn() {
        if (columnWidthDp <= 0f || viewportWidthPx <= 0f) return
        val columnPx = columnWidthDp * scale
        panX = if (columnPx <= viewportWidthPx) {
            (viewportWidthPx - columnPx) / 2f
        } else {
            panX.coerceIn(viewportWidthPx - columnPx, 0f)
        }
        panY = if (columnHeightDp > 0f) {
            panY.coerceIn(minOf(topInsetPx, viewportHeightPx - columnHeightDp * scale), topInsetPx)
        } else panY.coerceAtMost(topInsetPx)
    }

    /** Screen pixels to world units — what Ink calls `pointerEventToWorldTransform`. */
    fun screenToWorld(): Matrix = Matrix().apply {
        // Compose post-multiplies, so this reads as scale(1/s) ∘ translate(-pan).
        val inverse = 1f / scale
        scale(inverse, inverse)
        translate(-panX, -panY)
    }

    /** World units to screen pixels, for rendering finished strokes. */
    fun worldToScreen(): android.graphics.Matrix = android.graphics.Matrix().apply {
        setScale(scale, scale)
        postTranslate(panX, panY)
    }

    /** The middle of what is on screen, in world units; null before the page has been laid out. */
    internal fun centre(): Offset? = view()?.center

    /** What is on screen, in world units; null before the page has been laid out. */
    internal fun view(): androidx.compose.ui.geometry.Rect? = if (viewportWidthPx <= 0f || viewportHeightPx <= 0f) null
        else visibleWorldBounds(viewportWidthPx, viewportHeightPx).let { androidx.compose.ui.geometry.Rect(it.left, it.top, it.right, it.bottom) }

    fun screenToWorld(point: Offset): Offset =
        Offset((point.x - panX) / scale, (point.y - panY) / scale)

    /** The world-space rectangle currently on screen, used to cull strokes before drawing. */
    fun visibleWorldBounds(widthPx: Float, heightPx: Float): WorldRect {
        val topLeft = screenToWorld(Offset.Zero)
        val bottomRight = screenToWorld(Offset(widthPx, heightPx))
        return WorldRect(topLeft.x, topLeft.y, bottomRight.x, bottomRight.y)
    }

    companion object {
        const val MIN_ZOOM = 0.25f
        const val MAX_ZOOM = 8f
        private const val MIN_FLING_DP = 50f
        private const val MAX_FLING_DP = 12_000f

        /** Resistance that grows with the pull and never shows more than half of [extent]. */
        internal fun rubber(pull: Float, extent: Float): Float {
            if (pull == 0f || extent <= 0f) return 0f
            val limit = extent * 0.5f
            return (1f - 1f / (abs(pull) * 0.5f / limit + 1f)) * limit * if (pull > 0f) 1f else -1f
        }

        /** Save world coordinates rather than pixels so a new window size or density keeps place. */
        fun saver(density: Float): Saver<InkCamera, Any> = listSaver(
            save = { camera ->
                camera.position()?.let { listOf(it.zoom, it.centreX, it.centreY) } ?: emptyList()
            },
            restore = { values ->
                InkCamera(density).apply {
                    if (values.size == 3) restore(Position(values[0], values[1], values[2]))
                }
            },
        )
    }
}

/**
 * Scrolling is not decoration. With "Animator duration scale" off, Android's own lists still glide,
 * while a Compose animation jumps straight to its end — the page would leap at every flick.
 */
private object RealTime : androidx.compose.ui.MotionDurationScale {
    override val scaleFactor: Float get() = 1f
}

data class WorldRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun overlaps(l: Float, t: Float, r: Float, b: Float): Boolean =
        l <= right && r >= left && t <= bottom && b >= top
}
