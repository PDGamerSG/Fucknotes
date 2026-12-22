package com.example.fucknotes.desktop.ink

import com.example.fucknotes.sync.MediaRef
import com.example.fucknotes.sync.NoteDoc
import kotlinx.coroutines.flow.StateFlow

/** An open ink note: what is in it now, and the one way to change it. Saving happens behind it. */
interface InkSession {
    val note: StateFlow<NoteDoc>

    /** Applies [change] to the newest version of the note. It may run more than once. */
    fun edit(change: (NoteDoc) -> NoteDoc)

    /** Keeps the picture's bytes and names them. Placing the result in `media` is a separate [edit]. */
    suspend fun addPicture(bytes: ByteArray, extension: String): MediaRef
}
