package com.example.fucknotes.data.ink

import androidx.ink.brush.Brush
import androidx.ink.brush.BrushFamily
import androidx.ink.geometry.Box
import androidx.ink.geometry.ImmutableBox
import androidx.ink.strokes.ImmutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import com.example.fucknotes.data.model.InkTool

/**
 * An Ink API stroke plus the tool that drew it.
 *
 * The tool is carried alongside rather than recovered from [Stroke.brush] because a [BrushFamily]
 * is an opaque native handle — tagging at creation time is exact, cheap and survives a round trip
 * through storage.
 *
 * A stroke that comes from storage waits to have its outline built until something draws or
 * touches it. The outline is most of what a stroke costs, in time and in memory, and of a long
 * notebook only a few pages are ever on screen.
 */
class InkStroke private constructor(
    val brush: Brush,
    val inputs: ImmutableStrokeInputBatch,
    val tool: InkTool,
    /** Optional clean-shape metadata; null keeps ordinary handwriting compact. */
    val shape: InkShape?,
    @Volatile private var outlined: Stroke?,
    /**
     * Never smaller than the ink, and the same for the life of the stroke, because the page caches
     * and the index file strokes by it. Measured on the outline when the stroke came with one;
     * otherwise the path with room for the pen around it.
     */
    val bounds: Box?,
) {
    constructor(stroke: Stroke, tool: InkTool, shape: InkShape? = null) :
        this(stroke.brush, stroke.inputs, tool, shape, stroke, stroke.shape.computeBoundingBox())

    /** The stored form of the pen's path, once it is known; the stroke never changes, so neither does it. */
    @Volatile
    internal var storedInputs: String? = null

    /** The stroke with its outline, built on first use and kept. */
    val stroke: Stroke
        get() = outlined ?: synchronized(this) { outlined ?: outline(brush).also { outlined = it } }

    val built: Boolean get() = outlined != null

    /**
     * A new outline that nothing keeps. A path Ink cannot outline shows nothing, but stays in the
     * note: what is stored is the path, and losing it because of its drawing would be worse.
     */
    internal fun outline(brush: Brush): Stroke =
        runCatching { Stroke(brush, inputs) }.getOrElse { Stroke(brush, ImmutableStrokeInputBatch.EMPTY) }

    fun copy(stroke: Stroke = this.stroke, tool: InkTool = this.tool, shape: InkShape? = this.shape) =
        InkStroke(stroke, tool, shape)

    /** Ink strokes compare by which path they hold: two that look alike are still two strokes. */
    override fun equals(other: Any?) = this === other ||
        other is InkStroke && inputs === other.inputs && brush == other.brush && tool == other.tool && shape == other.shape

    override fun hashCode() = System.identityHashCode(inputs) * 31 + tool.hashCode()

    internal companion object {
        fun unbuilt(brush: Brush, stored: StoredInputs, tool: InkTool, shape: InkShape?) =
            InkStroke(brush, stored.batch, tool, shape, null, stored.box?.let { around(it, brush.size) })

        /**
         * Half a pen width reaches every point of the path. The other half and the margin are for
         * pressure, slanted tips and a smoothed path swinging a little wide of a sharp turn.
         */
        private fun around(path: Box, size: Float): Box {
            val room = size + MARGIN
            return ImmutableBox.fromTwoPoints(path.xMin - room, path.yMin - room, path.xMax + room, path.yMax + room)
        }

        private const val MARGIN = 3f
    }
}
