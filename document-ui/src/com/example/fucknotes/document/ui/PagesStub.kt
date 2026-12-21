package com.example.fucknotes.document.ui

import androidx.compose.ui.text.font.FontFamily
import com.example.fucknotes.document.RichDocument

// Stand-in with the signature of the doc-engine piece. Delete this file when that piece is merged.

suspend fun layOutPages(document: RichDocument, host: DocumentHost, resolver: FontFamily.Resolver): DocumentPages =
    throw java.io.IOException("Laying out documents is not part of this build.")
