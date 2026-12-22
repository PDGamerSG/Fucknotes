package com.example.fucknotes.desktop.library

import com.example.fucknotes.desktop.FileLocalStore
import com.example.fucknotes.desktop.OpenNote
import com.example.fucknotes.desktop.ink.InkSession
import com.example.fucknotes.sync.MediaRef
import com.example.fucknotes.sync.NoteDoc
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One open note. Edits happen in memory at once and are written after a short pause.
 *
 * While something is unwritten the note is [busy] and sync leaves it alone. Otherwise a version from
 * another device replaces the note in place and [generation] counts up. Editors that hold a copy of
 * their own (a text field, a document) name the generation they were filled from: an edit that grew
 * from a version already replaced is refused, because taking it would undo the other device's work.
 */
internal class NoteSession(
    initial: NoteDoc,
    private val store: FileLocalStore,
    scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) : InkSession, OpenNote {
    val uid = initial.uid
    private val content = MutableStateFlow(initial)
    override val note: StateFlow<NoteDoc> = content.asStateFlow()
    private val replacements = MutableStateFlow(0)
    val generation: StateFlow<Int> = replacements.asStateFlow()
    private val removal = MutableStateFlow(false)
    /** Deleted for good, here or on another device. */
    val gone: StateFlow<Boolean> = removal.asStateFlow()
    private val problem = MutableStateFlow<String?>(null)
    /** Why the last save failed; the writing is still here and is tried again. */
    val failure: StateFlow<String?> = problem.asStateFlow()

    private var closed = false
    private var version = 0L
    private var later: ((NoteDoc) -> NoteDoc)? = null
    private val dirty = MutableStateFlow(false)
    val unsaved: StateFlow<Boolean> = dirty.asStateFlow()
    override val busy: Boolean get() = dirty.value

    private val signal = Channel<Unit>(Channel.CONFLATED)
    private val saving = Mutex()

    init {
        store.hold(uid, this)
        scope.launch {
            for (edit in signal) {
                // Wait for a pause in the writing, but never leave much of it in memory alone.
                withTimeoutOrNull(LONGEST_WAIT_MS) {
                    while (withTimeoutOrNull(QUIET_MS) { signal.receiveCatching().isSuccess } == true) { /* still writing */ }
                }
                while (!save()) delay(RETRY_MS)
            }
        }
    }

    override fun edit(change: (NoteDoc) -> NoteDoc) { edit(null, true, change) }

    /** Moving a note on the shelf is not an edit of it: [touch] false keeps its date. */
    fun edit(from: Int? = null, touch: Boolean = true, change: (NoteDoc) -> NoteDoc): Boolean {
        synchronized(this) {
            if (closed || removal.value || (from != null && from != replacements.value)) return false
            settle()
            val old = content.value
            val next = change(old)
            if (next == old) return true
            content.value = if (touch && next.updatedAt == old.updatedAt) next.copy(updatedAt = maxOf(now(), old.updatedAt + 1)) else next
            changed()
        }
        return true
    }

    /**
     * An edit too expensive to work out for every key pressed, such as encoding a document: [change]
     * runs right before the next save, and replaces an earlier one that has not run yet.
     */
    fun editLater(from: Int, change: (NoteDoc) -> NoteDoc): Boolean {
        synchronized(this) {
            if (closed || removal.value || from != replacements.value) return false
            later = change
            changed()
        }
        return true
    }

    private fun changed() {
        version++
        dirty.value = true
        signal.trySend(Unit)
    }

    private fun settle() {
        val change = later ?: return
        later = null
        content.value = change(content.value).copy(updatedAt = maxOf(now(), content.value.updatedAt + 1))
    }

    override fun replace(doc: NoteDoc?, commit: () -> Unit): Boolean = synchronized(this) {
        if (dirty.value) return false
        commit()
        if (doc == null) removal.value = true
        else {
            content.value = doc
            replacements.value++
        }
        true
    }

    /** Writes until nothing is left to write. Throws what the disk said. */
    suspend fun flush() { check(save()) { problem.value ?: "The note could not be saved" } }

    private suspend fun save(): Boolean = saving.withLock {
        while (dirty.value) {
            prepareLater()
            val (doc, written) = synchronized(this) { settle(); content.value to version }
            try {
                if (store.save(doc) == null) removal.value = true
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                problem.value = error.message ?: error.javaClass.simpleName
                return false
            }
            synchronized(this) { if (version == written || removal.value) dirty.value = false }
            problem.value = null
        }
        true
    }

    /** Works the postponed edit out without holding up the next key. */
    private fun prepareLater() {
        val (change, base) = synchronized(this) { later to content.value }
        val next = change?.invoke(base) ?: return
        synchronized(this) { if (later === change && content.value === base) later = { next } }
    }

    override suspend fun addPicture(bytes: ByteArray, extension: String): MediaRef =
        MediaRef(store.addMedia(bytes), extension.lowercase(), "IMAGE", createdAt = now())

    /** The note was deleted for good: what is unsaved goes with it. */
    fun discard() {
        synchronized(this) { removal.value = true; dirty.value = false }
        close()
    }

    /** Lets go of the note. Refused while something is unsaved; afterwards it takes no more edits. */
    fun close(): Boolean {
        synchronized(this) {
            if (dirty.value && !removal.value) return false
            closed = true
        }
        store.release(uid, this)
        signal.close()
        return true
    }

    private companion object {
        const val QUIET_MS = 400L
        const val LONGEST_WAIT_MS = 3_000L
        const val RETRY_MS = 3_000L
    }
}
