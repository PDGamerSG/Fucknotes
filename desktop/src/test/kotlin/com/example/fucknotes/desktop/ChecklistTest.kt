package com.example.fucknotes.desktop

import com.example.fucknotes.desktop.edit.ChecklistState
import com.example.fucknotes.desktop.library.Library
import com.example.fucknotes.desktop.library.NoteDraft
import com.example.fucknotes.desktop.library.NoteSession
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChecklistTest {
    @get:Rule val temp = TemporaryFolder()
    private var clock = 0L

    private fun with(test: suspend (Library, NoteSession, ChecklistState) -> Unit) = runBlocking {
        val library = Library(FileLocalStore(temp.newFolder().toPath()))
        val session = checkNotNull(library.open(library.create(NoteDraft("CHECKLIST"))))
        val list = ChecklistState(session) { clock }
        list.add()
        test(library, session, list)
    }
    private val ChecklistState.texts get() = rows.map { it.text }

    @Test
    fun enterSplitsAndBackspaceJoins() = with { _, _, list ->
        list.type(list.rows[0].id, "Rope and chart")
        list.split(list.rows[0].id, 4)
        assertEquals(listOf("Rope", " and chart"), list.texts)
        assertEquals(list.rows[1].id to 0, list.wanted)
        assertTrue(list.join(list.rows[1].id))
        assertEquals(listOf("Rope and chart"), list.texts)
        assertEquals(list.rows[0].id to 4, list.wanted)
        assertFalse("Nothing above the first line", list.join(list.rows[0].id))
    }

    @Test
    fun pastedLinesBecomeItemsAndUndoTakesARunOfTypingTogether() = with { _, _, list ->
        val first = list.rows[0].id
        for (text in listOf("R", "Ro", "Rop", "Rope")) { clock += 100; list.type(first, text) }
        clock += 5_000
        list.type(first, "Rope\nChart\nTape")
        assertEquals(listOf("Rope", "Chart", "Tape"), list.texts)
        list.undo()
        assertEquals(listOf("Rope"), list.texts)
        list.undo()
        assertEquals(listOf(""), list.texts)
        list.redo(); list.redo()
        assertEquals(listOf("Rope", "Chart", "Tape"), list.texts)
        list.move(list.rows[2].id, -2)
        assertEquals(listOf("Tape", "Rope", "Chart"), list.texts)
        list.toggle(list.rows[1].id)
        list.clearDone()
        assertEquals(listOf("Tape", "Chart"), list.texts)
    }

    @Test
    fun everythingIsInTheNoteWhenItCloses() = with { library, session, list ->
        list.type(list.rows[0].id, "Rope")
        list.toggle(list.rows[0].id)
        library.close(session.note.value.uid)
        assertEquals(listOf("Rope" to true), rowsOf(checkNotNull(library.read(session.note.value.uid)).checklistJson).map { it.text to it.checked })
    }
}
