package com.example.fucknotes.ui.document

import android.content.Context
import androidx.compose.ui.graphics.ImageBitmap
import com.example.fucknotes.ServiceLocator
import com.example.fucknotes.document.ui.ClipboardContent
import com.example.fucknotes.document.ui.DocumentCommand
import com.example.fucknotes.document.ui.DocumentFonts
import com.example.fucknotes.document.ui.DocumentHost

/** All a document needs to be laid out and drawn with nobody editing it: shelf pictures, PDF, printing. */
internal open class StillDocumentHost(context: Context, override val title: String) : DocumentHost {
    protected val documents = ServiceLocator.documents(context)

    override val fonts: DocumentFonts = DocumentBridge.fonts(context)
    override val author: String = ""
    override val isMac: Boolean = false

    override suspend fun loadImage(sha256: String, extension: String, maxPixels: Int): ImageBitmap? =
        DocumentImages.load(documents, sha256, maxPixels)

    override fun pickImages(onPicked: (DocumentCommand.InsertImage) -> Unit) = Unit
    override val takePhoto: ((onTaken: (DocumentCommand.InsertImage) -> Unit) -> Unit)? = null
    override fun openLink(address: String) = Unit
    override suspend fun readClipboard(): ClipboardContent? = null
    override suspend fun writeClipboard(content: ClipboardContent) = Unit
}
