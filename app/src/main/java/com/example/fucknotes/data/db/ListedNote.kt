package com.example.fucknotes.data.db

import com.example.fucknotes.data.model.NoteType
import com.example.fucknotes.data.model.PageAppearance
import com.example.fucknotes.data.model.PaperStyle

/**
 * A note as a list shows it: without its ink and its document, which can be megabytes, and with
 * only the beginning of its text.
 *
 * It is a type of its own so that it can never be written back: every way to store a whole note
 * takes a [NoteEntity], and only a full read makes one of those. Fetch the note by id to edit it,
 * to copy it or to export it.
 */
data class ListedNote(
    val id: Long,
    val title: String,
    /** The first 400 characters at most. */
    val body: String,
    val type: NoteType,
    val checklistJson: String,
    val folderId: Long?,
    val colorArgb: Int,
    val paperStyle: PaperStyle,
    val lineColorArgb: Int,
    val lineSpacingDp: Int,
    val pageFormat: String,
    val pageCount: Int,
    val pagesExplicitlyCreated: Boolean,
    val pinned: Boolean,
    val archived: Boolean,
    val locked: Boolean,
    val deletedAt: Long?,
    val reminderAt: Long?,
    val createdAt: Long,
    val updatedAt: Long,
    val position: Long,
    val appearance: PageAppearance,
)

/** What the note editor can change about a note, apart from its ink. Stored without touching the rest of the row. */
data class NoteContent(
    val title: String,
    val body: String,
    val type: NoteType,
    val checklistJson: String,
    val paperStyle: PaperStyle,
    val colorArgb: Int,
    val lineColorArgb: Int,
    val lineSpacingDp: Int,
    val pageFormat: String,
    val pageCount: Int,
    val pagesExplicitlyCreated: Boolean,
    val appearance: PageAppearance,
)
