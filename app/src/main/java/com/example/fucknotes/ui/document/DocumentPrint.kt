package com.example.fucknotes.ui.document

import android.content.Context
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import androidx.core.content.getSystemService
import com.example.fucknotes.document.PageSetup
import java.io.File
import kotlin.concurrent.thread

/** Hands finished pages to the system's print screen, which offers printers and "Save as PDF". */
internal fun printPdf(context: Context, file: File, title: String, setup: PageSetup) {
    val manager = context.getSystemService<PrintManager>() ?: return
    // Milli-inches, from points. The sheet is always described upright; the turn is its own setting.
    val across = (minOf(setup.width, setup.height) / 72f * 1000).toInt()
    val along = (maxOf(setup.width, setup.height) / 72f * 1000).toInt()
    val sheet = PrintAttributes.MediaSize("document", "Document page", across, along)
    val attributes = PrintAttributes.Builder()
        .setMediaSize(if (setup.width > setup.height) sheet.asLandscape() else sheet)
        .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
        .build()
    manager.print(title, FinishedPages(file, title), attributes)
}

private class FinishedPages(private val file: File, private val title: String) : PrintDocumentAdapter() {
    override fun onLayout(
        old: PrintAttributes?, new: PrintAttributes, cancel: CancellationSignal?, callback: LayoutResultCallback, extras: Bundle?,
    ) {
        if (cancel?.isCanceled == true) return callback.onLayoutCancelled()
        val info = PrintDocumentInfo.Builder("$title.pdf")
            .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
            .setPageCount(PrintDocumentInfo.PAGE_COUNT_UNKNOWN)
            .build()
        // The pages are laid out for good; another paper size only scales them.
        callback.onLayoutFinished(info, false)
    }

    override fun onWrite(pages: Array<out PageRange>?, target: ParcelFileDescriptor, cancel: CancellationSignal?, callback: WriteResultCallback) {
        thread(name = "print") {
            try {
                file.inputStream().use { input -> ParcelFileDescriptor.AutoCloseOutputStream(target).use { input.copyTo(it) } }
                if (cancel?.isCanceled == true) callback.onWriteCancelled() else callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
            } catch (error: Exception) {
                callback.onWriteFailed(error.message)
            }
        }
    }
}
