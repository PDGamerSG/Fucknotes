package com.example.fucknotes.sync

import androidx.annotation.MainThread
import com.example.fucknotes.data.db.NoteEntity

/**
 * Coordinates the synchronous editor callbacks with Room's suspending writes. A remote write
 * reserves a clean note until commit and hands its new row to every editor before queued input runs.
 */
internal class OpenNotes {
    @Volatile private var busyIds: Set<Long> = emptySet()
    @Volatile private var waitingIds: Set<Long> = emptySet()
    private val editors = mutableSetOf<Editor>()
    private val applying = mutableMapOf<Long, MutableList<() -> Unit>>()

    fun isBusy(id: Long): Boolean = id in busyIds || id in waitingIds

    @MainThread
    fun open(id: Long, onRemote: (NoteEntity?) -> Unit, flush: suspend () -> Unit): Editor =
        Editor(id, onRemote, flush).also { editors.add(it) }

    @MainThread
    fun reserve(id: Long): Boolean {
        if (isBusy(id) || id in applying) return false
        applying[id] = mutableListOf()
        return true
    }

    /** An edit that starts while SQL is running takes precedence if the write can still roll back. */
    @MainThread
    fun canCommit(id: Long): Boolean = !isBusy(id)

    @MainThread
    fun finish(id: Long, committed: Boolean, note: NoteEntity?) {
        val queued = checkNotNull(applying.remove(id))
        if (committed) editors.filter { it.id == id }.forEach { it.onRemote(note) }
        try {
            queued.forEach { it() }
        } finally {
            waitingIds = waitingIds - id
        }
    }

    @MainThread
    suspend fun flush() {
        editors.toList().forEach { it.flush() }
    }

    inner class Editor(val id: Long, val onRemote: (NoteEntity?) -> Unit, val flush: suspend () -> Unit) {
        private var closed = false

        var busy: Boolean = false
            @MainThread set(value) {
                if (field == value || closed) return
                field = value
                busyIds = if (value) busyIds + id
                    else if (editors.none { it.id == id && it.busy }) busyIds - id else busyIds
            }

        @MainThread
        fun edit(action: () -> Unit) {
            if (closed) return
            val queued = applying[id]
            if (queued == null) action()
            else {
                waitingIds = waitingIds + id
                queued.add { if (!closed) action() }
            }
        }

        @MainThread
        fun close() {
            busy = false
            closed = true
            editors.remove(this)
        }
    }
}
