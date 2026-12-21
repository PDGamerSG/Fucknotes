package com.example.fucknotes.ui.editor

import com.example.fucknotes.ui.editor.tabs.OpenTabs

data class SplitNoteChoice(
    val noteId: Long,
    val title: String,
    val isOpen: Boolean = false,
)

enum class SplitOrientation { SIDE_BY_SIDE, STACKED }

fun splitOrientation(widthDp: Float, heightDp: Float = 0f): SplitOrientation =
    if (widthDp >= SPLIT_WIDE_BREAKPOINT_DP && widthDp >= heightDp) SplitOrientation.SIDE_BY_SIDE
    else SplitOrientation.STACKED

fun splitNoteChoices(
    currentNoteId: Long,
    openTabs: List<OpenTabs.Tab>,
    shelfNotes: List<SplitNoteChoice>,
): List<SplitNoteChoice> {
    val result = mutableListOf<SplitNoteChoice>()
    val seen = mutableSetOf<Long>()
    openTabs.asSequence()
        .filter { it.noteId != currentNoteId }
        .forEach { tab ->
            if (seen.add(tab.noteId)) {
                result += SplitNoteChoice(tab.noteId, tab.title.ifBlank { "Untitled" }, isOpen = true)
            }
        }
    shelfNotes.asSequence()
        .filter { it.noteId != currentNoteId && seen.add(it.noteId) }
        .forEach { note -> result += note.copy(isOpen = false) }
    return result
}

const val SPLIT_WIDE_BREAKPOINT_DP = 720f
