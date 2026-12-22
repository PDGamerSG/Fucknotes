package com.example.fucknotes.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import com.example.fucknotes.desktop.library.Library
import com.example.fucknotes.desktop.library.NoteDraft
import com.example.fucknotes.desktop.ui.Desk
import com.example.fucknotes.desktop.ui.DeskDialog
import com.example.fucknotes.desktop.ui.Dialogs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Dialogs are answered from the keyboard: type, then Enter. */
class DialogTest {
    @get:Rule val temp = TemporaryFolder()
    @get:Rule val screen = createComposeRule()
    private val scope = CoroutineScope(Dispatchers.Default)
    private lateinit var desk: Desk

    @Before
    fun open() {
        val library = Library(FileLocalStore(temp.newFolder().toPath()))
        runBlocking { library.create(NoteDraft("TEXT", "One")) }
        desk = Desk(library, SettingsStore(null), scope, "test")
        screen.setContent { DesktopTheme(false) { Dialogs(desk) { } } }
    }
    @After fun close() = scope.cancel()

    private fun answer(dialog: DeskDialog, field: String, text: String) {
        desk.dialog = dialog
        screen.waitForIdle()
        val input = screen.onNode(hasContentDescription(field))
        input.performTextInput(text)
        input.performKeyInput { pressKey(Key.Enter) }
        screen.waitUntil(20_000) { desk.dialog == null }
    }

    @Test
    fun enterMakesTheNotebook() {
        answer(DeskDialog.NewPaper(canvas = false), "Title", "Waves")
        screen.waitUntil(20_000) { desk.index.notes.any { it.title == "Waves" && it.type == "NOTEBOOK" } }
    }

    @Test
    fun enterMakesTheFolder() {
        answer(DeskDialog.FolderName(null, null), "Name", "Coast")
        screen.waitUntil(20_000) { desk.index.folders.any { it.name == "Coast" } }
    }

    @Test
    fun enterDoesNotDeleteForGood() {
        var gone = false
        desk.dialog = DeskDialog.Confirm("Delete?", "It is gone then.", "Delete") { gone = true }
        screen.waitForIdle()
        screen.onNode(hasContentDescription("Cancel") or androidx.compose.ui.test.hasText("Cancel")).performKeyInput { pressKey(Key.Enter) }
        screen.waitUntil(20_000) { desk.dialog == null }
        assertFalse(gone)
    }
}
