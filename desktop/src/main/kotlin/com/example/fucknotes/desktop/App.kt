package com.example.fucknotes.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import androidx.compose.foundation.window.WindowDraggableArea
import com.example.fucknotes.desktop.edit.PICTURES
import com.example.fucknotes.desktop.files.FileDialogs
import com.example.fucknotes.desktop.files.NoteFiles
import com.example.fucknotes.desktop.library.Place
import com.example.fucknotes.desktop.ui.AccountPage
import com.example.fucknotes.desktop.ui.AppMenuBar
import com.example.fucknotes.desktop.ui.Chrome
import com.example.fucknotes.desktop.ui.Covers
import com.example.fucknotes.desktop.ui.Desk
import com.example.fucknotes.desktop.ui.DeskDialog
import com.example.fucknotes.desktop.ui.DialogPanel
import com.example.fucknotes.desktop.ui.Emphasis
import com.example.fucknotes.desktop.ui.ExportFormat
import com.example.fucknotes.desktop.ui.Modal
import com.example.fucknotes.desktop.ui.PushButton
import com.example.fucknotes.desktop.ui.SettingsPage
import com.example.fucknotes.desktop.ui.ShellActions
import com.example.fucknotes.desktop.ui.SyncState
import com.example.fucknotes.desktop.ui.Welcome
import com.example.fucknotes.desktop.ui.WindowFrame
import com.example.fucknotes.desktop.ui.Workbench
import com.example.fucknotes.desktop.ui.runShortcut
import com.example.fucknotes.sync.RemoteStore
import com.example.fucknotes.sync.SyncStatus
import com.example.fucknotes.sync.offlineLine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.Frame
import java.awt.KeyboardFocusManager
import java.awt.datatransfer.DataFlavor
import java.awt.desktop.QuitResponse
import java.awt.event.InputEvent
import java.io.File
import java.nio.file.Path
import kotlin.io.path.extension

/** Everything that belongs to one open library. */
internal class OpenLibrary(val session: DesktopSession, settings: SettingsStore, scope: CoroutineScope, dialogs: FileDialogs) {
    val desk = Desk(session.library, settings, scope, session.cache.fileName.toString())
    private val author = session.account.name.ifBlank { session.account.email }.takeIf { session.engine != null }.orEmpty()
    private val files = NoteFiles(session.library, dialogs, author, scope)
    val bench = Workbench(desk, ReaderAssets(session.store), dialogs, files, author)
    val covers = Covers(session.cache.resolve("covers"), { files.pictures(it.copy(media = it.media.filter { ref -> ref.pageIndex == 0 }), maxPixels = 640) }, session.store.blobGeneration) { session.library.read(it) }
}

/** The app behind the window: which library is open, signing in and out, and closing without losing a word. */
internal class AppState(private val sessions: DesktopSessions, val settings: SettingsStore) {
    /** Outlives every screen, so nothing that is being saved stops when one goes. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val dialogs = FileDialogs { window }
    var window: Frame? = null
    var quit: (QuitResponse?) -> Unit = { it?.performQuit() }

    var library by mutableStateOf<OpenLibrary?>(null)
        private set
    /** While true no editor is on screen: each has put its last words into its note. */
    var closing by mutableStateOf(false)
        private set
    /** The window has nothing more to show while the last changes go out. */
    var hidden by mutableStateOf(false)
        private set
    private var cleared = CompletableDeferred<Unit>()
    private val leaving = Mutex()
    private var quitting = false
    private var loseChanges = false
    var starting by mutableStateOf(true)
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
    var engineFailure by mutableStateOf<SyncStatus?>(null)
        private set
    var signingOut by mutableStateOf(false)
    private var engineJob: Job? = null
    private var away: Job? = null
    private var waiting = emptyList<Path>()

    val available: Boolean get() = sessions.client != null
    val canSignOut: Boolean get() = !sessions.testMode && !busy && library?.session?.engine != null

    init {
        scope.launch {
            try {
                attach(sessions.restore())
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                message = "Your saved sign-in could not be opened. Continue with Google again."
            } finally {
                starting = false
            }
        }
    }

    private fun attach(session: DesktopSession?) {
        engineFailure = null
        library = session?.let { OpenLibrary(it, settings, scope, dialogs) }
        runEngine()
        library?.let { opened ->
            scope.launch {
                // Housekeeping waits until the first notes are read.
                delay(20_000)
                if (library !== opened) return@launch
                runCatching { opened.covers.tidy(opened.desk.index.notes) }
            }
        }
        waiting.takeIf { it.isNotEmpty() && library != null }?.let { waiting = emptyList(); open(it) }
    }

