package com.example.fucknotes.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.fucknotes.desktop.files.FileDialogs
import com.example.fucknotes.desktop.files.NoteFiles
import com.example.fucknotes.desktop.library.Library
import com.example.fucknotes.desktop.library.Place
import com.example.fucknotes.desktop.ui.AccountPage
import com.example.fucknotes.desktop.ui.Chrome
import com.example.fucknotes.desktop.ui.Covers
import com.example.fucknotes.desktop.ui.Desk
import com.example.fucknotes.desktop.ui.DeskDialog
import com.example.fucknotes.desktop.ui.ExportFormat
import com.example.fucknotes.desktop.ui.SettingsPage
import com.example.fucknotes.desktop.ui.ShellActions
import com.example.fucknotes.desktop.ui.SyncState
import com.example.fucknotes.desktop.ui.Welcome
import com.example.fucknotes.desktop.ui.WindowFrame
import com.example.fucknotes.desktop.ui.Workbench
import com.example.fucknotes.sync.DeviceInfo
import com.example.fucknotes.sync.RemoteStore
import com.example.fucknotes.sync.DISK_FULL
import com.example.fucknotes.sync.SyncStatus
import com.example.fucknotes.sync.offlineLine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.nio.file.Files
import java.nio.file.Path
import kotlin.coroutines.coroutineContext

/** One picture: the size of its window, how the app is set up, and what is done before it is taken. */
private class Shot(
    val name: String, val width: Int = 1280, val height: Int = 820, val dark: Boolean = false, val account: Boolean = true,
    val settings: DesktopSettings.() -> DesktopSettings = { this }, val status: SyncStatus = SyncStatus(SyncStatus.Phase.IDLE), val pending: Int = 0,
    val menu: Boolean = false, val act: suspend Stage.() -> Unit = {},
)

private class Stage(val desk: Desk, val scene: ImageComposeScene, val settle: suspend () -> Unit) {
    @OptIn(ExperimentalComposeUiApi::class)
    suspend fun click(x: Int, y: Int, button: PointerButton = PointerButton.Primary) {
        val at = Offset(x * SCALE, y * SCALE)
        scene.sendPointerEvent(PointerEventType.Move, at)
        scene.sendPointerEvent(PointerEventType.Press, at, button = button)
        scene.sendPointerEvent(PointerEventType.Release, at, button = button)
        settle()
    }
}

private const val SCALE = 1.5f

