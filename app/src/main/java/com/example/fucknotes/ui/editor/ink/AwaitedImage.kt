package com.example.fucknotes.ui.editor.ink

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.example.fucknotes.ServiceLocator
import com.example.fucknotes.data.db.AttachmentEntity
import com.example.fucknotes.data.ink.NotebookLayout
import com.example.fucknotes.data.ink.PageSpec

/** The files of [attachments] that have yet to come from the account. Changes only when one of these does. */
@Composable
internal fun rememberAwaited(attachments: List<AttachmentEntity>): Set<String> {
    val context = LocalContext.current.applicationContext
    val all = remember(context) { ServiceLocator.awaitedMedia(context) }.collectAsState()
    val here by remember(attachments, all) {
        derivedStateOf<Set<String>> {
            val awaited = all.value
            if (awaited.isEmpty()) emptySet()
            else attachments.mapNotNullTo(HashSet()) { image -> image.path.takeIf { it in awaited } }
        }
    }
    return here
}

private const val AWAITED_TITLE = "Not on this device yet"
private const val AWAITED_HINT = "It downloads by itself when you are online"

/** Stands where a picture will be, so that a page that is still coming is not taken for an empty one. */
internal fun drawAwaitedImage(canvas: Canvas, image: AttachmentEntity, page: PageSpec, notebook: Boolean = true, darkReader: Boolean = false) {
    val top = (if (notebook) NotebookLayout.topOf(image.pageIndex ?: 0, page) else 0f) + image.pageY
    val box = RectF(image.pageX, top, image.pageX + image.pageWidth, top + image.pageHeight)
    val ink = if (darkReader) 0xFFFFFF else 0x1B1B2A
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = ink or (0x0F shl 24)
    canvas.drawRect(box, paint)
    val size = minOf(16f, box.width() / 16f, box.height() / 5f)
    paint.textAlign = Paint.Align.CENTER
    // A tall page is rarely seen whole, so it says so in its upper and in its lower half.
    val places = if (box.height() > box.width()) listOf(0.2f, 0.7f) else listOf(0.5f)
    for (place in places) {
        val y = box.top + box.height() * place
        paint.color = ink or (0xB0 shl 24)
        paint.textSize = size
        canvas.drawText(AWAITED_TITLE, box.centerX(), y - size * 0.2f, paint)
        paint.color = ink or (0x80 shl 24)
        paint.textSize = size * 0.75f
        canvas.drawText(AWAITED_HINT, box.centerX(), y + size * 1.1f, paint)
    }
}