    private fun runEngine() {
        val engine = library?.session?.engine ?: return
        engineFailure = null
        engineJob = scope.launch(Dispatchers.Default) {
            try {
                engine.run()
            } catch (error: CancellationException) {
                throw error
            } catch (_: RemoteStore.SignInRequired) {
                engineFailure = SyncStatus(SyncStatus.Phase.SIGN_IN)
            } catch (_: Exception) {
                engineFailure = SyncStatus(SyncStatus.Phase.ERROR, "Sync stopped. Use Sync now to try again.")
            }
        }
    }

    fun syncNow() {
        scope.launch { engineJob?.cancelAndJoin(); runEngine() }
    }

    fun stayLocal() {
        if (busy || library != null) return
        scope.launch { attach(sessions.openLocal()) }
    }

    /** Takes the editors off the screen, writes everything, and closes the library's files. */
    private suspend fun detach() = leaving.withLock {
        val open = library ?: return@withLock
        clearScreen()
        engineJob?.cancelAndJoin()
        open.session.library.shutDown()
        library = null
        closing = false
    }

    /** An editor hands in its last words as it goes. A minimised window may not get to draw, so this does not wait forever. */
    private suspend fun clearScreen() {
        cleared = CompletableDeferred()
        closing = true
        withTimeoutOrNull(1_500) { cleared.await() }
    }

    fun screenCleared() { cleared.complete(Unit) }

