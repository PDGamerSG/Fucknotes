package com.example.fucknotes.desktop

import com.example.fucknotes.sync.Base
import com.example.fucknotes.sync.FolderDoc
import com.example.fucknotes.sync.Kind
import com.example.fucknotes.sync.NoteDoc
import kotlinx.serialization.Serializable

/** What the shelf knows of a note without opening its file: ink and documents run to megabytes. */
@Serializable
internal data class NoteHead(
    override val uid: String,
    val title: String = "",
    val type: String = "TEXT",
    /** The first words, for a row of the list. Blank for a locked note. */
    val snippet: String = "",
    val paperStyle: String = "PLAIN",
    val colorArgb: Int = 0,
    val pageFormat: String = "A4",
    val pageCount: Int = 1,
    val appearance: String = "FOLLOW",
    val folderUid: String? = null,
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val locked: Boolean = false,
    val deletedAt: Long? = null,
    val position: Long = 0,
    val tags: List<String> = emptyList(),
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    /** SHA-256 of everything attached, so files nothing names any more can be cleared away. */
    val media: List<String> = emptyList(),
    /** Changes with every version of the note; what is derived from one is named by it. */
    val stamp: String = "",
) : Headed

/** Anything a list row can stand for. */
internal interface Headed { val uid: String }

internal val NoteHead.isInk: Boolean get() = type == "NOTEBOOK" || type == "DRAWING"
internal val NoteHead.shownTitle: String get() = title.ifBlank { "Untitled" }
internal fun NoteHead.night(systemDark: Boolean) = nightFor(appearance, systemDark)

private fun nightFor(appearance: String, systemDark: Boolean) = when (appearance) {
    "DARK", "PITCH_BLACK" -> true
    "LIGHT" -> false
    else -> systemDark
}

internal data class LibraryIndex(val notes: List<NoteHead> = emptyList(), val folders: List<FolderDoc> = emptyList())

private const val SNIPPET = 220

internal fun NoteDoc.head(stamp: String) = NoteHead(
    uid, title, type,
    snippet = if (locked) "" else words().take(SNIPPET * 2).replace(Regex("\\s+"), " ").trim().take(SNIPPET),
    paperStyle, colorArgb, pageFormat, pageCount, appearance, folderUid, pinned, archived, locked, deletedAt,
    position, tags, createdAt, updatedAt, media.map { it.sha256 }.distinct(), stamp,
)

/** Everything typed in the note. */
internal fun NoteDoc.words(): String =
    if (type == "CHECKLIST") rowsOf(checklistJson).joinToString("\n") { it.text } else body

/** An item as the index cache keeps it. [size] and [modified] tell whether the file is still the one read. */
@Serializable
internal data class Header(
    /** The name of the item's file; empty when it has none. */
    val file: String,
    val kind: Kind,
    val uid: String,
    val stamp: String,
    val syncedStamp: String?,
    val base: Base? = null,
    val note: NoteHead? = null,
    val folder: FolderDoc? = null,
    /** The user deleted it for good; the record stays until every device can know. */
    val removed: Boolean = false,
    val size: Long = -1,
    val modified: Long = -1,
) {
    val edited: Boolean get() = removed || stamp != syncedStamp
}
