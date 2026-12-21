package com.example.fucknotes.desktop.ink

import androidx.compose.ui.geometry.Rect
import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class InkSettingsTest {
    @Test
    fun theBarFitsAndKeepsThePenInHand() {
        for (notebook in listOf(true, false)) for (pen in DefaultPenTray.indices) for (width in 300..1400 step 7) {
            val plan = BarPlan.fit(width.toFloat(), notebook, ToolChoice().withPen(pen))
            assertTrue(pen in plan.pens)
            val items = plan.items.count { notebook || !it.notebookOnly }
            val rules = 3
            val wide = 2 * BarPlan.PADDING + rules * BarPlan.RULE + plan.slot * (items + plan.pens.size + 3 + if (plan.folded) 1 else 0)
            assertTrue("$wide in $width", wide <= width || plan.items.isEmpty())
        }
        assertFalse(BarPlan.fit(1000f, true, ToolChoice()).folded)
        assertTrue("The eraser is there even in a very small window", BarItem.ERASER in BarPlan.fit(310f, true, ToolChoice()).items)
    }

    @Test
    fun theTrayIsRememberedAndRepaired() {
        val file = Files.createTempDirectory("ink").resolve("tools.json")
        val settings = ToolSettings(file)
        settings.change { it.withPen(4).withPreset(it.withPen(4).preset.copy(colorArgb = 0xFF7B55A4.toInt(), widthDp = 900f)) }
        settings.save(settings.choice)
        val read = ToolSettings(file).choice
        assertEquals(settings.choice, read)
        assertEquals(read.preset.widthRange.endInclusive, read.preset.widthDp, 0f)
        Files.writeString(file, """{"tray":[],"pen":44,"eraserRadius":-3,"later":1}""")
        ToolSettings(file).choice.let { assertEquals(DefaultPenTray, it.tray); assertTrue(it.pen in it.tray.indices); assertTrue(it.eraserRadius in EraserRadiusRange) }
        Files.writeString(file, "nonsense")
        assertEquals(ToolChoice(), ToolSettings(file).choice)
        file.toFile().parentFile.deleteRecursively()
    }

    /** Left half red, right half blue, with a green top left corner. */
    private fun picture(w: Int, h: Int, format: EncodedImageFormat): ByteArray = Surface.makeRasterN32Premul(w, h).use { surface ->
        Paint().use { paint ->
            surface.canvas.clear(Color.BLUE)
            paint.color = Color.RED; surface.canvas.drawRect(org.jetbrains.skia.Rect.makeWH(w / 2f, h.toFloat()), paint)
            paint.color = Color.GREEN; surface.canvas.drawRect(org.jetbrains.skia.Rect.makeWH(w / 4f, h / 4f), paint)
        }
        surface.makeImageSnapshot().encodeToData(format, 95)!!.use { it.bytes }
    }

    private fun Image.at(x: Float, y: Float): String {
        val bitmap = org.jetbrains.skia.Bitmap().apply { allocN32Pixels(this@at.width, this@at.height); this@at.readPixels(this) }
        val color = bitmap.getColor((x * (width - 1)).toInt(), (y * (height - 1)).toInt())
        return listOf("red" to Color.getR(color), "green" to Color.getG(color), "blue" to Color.getB(color)).maxBy { it.second }.first
    }

    @Test
    fun picturesKeepTheirBytesUnlessTheyMustChange() {
        val png = picture(400, 200, EncodedImageFormat.PNG)
        PictureFiles.import(png)!!.let { assertSame(png, it.bytes); assertEquals("png", it.extension) }
        PictureFiles.import(picture(6000, 1500, EncodedImageFormat.JPEG))!!.let {
            val image = Image.makeFromEncoded(it.bytes)
            assertEquals(3072, image.width); assertEquals(768, image.height)
        }
        assertNull(PictureFiles.import("not a picture".toByteArray()))
        // A photo taken with the camera on its side: turned a quarter clockwise to stand upright.
        val jpeg = picture(400, 200, EncodedImageFormat.JPEG)
        val exif = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0, 34) + "Exif".toByteArray() + byteArrayOf(0, 0) + "MM".toByteArray() +
            byteArrayOf(0, 42, 0, 0, 0, 8, 0, 1, 1, 0x12, 0, 3, 0, 0, 0, 1, 0, 6, 0, 0, 0, 0, 0, 0)
        val upright = Image.makeFromEncoded(PictureFiles.import(jpeg.copyOf(2) + exif + jpeg.drop(2))!!.bytes)
        assertEquals(200, upright.width)
        assertEquals(listOf("green", "red", "blue"), listOf(upright.at(0.97f, 0.03f), upright.at(0.2f, 0.2f), upright.at(0.5f, 0.9f)))
    }

    @Test
    fun turnsAndCrops() {
        val image = Image.makeFromEncoded(picture(400, 200, EncodedImageFormat.PNG))
        val turned = PictureFiles.bake(image, null, 1)!!.image
        assertEquals(200 to 400, turned.width to turned.height)
        assertEquals(listOf("green", "red", "blue"), listOf(turned.at(0.97f, 0.03f), turned.at(0.2f, 0.2f), turned.at(0.5f, 0.9f)))
        val right = PictureFiles.bake(image, Rect(0.5f, 0f, 1f, 0.5f), 0)!!.image
        assertEquals(200 to 100, right.width to right.height)
        assertEquals("blue", right.at(0f, 0f))
    }
}
