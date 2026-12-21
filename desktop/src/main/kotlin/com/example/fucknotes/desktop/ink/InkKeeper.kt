package com.example.fucknotes.desktop.ink

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.fucknotes.sync.MediaRef
import com.example.fucknotes.sync.NoteDoc

/**
 * The note's ink between the page and the note's file: what is on the page now, the way back, and
 * the text it was last stored as.
 *
 * Only strokes that are new or changed are ever coded, and the note's text is joined when it is
 * saved, not while writing. If the note changes underneath, from another device or another part of
 * the app, both sides' changes are kept.
 */
internal class InkKeeper(private val session: InkSession, opened: NoteDoc, private var drawing: DrawingText) {
    var state: InkState by mutableStateOf(InkState.of(opened, drawing))
        private set

    /** The state the note was last seen to hold, and its text. */
    private var stored: InkState = state
    private var storedText: String = opened.drawingJson

    private val past = ArrayDeque<InkState>()
    private val future = ArrayDeque<InkState>()
    var undoSteps by mutableIntStateOf(0)
        private set
    var redoSteps by mutableIntStateOf(0)
        private set

    val unsaved: Boolean get() = state !== stored

    fun change(next: InkState) {
        if (next == state) return
        past.addLast(state)
        if (past.size > MAX_STEPS) past.removeFirst()
        future.clear()
        state = next
        count()
    }

    fun undo(): Boolean = step(past, future)
    fun redo(): Boolean = step(future, past)

    private fun step(from: ArrayDeque<InkState>, to: ArrayDeque<InkState>): Boolean {
        val next = from.removeLastOrNull() ?: return false
        to.addLast(state)
        state = next
        count()
        return true
    }

    private fun count() {
        undoSteps = past.size
        redoSteps = future.size
    }

    /** A save in two halves: joining the text, which any thread may do, and handing it over. */
    class Save(val state: InkState, val base: InkState, val text: String?)

    fun prepare(now: InkState): Save {
        val before = stored
        val text = if (now.strokes === before.strokes) null else drawing.with(now.strokes.map { it.text })
        return Save(now, before, text)
    }

    fun commit(save: Save) {
        if (save.base !== stored) return // The note changed meanwhile, and what is here now has yet to be saved.
        val now = save.state
        val base = stored
        val baseText = storedText
        val text = save.text ?: baseText
        session.edit { doc ->
            if (doc.drawingJson == baseText && doc.media == mediaIn(doc, base) && PaperSettings.of(doc) == base.paper)
                now.paper.on(doc.copy(drawingJson = text, media = if (now.media == base.media) doc.media else now.media))
            else merged(doc, now)?.let { (state, drawing) ->
                state.paper.on(doc.copy(drawingJson = drawing.with(state.strokes.map { it.text }), media = state.media))
            } ?: doc
        }
        stored = now
        storedText = text
        adopt(session.note.value)
    }

    private fun mediaIn(doc: NoteDoc, state: InkState): List<MediaRef>? =
        state.media.takeIf { it == InkState.inOrder(doc.media) }?.let { doc.media }

    /**
     * Takes over what the note holds, if someone else changed it. The way back ends here: an
     * earlier state knows nothing of the other side's changes, and undo must never remove them.
     */
    fun adopt(doc: NoteDoc) {
        val same = doc.drawingJson === storedText || doc.drawingJson == storedText
        if (same && PaperSettings.of(doc) == stored.paper && InkState.inOrder(doc.media) == stored.media) return
        val (next, text) = merged(doc, state) ?: return
        val theirs = if (same) stored.copy(media = InkState.inOrder(doc.media), paper = PaperSettings.of(doc))
            else InkState.of(doc, text, next.strokes.associateBy { it.text })
        val untouched = state === stored || state == stored
        drawing = text
        storedText = doc.drawingJson
        stored = theirs
        state = if (untouched) theirs else next
        past.clear()
        future.clear()
        count()
    }

    /** [ours] and the note's own changes since [stored] together, or null if the note's ink cannot be read. */
    private fun merged(doc: NoteDoc, ours: InkState): Pair<InkState, DrawingText>? {
        val text = if (doc.drawingJson == storedText) drawing else DrawingText.parse(doc.drawingJson) ?: return null
        val mine = ours.strokes.associateBy { it.text }
        val before = if (doc.drawingJson == storedText) null else stored.strokes.mapTo(HashSet()) { it.text }
        val strokes = if (before == null) ours.strokes else {
            val theirs = text.strokes.toHashSet()
            text.strokes.filter { it !in before || it in mine }.map { mine[it] ?: InkStroke.stored(it) } +
                ours.strokes.filter { it.text !in before && it.text !in theirs }
        }
        val media = doc.media.filter { it !in stored.media || it in ours.media } +
            ours.media.filter { it !in stored.media && it !in doc.media }
        return InkState(ours.notebook, strokes, InkState.inOrder(media),
            ours.paper.mergedWith(PaperSettings.of(doc), stored.paper)) to text
    }

    private companion object { const val MAX_STEPS = 100 }
}