private val SHOTS = listOf(
    Shot("typed") { desk.open("typed") },
    Shot("typed-dark", dark = true) { desk.open("typed") },
    Shot("checklist", 1000, 700) { desk.open("checklist") },
    Shot("checklist-dark", 1000, 700, dark = true) { desk.open("checklist") },
    Shot("notebook") { desk.open("notebook0"); desk.open("typed", newTab = true); desk.open("notebook1", newTab = true) },
    Shot("notebook-dark", dark = true, settings = { copy(accent = Accent.entries[1]) }) { desk.open("notebook3") },
    Shot("document", 1440, 900) { desk.open("report") },
    Shot("document-dark", 1440, 900, dark = true) { desk.open("report") },
    Shot("pages", 1440, 900, settings = { copy(grid = true, listWidth = 560) }) { desk.open("typed") },
    Shot("pages-dark", 1440, 900, dark = true, settings = { copy(grid = true, listWidth = 560) }) { desk.open("typed") },
    Shot("narrow", 640, 560, menu = true) { desk.open("typed") },
    Shot("list-only", 820, 640) { desk.go(Place.Folder("coast")) },
    Shot("no-panes", 900, 640, settings = { copy(sidebar = false, list = false) }) { desk.open("bread") },
    Shot("nothing-open", 1100, 720),
    Shot("locked", 1100, 720) { desk.open("locked") },
    Shot("trash", 1100, 720) { desk.go(Place.Trash); desk.open("old") },
    Shot("search", 1100, 720) { desk.open("typed"); desk.query = "tide" },
    Shot("no-result", 1100, 720) { desk.query = "zeppelin" },
    Shot("several", 1100, 720) { desk.open("typed"); desk.select("checklist", toggle = true, range = false); desk.select("bread", toggle = true, range = false) },
    Shot("row-menu", 1100, 720) { desk.open("typed"); click(360, 200, PointerButton.Secondary) },
    Shot("row-menu-dark", 1100, 720, dark = true) { desk.open("typed"); click(360, 200, PointerButton.Secondary) },
    Shot("windows-menu", 1100, 720, menu = true) { desk.open("typed"); click(20, 19) },
    Shot("palette") { desk.open("typed"); desk.openPalette() },
    Shot("palette-dark", dark = true) { desk.open("typed"); desk.openPalette() },
    Shot("new-notebook", 1100, 720) { desk.dialog = DeskDialog.NewPaper(canvas = false) },
    Shot("new-notebook-dark", 1100, 720, dark = true) { desk.dialog = DeskDialog.NewPaper(canvas = false) },
    Shot("move", 1100, 720) { desk.open("typed"); desk.dialog = DeskDialog.MoveNotes(setOf("typed")) },
    Shot("tags", 1100, 720) { desk.open("typed"); desk.dialog = DeskDialog.Tags(setOf("typed")) },
    Shot("passcode", 1100, 720) { desk.open("typed"); desk.lock(setOf("typed")) },
    Shot("delete", 1100, 720) { desk.go(Place.Trash); desk.deleteForever(setOf("old")) },
    Shot("settings", 1100, 720) { desk.dialog = DeskDialog.Settings() },
    Shot("settings-dark", 1100, 720, dark = true) { desk.dialog = DeskDialog.Settings() },
    Shot("settings-paper", 1100, 720) { desk.dialog = DeskDialog.Settings(SettingsPage.PAPER) },
    Shot("settings-sync", 1100, 720) { desk.dialog = DeskDialog.Settings(SettingsPage.SYNC) },
    Shot("settings-sync-dark", 1100, 720, dark = true) { desk.dialog = DeskDialog.Settings(SettingsPage.SYNC) },
    Shot("toast", 1100, 720) { desk.open("typed"); desk.trash(setOf("bread")) },
    Shot("reconnect", 1100, 720, status = SyncStatus(SyncStatus.Phase.SIGN_IN), pending = 3) { desk.open("typed") },
    Shot("local", 1100, 720, account = false) { desk.open("typed") },
    Shot("downloading") { arriving(); desk.open("arriving") },
    Shot("downloading-dark", dark = true) { arriving(); desk.open("arriving") },
    Shot("settings-downloading", 1100, 720) { arriving(); desk.dialog = DeskDialog.Settings(SettingsPage.SYNC) },
    Shot("settings-full", 1100, 720, status = SyncStatus(SyncStatus.Phase.IDLE, mediaProblem = DISK_FULL)) { arriving(); desk.dialog = DeskDialog.Settings(SettingsPage.SYNC) },
)

/** A PDF notebook from the account of which one page is here. */
private suspend fun Stage.arriving() {
    val here = desk.library.store.addMedia(coastPicture(595, 842))
    val media = List(12) { com.example.fucknotes.sync.MediaRef(if (it == 1) here else com.example.fucknotes.sync.sha256("page $it"), "png", "IMAGE", pageIndex = it, width = 595f, height = 842f) }
    val note = com.example.fucknotes.sync.NoteDoc("arriving", "Lecture slides", "NOTEBOOK", paperStyle = "PLAIN", colorArgb = -1, pageCount = 12, media = media, updatedAt = System.currentTimeMillis())
    desk.library.store.apply(note, com.example.fucknotes.sync.Base("r1", emptyList(), note.hash()), null)
    settle()
}

