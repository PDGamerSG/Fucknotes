package com.example.fucknotes.document.templates

import com.example.fucknotes.document.RichDocument

/** Something to start a document from. Words in square brackets are there to be written over. */
class DocumentTemplate(
    /** Stable, for remembering a choice; never shown. */
    val id: String,
    val name: String,
    val description: String,
    private val build: () -> RichDocument,
) {
    /** A new document each time: block ids have to be unique across notes that are merged later. */
    fun create(): RichDocument = build()
}

/** What "New document" offers, on every device in this order. */
object DocumentTemplates {
    val blank = DocumentTemplate("blank", "Blank", "An empty page") { RichDocument() }

    val all: List<DocumentTemplate> = listOf(
        blank,
        DocumentTemplate("lecture", "Lecture notes", "Cues beside your notes, then a summary", ::lectureNotes),
        DocumentTemplate("report", "Assignment or report", "Cover, contents and numbered pages", ::report),
        DocumentTemplate("meeting", "Meeting notes", "Agenda, decisions and who does what", ::meetingNotes),
        DocumentTemplate("resume", "Resume", "One page, ready to fill in", ::resume),
        DocumentTemplate("letter", "Letter", "Addresses, date and signature", ::letter),
    )

    fun byId(id: String): DocumentTemplate = all.firstOrNull { it.id == id } ?: blank
}
