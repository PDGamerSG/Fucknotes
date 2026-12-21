package com.example.fucknotes.document.edit

/** What kind of edit a step is; only typing and deleting letter by letter join into one step. */
enum class EditKind { TYPING, ERASING, OTHER }

/**
 * Undo and redo as whole documents, which costs little as versions share everything they agree on.
 * Typing joins into steps of a word; a pause, a jump of the caret or another edit starts a new one.
 */
class History(start: EditState, private val limit: Int = 400) {
    var now: EditState = start
        private set
    private val past = ArrayDeque<EditState>()
    private val future = ArrayDeque<EditState>()
    private var kind = EditKind.OTHER
    private var at = 0L
    private var ended = true

    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    /** Moving the caret changes no document and is no step of its own. */
    fun select(state: EditState) {
        if (state.selection != now.selection) ended = true
        now = state
    }

    fun push(next: EditState, kind: EditKind = EditKind.OTHER, time: Long = 0, startsWord: Boolean = false) {
        if (next.document === now.document) {
            // Formatting for the next letter only: nothing to take back yet.
            now = next
            return
        }
        val joins = !ended && kind != EditKind.OTHER && kind == this.kind && !startsWord && time - at < PAUSE && past.isNotEmpty()
        if (!joins) {
            past.addLast(now)
            if (past.size > limit) past.removeFirst()
        }
        future.clear()
        now = next
        this.kind = kind
        at = time
        ended = false
    }

    fun undo(): EditState? {
        val before = past.removeLastOrNull() ?: return null
        future.addLast(now)
        return settle(before)
    }

    fun redo(): EditState? {
        val after = future.removeLastOrNull() ?: return null
        past.addLast(now)
        return settle(after)
    }

    private fun settle(state: EditState): EditState {
        now = state
        ended = true
        return state
    }

    private companion object { const val PAUSE = 1500L }
}
