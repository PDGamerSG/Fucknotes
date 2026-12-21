package com.example.fucknotes.sync

import org.junit.Assert.*
import org.junit.Test

class DocumentNoteTest {
    /** Measured on 1.3.0. If this changes, every note already synced looks edited on both sides. */
    @Test fun otherNotesKeepTheirHash() {
        val note = NoteDoc(uid = "u", title = "Physics", body = "waves", tags = listOf("b", "A"), position = 7)
        assertEquals(HASH_1_3_0, note.hash())
    }

    @Test fun aDocumentIsPartOfTheWriting() {
        val note = NoteDoc(uid = "u", type = "DOCUMENT", documentJson = "{}")
        assertNotEquals(note.hash().content, note.copy(documentJson = "{ }").hash().content)
        assertEquals(note.hash().meta, note.copy(documentJson = "{ }").hash().meta)
    }

    @Test fun onlyDocumentsNeedTheNewFormat() {
        assertEquals(1, Revision.decode(Revision(rev = "r", note = NoteDoc("u")).encode()).format)
        val document = NoteDoc("u", type = "DOCUMENT", documentJson = "{}")
        val read = Revision.decode(Revision(rev = "r", note = document).encode())
        assertEquals(2, read.format)
        assertEquals(document, read.note)
    }

    private companion object {
        val HASH_1_3_0 = StateHash(
            "e5881b01cc0fdb8a53ac57c10adc0d968ffb851aca3770f4ceaf417e6d9501c1",
            "16fc7ee10a7869cc365988fda057dc0e63fe2c8fec8dc35229c1e9875c850724",
        )
    }
}
