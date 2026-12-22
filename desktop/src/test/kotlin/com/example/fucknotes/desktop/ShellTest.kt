package com.example.fucknotes.desktop

import com.example.fucknotes.desktop.library.Library
import com.example.fucknotes.desktop.library.NoteDraft
import com.example.fucknotes.desktop.library.Place
import com.example.fucknotes.desktop.ui.Desk
import com.example.fucknotes.desktop.ui.DeskDialog
import com.example.fucknotes.desktop.ui.matchScore
import com.example.fucknotes.sync.Kind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList

/** The rules behind the window. */
class ShellTest {
    @get:Rule val temp = TemporaryFolder()

    private fun desk(settings: SettingsStore = SettingsStore(null), test: suspend (Desk) -> Unit) = runBlocking {
        val library = Library(FileLocalStore(temp.newFolder().toPath()))
        for (title in listOf("One", "Two", "Three")) library.create(NoteDraft("TEXT", title, body = "words of $title"))
        test(Desk(library, settings, CoroutineScope(coroutineContext), "test"))
        coroutineContext.cancelChildren()
    }
    private suspend fun until(check: () -> Boolean) = withTimeout(20_000) { while (!check()) delay(10) }
    private fun Desk.uid(title: String) = index.notes.single { it.title == title }.uid

    @Test
    fun tabsAreKeptAndComeBack() {
        val settings = SettingsStore(temp.root.toPath().resolve("settings.json"))
        desk(settings) { desk ->
            desk.open(desk.uid("One"))
            desk.open(desk.uid("Two"), newTab = true)
            desk.open(desk.uid("Three"))
            assertEquals(listOf("One", "Three"), desk.tabs.map { desk.head(it.uid)?.title })
            desk.open(desk.uid("One"))
            assertEquals("A note is never in two tabs", 2, desk.tabs.size)
            assertEquals(0, desk.active)
            val again = Desk(desk.library, SettingsStore(temp.root.toPath().resolve("settings.json")), CoroutineScope(kotlin.coroutines.coroutineContext), "test")
            assertEquals(listOf("One", "Three"), again.tabs.map { again.head(it.uid)?.title })
            assertEquals(0, again.active)
        }
    }

    @Test
    fun trashingShowsTheNextNoteAndCanBeTakenBack() = desk { desk ->
        until { desk.shown.size == 3 }
        val middle = desk.shown[1]
        val below = desk.shown[2]
        desk.open(middle.uid)
        desk.trash()
        until { desk.shown.size == 2 }
        assertEquals(below.uid, desk.current?.uid)
        until { desk.toast?.undo != null }
        checkNotNull(desk.toast?.undo)()
        until { desk.shown.size == 3 }
        assertNull(desk.head(middle.uid)?.deletedAt)
    }

    @Test
    fun aNoteLockedElsewhereDoesNotOpenWithAPasscodeMadeHere() = desk { desk ->
        val uid = desk.uid("One")
        desk.library.setLocked(listOf(uid), true)
        until { desk.head(uid)?.locked == true }
        val note = checkNotNull(desk.head(uid))
        desk.settings.update { copy(passcode = Passcode.hash("1234")) }
        assertFalse(desk.canRead(note))
        assertFalse(desk.canUnlock(note))
        val other = desk.uid("Two")
        desk.lock(setOf(other))
        until { desk.head(other)?.locked == true }
        assertTrue(desk.canUnlock(checkNotNull(desk.head(other))))
        assertFalse(desk.canRead(checkNotNull(desk.head(other))))
    }

    @Test
    fun theFirstLockAsksForAPasscodeBeforeItLocks() = desk { desk ->
        desk.lock(setOf(desk.uid("One")))
        assertTrue(desk.dialog is DeskDialog.Passcode)
        assertEquals(false, desk.head(desk.uid("One"))?.locked)
    }

    @Test
    fun searchFindsWordsAndLeavesWithTheQuery() = desk { desk ->
        desk.query = "words of two"
        until { desk.shown.map { it.title } == listOf("Two") }
        desk.go(Place.All)
        until { desk.shown.size == 3 }
    }

    @Test
    fun passcodes() {
        val stored = Passcode.hash("tide")
        assertFalse("tide" in stored)
        assertTrue(Passcode.matches("tide", stored))
        assertFalse(Passcode.matches("Tide", stored))
        assertFalse(Passcode.matches("", ""))
        assertNotEquals(stored, Passcode.hash("tide"))
    }

    @Test
    fun theBestAnswerIsFirst() {
        val names = listOf("Bring a dry bag", "New notebook", "Notebook of tides", "note")
        assertEquals(listOf("note", "Notebook of tides", "New notebook"), names.filter { matchScore(it, "note") > 0 }.sortedByDescending { matchScore(it, "note") })
        assertTrue(matchScore("Move to folder", "mtf") > 0)
        assertEquals(0, matchScore("Move to folder", "zebra"))
    }

    @Test
    fun aSecondStartHandsItsFilesToTheFirst() {
        val root = temp.newFolder().toPath()
        val opened = CopyOnWriteArrayList<List<Path>>()
        val first = checkNotNull(SingleInstance.claim(root, emptyList()))
        val file = temp.newFile("a.docx").toPath()
        // Before the window is up, what arrives has to wait for it.
        assertNull(SingleInstance.claim(root, listOf(file)))
        Thread.sleep(300)
        first.onOpen = { opened += it }
        assertNull(SingleInstance.claim(root, emptyList()))
        val end = System.currentTimeMillis() + 10_000
        while (opened.size < 2 && System.currentTimeMillis() < end) Thread.sleep(20)
        assertEquals(listOf(listOf(file), emptyList()), opened)
        first.close()
        checkNotNull(SingleInstance.claim(root, emptyList())).close()
    }

    @Test
    fun notesMadeWithoutAnAccountJoinTheFirstOne() = runBlocking {
        val root = temp.newFolder().toPath()
        val sessions = DesktopSessions(root, null, env = { null })
        assertNull("Nothing chosen yet", sessions.restore())
        val local = sessions.openLocal()
        val uid = local.library.create(NoteDraft("TEXT", "Alone", body = "written offline"))
        local.library.shutDown()
        assertEquals("The choice is remembered", listOf("Alone"), checkNotNull(sessions.restore()).let { again -> again.library.index.value.notes.map { it.title }.also { again.library.shutDown() } })

        val environment = mapOf("FUCKNOTES_SYNC_URL" to "http://127.0.0.1:9", "FUCKNOTES_SYNC_TOKEN" to "token")
        val account = checkNotNull(DesktopSessions(root, null, env = environment::get).restore())
        assertEquals("written offline", account.library.read(uid)?.body)
        val item = account.store.items().single { it.kind == Kind.NOTE && it.uid == uid }
        assertNull("New to the account", item.base)
        assertFalse(Files.exists(root.resolve("libraries").resolve("local")))
        account.library.shutDown()
        val again = checkNotNull(DesktopSessions(root, null, env = environment::get).restore())
        assertEquals(1, again.library.index.value.notes.size)
        again.library.shutDown()
    }
}
