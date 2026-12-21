package com.example.fucknotes.desktop.document

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.singleWindowApplication
import com.example.fucknotes.document.ui.DocumentPage
import com.example.fucknotes.document.ui.rememberDocumentController

/** The editor in a window with the sample document, to try by hand. Nothing is saved. */
fun main() = singleWindowApplication(title = "Document editor") {
    val host = remember { TestHost(isMac = System.getProperty("os.name").startsWith("Mac")) }
    MaterialTheme { DocumentPage(rememberDocumentController(richSample(), host), host, Modifier.fillMaxSize()) }
}
