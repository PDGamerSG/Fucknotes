package com.example.fucknotes.desktop.files

import com.example.fucknotes.desktop.platform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.awt.Frame
import java.nio.file.Path

/** The system's own open and save dialogs, on each system. */
internal class FileDialogs(private val window: () -> Frame?) {
    /** The files chosen, or none when the user thought better of it. [extensions] without dots; empty for any. */
    suspend fun open(title: String, extensions: List<String>, multiple: Boolean = true): List<Path> = withContext(Dispatchers.Main) {
        val dialog = FileDialog(window(), title, FileDialog.LOAD)
        dialog.isMultipleMode = multiple
        if (extensions.isNotEmpty()) {
            // Windows ignores the filter and reads a pattern from the name field instead.
            if (platform == "windows") dialog.file = extensions.joinToString(";") { "*.$it" }
            else dialog.setFilenameFilter { _, name -> name.substringAfterLast('.', "").lowercase() in extensions }
        }
        dialog.isVisible = true
        dialog.files.map { it.toPath() }.also { dialog.dispose() }
    }

    /** Where to save, with the extension put back if it was typed away. The system asks before replacing. */
    suspend fun save(title: String, name: String, extension: String): Path? = withContext(Dispatchers.Main) {
        val dialog = FileDialog(window(), title, FileDialog.SAVE)
        dialog.file = "${fileName(name)}.$extension"
        dialog.isVisible = true
        val file = dialog.file?.let { Path.of(dialog.directory ?: "", it) }
        dialog.dispose()
        file?.let { if (it.fileName.toString().endsWith(".$extension", ignoreCase = true)) it else it.resolveSibling("${it.fileName}.$extension") }
    }

    companion object {
        /** A title as a file name every system accepts. */
        fun fileName(title: String): String =
            title.map { if (it in "\\/:*?\"<>|" || it.isISOControl()) ' ' else it }.joinToString("").replace(Regex("\\s+"), " ")
                .trim().trimEnd('.').take(120).trim().ifBlank { "Untitled" }
    }
}
