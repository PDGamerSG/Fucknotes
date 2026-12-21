package com.example.fucknotes.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asSkiaPath
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import org.junit.Assert.*
import org.junit.Test
import javax.imageio.ImageIO

@OptIn(ExperimentalComposeUiApi::class)
class InkRenderingTest {
    @Test
    fun highlighterCompositesOnceWhereTheSameStrokeCrossesItself() {
        ImageComposeScene(1, 1).close()
        val stroke = StoredStroke(
            codedFixture(intArrayOf(12, 88, 88, 50, 50, 50), intArrayOf(45, 45, 17, 17, 73, 95), IntArray(6) { 90 }),
            "HIGHLIGHTER", 0xffffdf43.toInt(), 18f, 0.1f,
        ).outline()!!
        assertEquals(64, stroke.day ushr 24)
        Surface.makeRasterN32Premul(100, 100).use { surface ->
            surface.canvas.clear(0xffffffff.toInt())
            Paint().use { paint ->
                paint.color = stroke.day
                surface.canvas.drawPath(stroke.path.asSkiaPath(), paint)
            }
            surface.makeImageSnapshot().use { image ->
                image.encodeToData(EncodedImageFormat.PNG)!!.use { png ->
                    val bitmap = ImageIO.read(png.bytes.inputStream())
                    assertNotEquals(0xffffffff.toInt(), bitmap.getRGB(22, 45))
                    assertEquals(bitmap.getRGB(22, 45), bitmap.getRGB(50, 45))
                }
            }
        }
    }

    @Test
    fun largeLibraryPageQueriesKeepOnlyVisibleInkInDrawingOrder() {
        ImageComposeScene(1, 1).close()
        val path = Path()
        val strokes = (0 until 7000).map { i ->
            val x = (i % 70) * 10f
            val y = (i / 70) * 10f
            InkOutline(path, Rect(x, y, x + 6, y + 3), i, i)
        }
        val index = StrokeIndex(strokes)
        val view = Rect(173f, 322f, 259f, 376f)
        assertEquals(strokes.filter { it.bounds.overlaps(view) }.map { it.day }, index.visible(view).map { it.day })
        assertTrue(index.visible(Rect(0f, 1100f, 50f, 1150f)).isEmpty())
    }
}
