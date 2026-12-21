package com.example.fucknotes.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/**
 * Writes a cropped or turned picture to a file of its own.
 *
 * The result is an ordinary picture, so exports, backups, Drive and the shelf need to know
 * nothing about it. The original file is left alone: undo goes back to it, and a duplicated note
 * may still be showing it.
 */
object PictureBaker {
    /** [crop] is in fractions of the picture as it is shown; the turn is clockwise. */
    suspend fun bake(context: Context, source: File, crop: Rect? = null, quarterTurns: Int = 0): File? =
        withContext(Dispatchers.IO) {
            var target: File? = null
            try {
                val whole = MediaStore.decodeImage(source)
                val x = ((crop?.left ?: 0f) * whole.width).roundToInt().coerceIn(0, whole.width - 1)
                val y = ((crop?.top ?: 0f) * whole.height).roundToInt().coerceIn(0, whole.height - 1)
                val w = ((crop?.right ?: 1f) * whole.width).roundToInt().coerceIn(x + 1, whole.width) - x
                val h = ((crop?.bottom ?: 1f) * whole.height).roundToInt().coerceIn(y + 1, whole.height) - y
                val turn = Matrix().apply { setRotate(90f * quarterTurns) }
                val part = Bitmap.createBitmap(whole, x, y, w, h, turn, true)
                // A quarter turn keeps every pixel, so only real transparency still needs PNG.
                val clear = whole.hasAlpha()
                val file = MediaStore.newFile(context, if (clear) "png" else "jpg").also { target = it }
                file.outputStream().use { out ->
                    check(part.compress(if (clear) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, if (clear) 100 else 95, out))
                }
                if (part !== whole) part.recycle()
                whole.recycle()
                file
            } catch (error: Exception) {
                target?.delete()
                if (error is kotlinx.coroutines.CancellationException) throw error
                null
            }
        }
}
