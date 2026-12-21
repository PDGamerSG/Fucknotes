package com.example.fucknotes.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Pictures on their way into a document.
 *
 * A JPEG or PNG that every device and Word itself can show goes in byte for byte. Anything else —
 * HEIC, WebP, a photo that relies on its rotation mark, one far larger than a page needs — is
 * written once as an upright JPEG, or as PNG when it is see-through.
 */
object DocumentPictures {
    class Prepared(val file: File, val extension: String, val width: Int, val height: Int)

    private const val MAX_EDGE = 4096
    private const val MAX_BYTES = 96L * 1024 * 1024

    /** Null when the source is not a picture this device can read. */
    suspend fun prepare(context: Context, source: Uri): Prepared? = withContext(Dispatchers.IO) {
        val copy = File(context.cacheDir, "picture-${UUID.randomUUID()}")
        try {
            context.contentResolver.openInputStream(source)?.use { input ->
                copy.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var size = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        size += count
                        require(size <= MAX_BYTES) { "Picture is too large" }
                        output.write(buffer, 0, count)
                    }
                }
            } ?: return@withContext null
            prepare(context, copy)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            android.util.Log.w("DocumentPictures", "Picture not imported", error)
            null
        } finally { copy.delete() }
    }

    /** Takes a copy; [file] stays where it is. */
    fun prepare(context: Context, file: File): Prepared? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        val kept = when (bounds.outMimeType) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            else -> null
        }
        if (kept != null && width > 0 && maxOf(width, height) <= MAX_EDGE && isUpright(file)) {
            val target = MediaStore.newFile(context, kept)
            file.copyTo(target)
            return Prepared(target, kept, width, height)
        }
        val bitmap = runCatching { MediaStore.decodeImage(file, MAX_EDGE) }.getOrNull() ?: return null
        try {
            val extension = if (bitmap.hasAlpha()) "png" else "jpg"
            val target = MediaStore.newFile(context, extension)
            val saved = target.outputStream().use {
                bitmap.compress(if (extension == "png") Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, it)
            }
            if (!saved) { target.delete(); return null }
            return Prepared(target, extension, bitmap.width, bitmap.height)
        } finally { bitmap.recycle() }
    }

    private fun isUpright(file: File): Boolean = runCatching {
        ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL) <= ExifInterface.ORIENTATION_NORMAL
}
