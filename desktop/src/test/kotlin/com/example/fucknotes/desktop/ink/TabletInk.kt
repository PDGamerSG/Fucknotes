package com.example.fucknotes.desktop.ink

import androidx.ink.brush.Brush
import androidx.ink.brush.BrushFamily
import androidx.ink.brush.ExperimentalInkCustomBrushApi
import androidx.ink.brush.StockBrushes
import androidx.ink.geometry.MutableVec
import androidx.ink.storage.decode
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInputBatch
import com.example.fucknotes.desktop.StoredStroke
import com.example.fucknotes.desktop.platform
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PathBuilder
import java.util.Base64

/** The real Ink library with the brushes the tablet's InkCodec makes, to hold the desktop's drawing against. */
@OptIn(ExperimentalInkCustomBrushApi::class)
internal object TabletInk {
    /** The JVM artifact carries no library for every machine; where it has none, there is nothing to compare with. */
    val available: Boolean = run {
        val arch = when (System.getProperty("os.arch")) {
            "aarch64", "arm64" -> if (platform == "macos") "arm64" else "aarch64"
            else -> "x86_64"
        }
        javaClass.getResource("/$platform-$arch/libink.so") != null
    }

    /**
     * The spring model the tablet's pen uses. This version of the JVM wrapper left its constant
     * out, though the native library still has the model as number 1.
     */
    private val spring: BrushFamily.InputModel by lazy {
        Class.forName("androidx.ink.brush.BrushFamily\$InputModel\$NoParametersModel")
            .getDeclaredConstructor(Int::class.java, String::class.java)
            .apply { isAccessible = true }.newInstance(1, "SPRING_MODEL") as BrushFamily.InputModel
    }

    private val pen by lazy { StockBrushes.pressurePen().copy(inputModel = spring) }
    private val shape by lazy { StockBrushes.marker().copy(inputModel = BrushFamily.InputModel.PASSTHROUGH_MODEL) }

    fun decode(inputs: String): StrokeInputBatch =
        StrokeInputBatch.decode(Base64.getDecoder().decode(inputs).inputStream())

    fun stroke(stored: StoredStroke): Stroke {
        val family = when {
            stored.shape != null -> shape
            stored.tool == "MARKER" -> StockBrushes.marker()
            stored.tool == "HIGHLIGHTER" -> StockBrushes.highlighter()
            stored.tool == "DASHED" -> StockBrushes.dashedLine()
            else -> pen
        }
        return Stroke(Brush.createWithColorIntArgb(family, stored.colorArgb, stored.size, stored.epsilon), decode(stored.inputs))
    }

    /** Fills the outlines of the library's own mesh. */
    fun paint(canvas: Canvas, stroke: Stroke, paint: Paint) {
        val corner = MutableVec()
        val shape = stroke.shape
        for (group in 0 until shape.getRenderGroupCount()) {
            for (outline in 0 until shape.getOutlineCount(group)) {
                val n = shape.getOutlineVertexCount(group, outline)
                if (n < 3) continue
                val points = FloatArray(n * 2)
                for (i in 0 until n) {
                    shape.populateOutlinePosition(group, outline, i, corner)
                    points[i * 2] = corner.x
                    points[i * 2 + 1] = corner.y
                }
                PathBuilder().use { canvas.drawPath(it.addPoly(points, true).detach(), paint) }
            }
        }
    }
}
