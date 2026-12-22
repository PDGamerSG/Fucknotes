package com.example.fucknotes.ui.components

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import com.example.fucknotes.export.ExportNames

/** The words for it everywhere in the app. */
const val SAVE_AS_PDF = "Save as PDF"

/** Asks where the PDF of a note should go: call the result with the note's title. [write] gets the place. */
@Composable
fun rememberPdfPlace(write: (Uri) -> Unit): (String) -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) write(uri)
    }
    return { title -> launcher.launch("${ExportNames.safeBase(title)}.pdf") }
}