    fun signIn() {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            val before = library?.session
            try {
                if (before?.engine != null) {
                    sessions.reconnect(before)
                    // Restart the same engine in case it stopped when the token expired.
                    engineJob?.cancelAndJoin()
                    runEngine()
                } else attach(sessions.signIn(beforeJoin = { withContext(Dispatchers.Main) { detach() } }))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                message = (error as? RemoteStore.SignInRequired)?.message ?: "Signing in to Google did not work. Try again."
                // The local library was let go for the join that did not happen.
                if (library == null && before != null) attach(runCatching { sessions.restore() }.getOrNull())
            } finally {
                busy = false
            }
        }
    }

    fun signOut(remove: Boolean) {
        val session = library?.session ?: return
        signingOut = false
        busy = true
        message = null
        scope.launch {
            try {
                detach()
                sessions.signOut(session)
                if (remove) sessions.removeCopies(session)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                message = "Not everything could be removed. Your notes are still in this app's folder."
            } finally {
                busy = false
            }
        }
    }

    /**
     * Before the app ends: every word on disk, and a moment for the last changes to reach the account.
     * False when the app has to stay, because something could not be saved.
     */
    suspend fun close(): Boolean {
        if (quitting) return false
        quitting = true
        return leaving.withLock {
            settings.save()
            val open = library ?: return@withLock true
            clearScreen()
            val failure = runCatching { open.session.library.flush() }.exceptionOrNull()
            if (failure != null && !loseChanges) {
                closing = false
                quitting = false
                open.desk.dialog = DeskDialog.Confirm("Your last changes are not saved", "${failure.message ?: "The disk did not take them."} Make room or check the disk, and they will be saved.", "Quit and lose them") {
                    loseChanges = true
                    quit(null)
                }
                return@withLock false
            }
            hidden = true
            if (open.session.engine?.status?.value?.phase in listOf(SyncStatus.Phase.SYNCING, SyncStatus.Phase.IDLE)) {
                withTimeoutOrNull(LAST_SYNC_MS) { open.session.store.pending.first { it == 0 } }
            }
            engineJob?.cancelAndJoin()
            // With no editor left there is no undo that could ask for a removed picture again.
            runCatching { open.session.store.clearUnusedMedia() }
            runCatching { open.session.library.shutDown() }
            true
        }
    }

    fun focused(now: Boolean) {
        val open = library ?: return
        away?.cancel()
        if (now) return
        away = scope.launch {
            open.desk.act { open.session.library.flush() }
            settings.save()
            delay(LEFT_ALONE_MS)
            open.desk.lockAgain()
        }
    }

    fun key(event: KeyEvent): Boolean = library?.let { runShortcut(it.desk, actions(it), event) } == true

    fun showSettings(about: Boolean) { library?.desk?.dialog = DeskDialog.Settings(if (about) SettingsPage.ABOUT else SettingsPage.GENERAL) }

    /** Files from the Finder, the Explorer, or a drop on the window. */
    fun open(files: List<Path>) {
        if (files.isEmpty()) return
        val open = library
        if (open == null) { waiting = waiting + files; return }
        val desk = open.desk
        // Pictures go into the note that is open, if it can hold them. Anything else becomes a note.
        if (files.all { it.extension.lowercase() in PICTURES } && desk.editor?.take(files) == true) return
        desk.work("Importing…") { progress ->
            val place = desk.place
            val read = open.bench.files.import(files, (place as? Place.Folder)?.uid, listOfNotNull((place as? Place.Tag)?.name), progress)
            read.notes.lastOrNull()?.let(desk::created)
            if (read.warnings.isNotEmpty()) desk.say(read.warnings.take(3).joinToString("\n") + if (read.warnings.size > 3) "\nand ${read.warnings.size - 3} more." else "", problem = true)
            else if (read.notes.size > 1) desk.say("${read.notes.size} notes imported")
        }
    }

    fun actions(open: OpenLibrary): ShellActions = object : ShellActions {
        private val desk = open.desk
        override val canSignIn get() = available && !busy && open.session.engine == null
        override val canSignOut get() = this@AppState.canSignOut
        override val syncs get() = open.session.engine != null
        override fun signIn() = this@AppState.signIn()
        override fun signOut() { signingOut = true }
        override fun syncNow() = this@AppState.syncNow()
        override fun importFiles() { desk.act { this@AppState.open(open.bench.files.choose()) } }
        override fun export(uid: String, format: ExportFormat) {
            desk.work("Exporting…") { progress ->
                val path = open.bench.files.export(uid, format, desk.editor?.takeIf { desk.current?.uid == uid }?.headingPages.orEmpty(), progress) ?: return@work
                desk.say(if (format == ExportFormat.PDF) "Saved ${path.fileName}" else "Exported ${path.fileName}", if (platform == "macos") "Show in Finder" else "Show in folder") { reveal(path) }
            }
        }
        override fun print(uid: String) { desk.work("Preparing to print…") { open.bench.files.print(uid, it) } }
        override fun minimize() { window?.extendedState = Frame.ICONIFIED }
        override fun maximize() { window?.let { it.extendedState = if (it.extendedState and Frame.MAXIMIZED_BOTH != 0) Frame.NORMAL else Frame.MAXIMIZED_BOTH } }
        override fun quit() = this@AppState.quit(null)
        override fun key(code: Int, shift: Boolean) = sendKey(code, shift)
    }

    private fun reveal(path: Path) {
        scope.launch(Dispatchers.IO) {
            runCatching {
                when (platform) {
                    "macos" -> ProcessBuilder("open", "-R", path.toString()).start()
                    "windows" -> ProcessBuilder("explorer.exe", "/select,$path").start()
                    else -> java.awt.Desktop.getDesktop().open(path.parent.toFile())
                }
            }
        }
    }

    private var sending = false

    /**
     * Copy, Paste and their like are for whatever has the caret, which knows them as keys. A key nobody
     * took comes back here through the menu's own shortcut; [sending] keeps that from going round.
     */
    private fun sendKey(code: Int, shift: Boolean) {
        if (sending) return
        val owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner ?: window?.mostRecentFocusOwner ?: return
        val held = (if (platform == "macos") InputEvent.META_DOWN_MASK else InputEvent.CTRL_DOWN_MASK) or if (shift) InputEvent.SHIFT_DOWN_MASK else 0
        sending = true
        try {
            for (id in listOf(java.awt.event.KeyEvent.KEY_PRESSED, java.awt.event.KeyEvent.KEY_RELEASED)) {
                owner.dispatchEvent(java.awt.event.KeyEvent(owner, id, System.currentTimeMillis(), held, code, java.awt.event.KeyEvent.CHAR_UNDEFINED))
            }
        } finally { sending = false }
    }

    private companion object {
        const val LAST_SYNC_MS = 4_000L
        const val LEFT_ALONE_MS = 5 * 60_000L
    }
}

