package com.example.fucknotes

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fucknotes.data.db.AppDatabase
import com.example.fucknotes.data.db.NoteEntity
import com.example.fucknotes.data.repo.NotesRepository
import com.example.fucknotes.ui.home.NoteRow
import com.example.fucknotes.ui.home.NoteTile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class NoteLockTest {
    @get:Rule val compose = createComposeRule()

    @Test fun staleSavesCopiesAndShelfRenameKeepTheLock() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "note-lock-${UUID.randomUUID()}.db"
        val db = AppDatabase.builder(context, name).build()
        try {
            val repo = NotesRepository(db)
            val id = db.noteDao().insert(NoteEntity(title = "Notebook", body = "Private words"))
            val original = requireNotNull(repo.getNote(id))
            repo.setLocked(listOf(id), true)
            repo.save(original.copy(body = "Private edits"))
            repo.rename(id, "New name")
            assertTrue(repo.observeLocked(id).first())
            assertTrue(repo.hasLockedNotes())
            assertEquals("New name", repo.getNote(id)?.title)
            assertEquals("Private edits", repo.getNote(id)?.body)
            assertTrue(repo.search("Private").first().isEmpty())
            assertEquals(id, repo.search("New name").first().single().id)
            assertTrue(db.driveDao().summaries().single().locked)
            val copy = requireNotNull(repo.duplicate(id))
            assertTrue(repo.observeLocked(copy).first())
            val merged = requireNotNull(repo.merge(listOf(id, copy)))
            assertTrue(repo.observeLocked(merged).first())
            repo.setLocked(listOf(merged), false)
            assertFalse(repo.observeLocked(merged).first())
            assertEquals(merged, repo.search("Private").first().single().id)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
        Unit
    }

    @Test fun lockedShelfHidesBodyAndImagePreviews() {
        val locked = runBlocking {
            val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java)
                .setDriver(BundledSQLiteDriver()).build()
            db.noteDao().insert(NoteEntity(title = "Notebook", locked = true))
            NotesRepository(db).search("Notebook").first().single().also { db.close() }
        }
        compose.setContent {
            MaterialTheme {
                Column {
                    NoteRow(locked, "Private words", firstPageImagePath = "/image.png", selected = false)
                    NoteTile(
                        locked, "Private words", selected = false, selectionMode = false,
                        hasImages = true, hasAudio = false, firstPageImagePath = "/image.png",
                    )
                }
            }
        }
        compose.onAllNodesWithText("Private words").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("First page preview").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Locked note").assertCountEquals(2)
    }
}
