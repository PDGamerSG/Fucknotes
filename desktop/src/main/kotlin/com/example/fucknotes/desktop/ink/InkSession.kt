package com.example.fucknotes.desktop.ink

import com.example.fucknotes.sync.MediaRef
import com.example.fucknotes.sync.NoteDoc
import kotlinx.coroutines.flow.StateFlow

/** The note the ink editor writes in. Whoever shows the editor keeps the note and saves it. */
interface InkSession {
    val note: StateFlow<NoteDoc>
    fun edit(change: (NoteDoc) -> NoteDoc)
    suspend fun addPicture(bytes: ByteArray, extension: String): MediaRef
}