@Composable
internal fun FrameWindowScope.App(app: AppState, window: WindowState) {
    val open = app.library
    if (open == null || app.closing) {
        // By the time this runs, the editors are gone and what they had is in their notes.
        LaunchedEffect(app.closing) { if (app.closing) app.screenCleared() }
        Box(Modifier.fillMaxSize().background(LocalColors.current.shelf)) {
            if (!app.starting && !app.closing) Welcome(app.available, app.busy, app.message, app::signIn, app::stayLocal)
        }
        return
    }
    val status = open.session.engine?.status?.collectAsState()?.value ?: SyncStatus()
    val devices = open.session.engine?.devices?.collectAsState()?.value.orEmpty()
    val pending by open.session.store.pending.collectAsState()
    val shell = remember(open) { app.actions(open) }
    val mac = platform == "macos"
    val arriving = open.session.store.arriving.collectAsState().value.notes.values
    val notes = remember(open.desk.index) { open.desk.index.notes.count { it.deletedAt == null } }
    val bytes by produceState<Long?>(null, open, arriving.isEmpty(), notes) { value = open.session.store.bytesUsed() }
    val sync = SyncState(open.session.account.takeIf { open.session.engine != null }, app.engineFailure ?: status, pending, arriving,
        offlineLine(notes, arriving, bytes, levelWithAccount = status.lastSyncAt > 0, if (mac) "Mac" else "computer"))
    val scope = rememberCoroutineScope()
    // The strip covers the title bar, so the double-click the system would answer there ends up here.
    val enlarge: () -> Unit = remember(window) { { scope.launch { window.doubleClicked(withContext(Dispatchers.IO) { titleBarAction() }) } } }
    val chrome = remember(window.placement) {
        Chrome(if (mac && window.placement != WindowPlacement.Fullscreen) 70.dp else 0.dp, menu = !mac,
            drag = { modifier, content ->
                if (mac) WindowDraggableArea(modifier.onFreeDoubleClick(enlarge)) { content() } else Box(modifier) { content() }
            })
    }
    // The window shows its first picture before Swing builds the menu bar, which takes about as long again.
    val drawn by produceState(false) { repeat(2) { withFrameNanos { } }; value = true }
    if (mac && drawn) AppMenuBar(open.desk, shell)
    key(open) {
        FileDrop(app, open.desk) {
            WindowFrame(open.bench, open.covers, sync, shell, chrome) {
                AccountPage(sync, devices, open.session.device, app.busy, app.message, app.available, shell)
            }
        }
    }
    if (app.signingOut) SignOutDialog(pending, { app.signingOut = false }, app::signOut)
    LaunchedEffect(app.message) { app.message?.let { open.desk.say(it, problem = true) } }
}

@Composable
private fun SignOutDialog(pending: Int, close: () -> Unit, signOut: (remove: Boolean) -> Unit) = Modal("Sign out", close) {
    DialogPanel(
        "Sign out of Google Drive?",
        if (pending > 0) "$pending ${if (pending == 1) "change has" else "changes have"} not reached your account yet. If you remove the copies on this computer, ${if (pending == 1) "it is" else "they are"} lost."
        else "Your notes stay in your account and on your other devices. Choose what happens to the copies on this computer.",
        width = 440.dp,
        buttons = {
            PushButton("Cancel", onClick = close)
            PushButton("Remove copies", emphasis = if (pending > 0) Emphasis.DANGER else Emphasis.NORMAL) { signOut(true) }
            PushButton("Keep copies", emphasis = Emphasis.PRIMARY) { signOut(false) }
        },
    )
}

/** Files dropped anywhere on the window come into the library. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun FileDrop(app: AppState, desk: Desk, content: @Composable () -> Unit) {
    var over by remember { mutableStateOf(false) }
    val target = remember(app) {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) { over = true }
            override fun onExited(event: DragAndDropEvent) { over = false }
            override fun onEnded(event: DragAndDropEvent) { over = false }
            override fun onDrop(event: DragAndDropEvent): Boolean {
                over = false
                val files = runCatching { event.awtTransferable.getTransferData(DataFlavor.javaFileListFlavor) as List<*> }.getOrDefault(emptyList<Any>()).filterIsInstance<File>()
                if (files.isNotEmpty()) app.open(files.map { it.toPath() })
                return files.isNotEmpty()
            }
        }
    }
    val c = LocalColors.current
    Box(Modifier.fillMaxSize().dragAndDropTarget({ event -> runCatching { event.awtTransferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor) }.getOrDefault(false) }, target)) {
        content()
        if (over) Box(Modifier.fillMaxSize().padding(10.dp).border(2.dp, c.accent, RoundedCornerShape(12.dp)).background(c.accent.copy(alpha = 0.10f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.BottomCenter) {
            Text("Drop to bring into ${(desk.place as? Place.Folder)?.let { place -> desk.index.folders.firstOrNull { it.uid == place.uid }?.name } ?: "your notes"}",
                Modifier.padding(bottom = 28.dp).background(c.accent, RoundedCornerShape(8.dp)).padding(horizontal = 14.dp, vertical = 8.dp), style = Type.strong, color = c.onAccent)
        }
    }
}
