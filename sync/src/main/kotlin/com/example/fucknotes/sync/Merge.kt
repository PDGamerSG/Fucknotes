package com.example.fucknotes.sync

/** What two concurrent versions of a note become. */
internal data class Merged(
    val note: NoteDoc,
    /** The version whose writing did not fit in [note]; it has to be kept as a note of its own. */
    val spare: NoteDoc? = null,
)

/**
 * Joins two versions of one note that grew from the same [base] state.
 *
 * Writing and shelf placement are judged apart. When one side wrote and the other only moved the
 * note, both changes fit in one note. When both wrote, [ours] stays and [theirs] is handed back as
 * the spare: ink and text are never blended by guesswork, and never dropped.
 */
internal fun merge(ours: NoteDoc, theirs: NoteDoc, base: StateHash?): Merged {
    val a = ours.hash()
    val b = theirs.hash()
    val newest = if (ours.updatedAt >= theirs.updatedAt) ours else theirs
    val place = when {
        base != null && a.meta == base.meta -> theirs
        base != null && b.meta == base.meta -> ours
        else -> newest
    }
    var spare: NoteDoc? = null
    val writing = when {
        a.content == b.content -> ours
        base != null && a.content == base.content -> theirs
        base != null && b.content == base.content -> ours
        else -> ours.also { spare = theirs }
    }
    var note = writing.withMetaOf(place).copy(
        updatedAt = maxOf(ours.updatedAt, theirs.updatedAt), createdAt = minOf(ours.createdAt, theirs.createdAt),
    )
    // Trashing a note that someone is still writing in must not bury the new writing.
    val wrote = a.content != b.content
    if (wrote && note.deletedAt != null && writing.deletedAt == null) note = note.copy(deletedAt = null)
    return Merged(note, spare)
}