/** Renders the whole window off-screen: `screenshots <folder> [name…]`. */
@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>) = runBlocking {
    val output = Files.createDirectories(Path.of(args.first()))
    val wanted = args.drop(1)
    val now = System.currentTimeMillis()
    val home = Files.createTempDirectory("fucknotes-screenshots")
    for (shot in SHOTS.filter { wanted.isEmpty() || it.name in wanted }) coroutineScope {
        val store = FileLocalStore(home.resolve(shot.name))
        fillSampleLibrary(store, now)
        val library = Library(store)
        val settings = SettingsStore(null).apply { update(shot.settings) }
        val scope = CoroutineScope(coroutineContext)
        val desk = Desk(library, settings, scope, "sample")
        val dialogs = FileDialogs { null }
        val files = NoteFiles(library, dialogs, "Alex Morgan", scope)
        val bench = Workbench(desk, ReaderAssets(store), dialogs, files, "Alex Morgan")
        val covers = Covers(null, { files.pictures(it, maxPixels = 640) }, store.blobGeneration) { library.read(it) }
        val device = DeviceInfo("desktop", "MacBook Air", "macos", lastSeenAt = now)
        val devices = listOf(device, DeviceInfo("tablet", "Galaxy Tab S9", "android", lastSeenAt = now), DeviceInfo("office", "Office PC", "windows", lastSeenAt = now - 5 * 3_600_000L))
        val scene = ImageComposeScene((shot.width * SCALE).toInt(), (shot.height * SCALE).toInt(), Density(SCALE), coroutineContext = coroutineContext) {
            val arriving = store.arriving.collectAsState().value.notes.values
            val sync = SyncState(RemoteStore.Account("alex@example.com", "Alex Morgan").takeIf { shot.account }, shot.status.copy(lastSyncAt = now - 60_000), shot.pending, arriving,
                offlineLine(desk.index.notes.count { it.deletedAt == null }, arriving, 1_234_000_000, levelWithAccount = true, "Mac"))
            DesktopTheme(shot.dark, settings.value.accent, reducedMotion = true) {
                WindowFrame(bench, covers, sync, SampleActions, Chrome(if (shot.menu) 0.dp else 70.dp, shot.menu)) {
                    AccountPage(sync, devices, device, busy = false, message = null, available = true, SampleActions)
                }
            }
        }
        var time = 0L
        suspend fun settle() = repeat(10) { scene.render(time).close(); time += 50_000_000; delay(60) }
        settle()
        shot.act(Stage(desk, scene, ::settle))
        settle()
        scene.save(output.resolve("${shot.name}.png"), time)
        scene.close()
        coroutineContext.cancelChildren()
        store.close()
        println(shot.name)
    }
    for (dark in listOf(false, true)) {
        val name = if (dark) "welcome-dark" else "welcome"
        if (wanted.isNotEmpty() && name !in wanted) continue
        val scene = ImageComposeScene((900 * SCALE).toInt(), (640 * SCALE).toInt(), Density(SCALE)) {
            DesktopTheme(dark) { Box(Modifier.fillMaxSize().background(LocalColors.current.shelf)) { Welcome(available = true, busy = false, message = null, {}, {}) } }
        }
        scene.save(output.resolve("$name.png"), 0)
        scene.close()
    }
    home.toFile().deleteRecursively()
    System.exit(0)
}

private fun ImageComposeScene.save(path: Path, time: Long) = render(time).use { image ->
    checkNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { Files.write(path, it.bytes) }
}

private object SampleActions : ShellActions {
    override val canSignIn = true
    override val canSignOut = true
    override val syncs = true
    override fun signIn() = Unit
    override fun signOut() = Unit
    override fun syncNow() = Unit
    override fun importFiles() = Unit
    override fun export(uid: String, format: ExportFormat) = Unit
    override fun print(uid: String) = Unit
    override fun minimize() = Unit
    override fun maximize() = Unit
    override fun quit() = Unit
    override fun key(code: Int, shift: Boolean) = Unit
}
