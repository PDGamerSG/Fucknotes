package com.example.fucknotes.desktop.ink

import androidx.compose.ui.geometry.Rect
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.EncodedOrigin
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import kotlin.math.roundToInt
import org.jetbrains.skia.Rect as SkRect

/** A picture ready to be stored: its bytes, their kind, and what they show. */
internal class PictureBytes(val bytes: ByteArray, val extension: String, val image: Image)

/** Reads, bounds, crops and turns pictures by the tablet's rules. */
internal object PictureFiles {
    /** The longest side the tablet keeps of an imported picture. */
    private const val LONGEST = 3072
    val Extensions = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")

    /**
     * A picture from outside. It is stored as it came when every device can show it that way;
     * one that is very large, lies on its side or is of a rare kind is written anew.
     */
    fun import(bytes: ByteArray): PictureBytes? = runCatching {
        val image = Image.makeFromEncoded(bytes)
        val (format, upright) = Data.makeFromBytes(bytes).use { data ->
            Codec.makeFromData(data).use { it.encodedImageFormat to (it.encodedOrigin == EncodedOrigin.TOP_LEFT) }
        }
        val extension = when (format) {
            EncodedImageFormat.JPEG -> "jpg"
            EncodedImageFormat.PNG -> "png"
            EncodedImageFormat.WEBP -> "webp"
            else -> null
        }
        val scale = LONGEST / maxOf(image.width, image.height).toFloat()
        if (extension != null && upright && scale >= 1f) PictureBytes(bytes, extension, image)
        else encoded(drawn(image, SkRect.makeWH(image.width.toFloat(), image.height.toFloat()),
            (image.width * minOf(scale, 1f)).roundToInt().coerceAtLeast(1), (image.height * minOf(scale, 1f)).roundToInt().coerceAtLeast(1), 0),
            !image.imageInfo.isOpaque)
    }.getOrNull()

    /** [crop] is in fractions of the picture as it is shown; the turn is clockwise. The original file is left alone. */
    fun bake(whole: Image, crop: Rect? = null, quarterTurns: Int = 0): PictureBytes? = runCatching {
        val x = ((crop?.left ?: 0f) * whole.width).roundToInt().coerceIn(0, whole.width - 1)
        val y = ((crop?.top ?: 0f) * whole.height).roundToInt().coerceIn(0, whole.height - 1)
        val w = ((crop?.right ?: 1f) * whole.width).roundToInt().coerceIn(x + 1, whole.width) - x
        val h = ((crop?.bottom ?: 1f) * whole.height).roundToInt().coerceIn(y + 1, whole.height) - y
        encoded(drawn(whole, SkRect.makeXYWH(x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat()), w, h, quarterTurns.mod(4)),
            !whole.imageInfo.isOpaque)
    }.getOrNull()

    private fun drawn(image: Image, part: SkRect, w: Int, h: Int, turns: Int): Image {
        val sideways = turns % 2 == 1
        return Surface.makeRasterN32Premul(if (sideways) h else w, if (sideways) w else h).use { surface ->
            val canvas = surface.canvas
            when (turns) {
                1 -> canvas.translate(h.toFloat(), 0f)
                2 -> canvas.translate(w.toFloat(), h.toFloat())
                3 -> canvas.translate(0f, w.toFloat())
            }
            canvas.rotate(90f * turns)
            // Whole pixels stay whole; only a picture made smaller is blended.
            val sampling = if (part.width.roundToInt() == w) FilterMipmap(FilterMode.NEAREST, MipmapMode.NONE)
                else FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR)
            Paint().use { canvas.drawImageRect(image, part, SkRect.makeWH(w.toFloat(), h.toFloat()), sampling, it, true) }
            surface.makeImageSnapshot()
        }
    }

    /** Only real transparency needs PNG. */
    private fun encoded(image: Image, clear: Boolean): PictureBytes {
        val data = checkNotNull(image.encodeToData(if (clear) EncodedImageFormat.PNG else EncodedImageFormat.JPEG, if (clear) 100 else 95))
        return PictureBytes(data.use { it.bytes }, if (clear) "png" else "jpg", image)
    }
}
