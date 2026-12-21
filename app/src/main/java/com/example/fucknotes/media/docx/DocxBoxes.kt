package com.example.fucknotes.media.docx

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.StaticLayout
import android.text.TextPaint

internal class Edge(val width: Float, val color: Int)

/**
 * Something already laid out to a width. A page takes a slice of it, from one of its [cuts] to
 * another, so text breaks between lines and tables between rows.
 */
internal abstract class Box {
    var before = 0f
    var after = 0f
    var pageBreak = false
    var keepNext = false
    /** Paragraphs of one style can drop the space between them. */
    var style: String? = null
    var contextual = false
    abstract val height: Float
    /** Offsets from the top where a page may end, in order; the last is [height]. */
    abstract val cuts: List<Float>
    open val header: Float get() = 0f
    /** Draws what lies between [from] and [to], with offset [from] landing on [y]. */
    abstract fun draw(canvas: Canvas, x: Float, y: Float, from: Float, to: Float)
}

/** A picture placed over or behind the text rather than in it. */
internal class Floating(val bitmap: Bitmap?, val width: Float, val height: Float, val left: Float?, val top: Float?, val x: Float, val y: Float)

internal class ParagraphBox(
    private val layout: StaticLayout, private val left: Float, private val width: Float,
    private val marker: String?, private val markerX: Float, private val markerPaint: TextPaint?,
    private val fill: Int?, private val edges: Map<String, Edge>, val floating: List<Floating>,
) : Box() {
    override val height = layout.height.toFloat()
    override val cuts: List<Float> = List(layout.lineCount) { layout.getLineBottom(it).toFloat() }

    override fun draw(canvas: Canvas, x: Float, y: Float, from: Float, to: Float) {
        val top = y - from
        fill?.let { canvas.drawRect(x + left, y, x + left + width, y + to - from, Paint().apply { color = it }) }
        if (from == 0f) {
            // Placed on the page when it says so, otherwise from this paragraph.
            floating.forEach { f ->
                val fx = f.left ?: (x + f.x)
                val fy = f.top ?: (y + f.y)
                drawPicture(canvas, f.bitmap, RectF(fx, fy, fx + f.width, fy + f.height))
            }
            if (marker != null && markerPaint != null) canvas.drawText(marker, x + markerX, y + layout.getLineBaseline(0), markerPaint)
        }
        canvas.save()
        if (from > 0f || to < height) canvas.clipRect(0f, y, 10_000f, y + to - from)
        canvas.translate(x + left, top)
        layout.draw(canvas)
        canvas.restore()
        if (edges.isNotEmpty()) {
            val l = x + left - 2f; val r = x + left + width + 2f; val b = y + to - from
            if (from == 0f) edges["top"]?.line(canvas, l, y - 1f, r, y - 1f)
            if (to == height) edges["bottom"]?.line(canvas, l, b + 1f, r, b + 1f)
            edges["left"]?.line(canvas, l, y, l, b)
            edges["right"]?.line(canvas, r, y, r, b)
        }
    }
}

internal class TableCell(
    val x: Float, val width: Float, val boxes: List<Box>, val fill: Int?, val edges: Map<String, Edge>,
    val padLeft: Float, val padTop: Float, val padBottom: Float, val align: String?, val continues: Boolean,
) {
    val content: Float = boxes.stackHeight()
}

internal class TableRow(val cells: List<TableCell>, minimum: Float, val header: Boolean) {
    val height = maxOf(minimum, cells.maxOfOrNull { it.content + it.padTop + it.padBottom } ?: 0f, 4f)
}

internal class TableBox(private val rows: List<TableRow>, private val offset: Float) : Box() {
    private val tops = FloatArray(rows.size + 1).also { t -> rows.forEachIndexed { i, r -> t[i + 1] = t[i] + r.height } }
    override val height = tops.last()
    override val header = rows.takeWhile { it.header }.takeIf { it.size < rows.size }.orEmpty().sumOf { it.height.toDouble() }.toFloat()
    override val cuts: List<Float> = buildList {
        rows.forEachIndexed { i, row ->
            // A row too tall for any page may also end between the lines of its longest cell.
            if (row.height > SPLIT_ROWS_OVER) row.cells.maxByOrNull { it.content }?.let { cell ->
                var at = tops[i] + cell.padTop
                cell.boxes.forEach { box ->
                    at += box.before
                    box.cuts.forEach { cut -> if (at + cut < tops[i + 1]) add(at + cut) }
                    at += box.height + box.after
                }
            }
            add(tops[i + 1])
        }
    }

    override fun draw(canvas: Canvas, x: Float, y: Float, from: Float, to: Float) {
        rows.forEachIndexed { i, row ->
            if (tops[i + 1] <= from || tops[i] >= to) return@forEachIndexed
            val whole = tops[i] >= from && tops[i + 1] <= to
            canvas.save()
            if (!whole) canvas.clipRect(0f, y - 1f, 10_000f, y + to - from + 1f)
            val top = y + tops[i] - from
            row.cells.forEach { cell ->
                val l = x + offset + cell.x; val r = l + cell.width; val b = top + row.height
                cell.fill?.let { canvas.drawRect(l, top, r, b, Paint().apply { color = it }) }
                val spare = row.height - cell.content - cell.padTop - cell.padBottom
                var at = top + cell.padTop + when (cell.align) { "center" -> spare / 2; "bottom" -> spare; else -> 0f }
                cell.boxes.forEach { box ->
                    at += box.before
                    box.draw(canvas, l + cell.padLeft, at, 0f, box.height)
                    at += box.height + box.after
                }
                if (!cell.continues) cell.edges["top"]?.line(canvas, l, top, r, top)
                cell.edges["left"]?.line(canvas, l, top, l, b)
                cell.edges["right"]?.line(canvas, r, top, r, b)
                cell.edges["bottom"]?.line(canvas, l, b, r, b)
            }
            canvas.restore()
        }
    }

    private companion object { const val SPLIT_ROWS_OVER = 300f }
}

internal fun Edge.line(canvas: Canvas, x1: Float, y1: Float, x2: Float, y2: Float) =
    canvas.drawLine(x1, y1, x2, y2, Paint(Paint.ANTI_ALIAS_FLAG).also { it.color = color; it.strokeWidth = width })

internal fun List<Box>.stackHeight(): Float = sumOf { (it.before + it.height + it.after).toDouble() }.toFloat()
