package com.example.fucknotes.ui.document

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.PersistableBundle
import androidx.core.content.FileProvider
import androidx.core.content.getSystemService
import com.example.fucknotes.document.ui.ClipboardContent
import java.util.UUID

/**
 * The system clipboard, with a document's own blocks beside the plain text and HTML that other
 * apps read.
 *
 * Everything on the clipboard crosses to the system in one parcel of limited size. What would not
 * fit stays in this process under a token, so a long copy still pastes whole inside the app.
 */
internal class DocumentClipboard(private val context: Context) {
    private val manager = context.getSystemService<ClipboardManager>()

    /** What the clipboard holds; pictures are still addresses. */
    class Held(val text: String, val html: String?, val document: String?, val picture: Uri?)

    fun read(): Held? {
        val clip = runCatching { manager?.primaryClip }.getOrNull()?.takeIf { it.itemCount > 0 } ?: return null
        val item = clip.getItemAt(0)
        val extras = clip.description.extras
        val token = extras?.getString(TOKEN)
        val whole = kept?.takeIf { token != null && it.token == token }?.content
        val picture = item.uri?.takeIf { uri ->
            (0 until clip.description.mimeTypeCount).any { clip.description.getMimeType(it).startsWith("image/") } ||
                runCatching { context.contentResolver.getType(uri) }.getOrNull()?.startsWith("image/") == true
        }
        return Held(
            text = whole?.text ?: item.text?.toString() ?: if (item.uri == null || picture != null) "" else item.uri.toString(),
            html = whole?.html ?: item.htmlText,
            document = whole?.document ?: extras?.getString(DOCUMENT),
            picture = picture,
        )
    }

    /** [picture] is set when a picture alone was copied. */
    fun write(content: ClipboardContent, picture: java.io.File?, pictureType: String) {
        val token = UUID.randomUUID().toString()
        val size = content.text.length + (content.html?.length ?: 0) + (content.document?.length ?: 0)
        val fits = size <= MAX_CHARS
        kept = if (fits) null else Kept(token, content)
        val types = buildList {
            if (picture != null) add(pictureType)
            add(ClipDescription.MIMETYPE_TEXT_PLAIN)
            if (content.html != null) add(ClipDescription.MIMETYPE_TEXT_HTML)
        }
        val text = if (fits) content.text else content.text.take(MAX_CHARS / 2)
        val uri = picture?.let { FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", it) }
        val clip = ClipData(ClipDescription("Document", types.toTypedArray()),
            ClipData.Item(text, content.html.takeIf { fits }, null, uri))
        clip.description.extras = PersistableBundle().apply {
            if (fits) content.document?.let { putString(DOCUMENT, it) } else putString(TOKEN, token)
        }
        manager?.setPrimaryClip(clip)
    }

    private class Kept(val token: String, val content: ClipboardContent)

    private companion object {
        const val DOCUMENT = "com.example.fucknotes.document"
        const val TOKEN = "com.example.fucknotes.token"
        /** Two bytes each: under half of the megabyte a process may have in flight. */
        const val MAX_CHARS = 200_000

        /** Shared by every open document of the process, like the clipboard itself. */
        var kept: Kept? = null
    }
}
