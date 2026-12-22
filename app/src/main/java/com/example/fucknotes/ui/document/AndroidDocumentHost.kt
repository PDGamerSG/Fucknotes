package com.example.fucknotes.ui.document

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import com.example.fucknotes.document.DocumentCodec
import com.example.fucknotes.document.ui.ClipboardContent
import com.example.fucknotes.document.ui.DocumentCommand
import com.example.fucknotes.document.ui.DocumentController
import com.example.fucknotes.media.MediaStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** What the shared editor asks of Android while somebody is editing. */
@Stable
internal class AndroidDocumentHost(
    private val context: Context,
    private val viewModel: DocumentViewModel,
    private val launchPicker: () -> Unit,
    private val launchCamera: () -> Unit,
) : StillDocumentHost(context, viewModel.state.value.title) {
    private val clipboard = DocumentClipboard(context)

    /** Follows the title bar, so a title field in the header changes as the note is renamed. */
    override val title: String get() = currentTitle
    var currentTitle by mutableStateOf(viewModel.state.value.title)

    /**
     * Where a picture goes when it arrives. The picker and the camera are other apps: this screen
     * may have been rebuilt before they answer, and then the picture goes to the caret instead of
     * to whoever asked.
     */
    var controller: DocumentController? = null
    private var waiting: ((DocumentCommand.InsertImage) -> Unit)? = null

    override fun pickImages(onPicked: (DocumentCommand.InsertImage) -> Unit) {
        waiting = onPicked
        launchPicker()
    }

    override val takePhoto: ((onTaken: (DocumentCommand.InsertImage) -> Unit) -> Unit)? =
        if (context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_ANY)) {
            { onTaken -> waiting = onTaken; launchCamera() }
        } else null

    /** The words of a note come before its pictures; one that is on its way appears when it is here. */
    override suspend fun loadImage(sha256: String, extension: String, maxPixels: Int): ImageBitmap? =
        super.loadImage(sha256, extension, maxPixels)
            ?: if (documents.awaitPicture(sha256)) super.loadImage(sha256, extension, maxPixels) else null

    fun picked(sources: List<Uri>) = viewModel.addPictures(sources, ::arrived)
    fun taken(photo: File) = viewModel.addPhoto(photo, ::arrived)
    fun cancelled() { waiting = null }

    private fun arrived(picture: DocumentCommand.InsertImage) {
        waiting?.invoke(picture) ?: controller?.perform(picture)
    }

    override fun openLink(address: String) {
        val full = if (address.isBlank()) return else if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(address)) address else "https://$address"
        val uri = Uri.parse(full)
        // A document can come from anyone, so a link may open the web, mail or the dialler, and
        // never reach into another app or a file.
        if (uri.scheme?.lowercase() !in setOf("http", "https", "mailto", "tel")) {
            viewModel.tell("This link cannot be opened")
            return
        }
        try { context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (_: ActivityNotFoundException) { viewModel.tell("No app can open this link") }
    }

    override suspend fun readClipboard(): ClipboardContent? {
        val held = withContext(Dispatchers.IO) { clipboard.read() } ?: return null
        val image = if (held.document == null && held.html == null) held.picture?.let { viewModel.pastePicture(it) } else null
        return ClipboardContent(held.text, held.html, held.document ?: held.html?.let { fromWeb(it) }, image)
    }

    /** Pasted HTML as blocks of our own, its pictures already filed under this note. */
    private suspend fun fromWeb(html: String): String? = try {
        val read = withContext(Dispatchers.Default) { DocumentBridge.readHtml(html) }
        viewModel.keepPictures(read.pictures)
        withContext(Dispatchers.Default) { DocumentCodec.encode(read.document) }
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        // The plain text is still there to paste.
        null
    }

    override suspend fun writeClipboard(content: ClipboardContent) {
        val image = content.image
        val file = image?.let { documents.pictureFile(it.sha256) }
        try {
            // The editor hands over blocks; other programs read them as a web page, pictures included.
            val html = content.html ?: content.document?.takeIf { image == null }?.let { json ->
                withContext(Dispatchers.Default) { DocumentBridge.html(DocumentCodec.decode(json)) { documents.pictureFile(it) } }
            }
            withContext(Dispatchers.IO) { clipboard.write(content.copy(html = html), file, if (image?.extension == "png") "image/png" else "image/jpeg") }
        } catch (error: RuntimeException) {
            if (error is CancellationException) throw error
            viewModel.tell("This is too much to copy at once")
        }
    }
}

@Composable
internal fun rememberDocumentHost(viewModel: DocumentViewModel, title: String): AndroidDocumentHost {
    val context = LocalContext.current
    var photo by rememberSaveable(viewModel.noteId) { mutableStateOf<String?>(null) }
    // The launchers and the host need each other; the host is only looked at when a result comes.
    val holder = remember(viewModel) { arrayOfNulls<AndroidDocumentHost>(1) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { sources ->
        if (sources.isEmpty()) holder[0]?.cancelled() else holder[0]?.picked(sources)
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val file = photo?.let(::File)
        photo = null
        if (taken && file != null) holder[0]?.taken(file) else { file?.delete(); holder[0]?.cancelled() }
    }
    val host = remember(viewModel, context) {
        AndroidDocumentHost(
            context, viewModel,
            launchPicker = {
                try { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                catch (_: ActivityNotFoundException) { viewModel.tell("No app can pick pictures") }
            },
            launchCamera = {
                val file = MediaStore.newFile(context, "jpg")
                photo = file.absolutePath
                try { camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)) }
                catch (_: ActivityNotFoundException) {
                    photo = null
                    file.delete()
                    viewModel.tell("No camera app is available")
                }
            },
        ).also { holder[0] = it }
    }
    if (host.currentTitle != title) host.currentTitle = title
    return host
}
