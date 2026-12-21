package com.example.fucknotes.desktop.ui

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.example.fucknotes.desktop.LibraryIndex
import com.example.fucknotes.desktop.NoteHead
import com.example.fucknotes.desktop.Paper
import com.example.fucknotes.desktop.ReaderZoom
import com.example.fucknotes.desktop.SavedTabs
import com.example.fucknotes.desktop.SettingsStore
import com.example.fucknotes.desktop.library.Library
import com.example.fucknotes.desktop.library.NoteDraft
import com.example.fucknotes.desktop.library.Place
import com.example.fucknotes.desktop.library.SortOrder
import com.example.fucknotes.desktop.library.folderTree
import com.example.fucknotes.desktop.library.search
import com.example.fucknotes.desktop.library.shelf
import com.example.fucknotes.desktop.shownTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One tab. It keeps its [id] when another note is shown in it. */
internal data class Tab(val id: Int, val uid: String)

internal data class Toast(val message: String, val action: String? = null, val undo: (() -> Unit)? = null, val problem: Boolean = false)

internal sealed interface DeskDialog {
    data class NewPaper(val canvas: Boolean) : DeskDialog
    /** [uid] null: a new folder in [parentUid]. */
    data class FolderName(val uid: String?, val parentUid: String?) : DeskDialog
    data class NoteName(val uid: String) : DeskDialog
    data class TagName(val name: String) : DeskDialog
    data class Tags(val uids: Set<String>) : DeskDialog
    data class MoveNotes(val uids: Set<String>) : DeskDialog
    data class Confirm(val title: String, val message: String, val action: String, val danger: Boolean = true, val run: () -> Unit) : DeskDialog
    /** [then] runs with the right passcode given, or a new one made when there was none. */
    data class Passcode(val reason: String, val renew: Boolean = false, val then: () -> Unit) : DeskDialog
    data class Settings(val page: SettingsPage = SettingsPage.GENERAL) : DeskDialog
}

/** What the window asks of the editor in front, whatever kind of note it shows. */
internal interface OpenEditor {
    /** Null: back to the actual size. */
    fun zoom(by: Float?)
    /** The page each heading of a document is on, by its block; empty for other notes. */
    val headingPages: Map<String, Int>
    /** Puts pictures dropped on the window into the note; false when it has no place for them. */
    fun take(pictures: List<java.nio.file.Path>): Boolean
}

internal enum class SettingsPage(val label: String) { GENERAL("General"), PAPER("Paper"), SYNC("Account and sync"), ABOUT("About") }

/** Everything the window is showing and everything that can be done in it, without a line of drawing. */
internal class Desk(val library: Library, val settings: SettingsStore, private val scope: CoroutineScope, private val libraryKey: String) {
    var index by mutableStateOf(library.index.value)
        private set
    var place by mutableStateOf<Place>(Place.All)
        private set
    var query by mutableStateOf("")
    private var hits by mutableStateOf<List<NoteHead>?>(null)
    val searching: Boolean get() = query.isNotBlank()

    /** What the list shows, in order. */
    val shown: List<NoteHead> by derivedStateOf {
        if (searching) hits.orEmpty() else index.shelf(place, settings.value.sort)
    }
    private val byUid: Map<String, NoteHead> by derivedStateOf { index.notes.associateBy { it.uid } }
    fun head(uid: String?): NoteHead? = uid?.let { byUid[it] }

    /** The chosen notes. One of them, usually, is open. */
    var selection by mutableStateOf(emptySet<String>())
        private set
    private var anchor: String? = null

    val tabs = mutableStateListOf<Tab>()
    private var nextTab = 0
    var active by mutableIntStateOf(0)
        private set
    val current: Tab? get() = tabs.getOrNull(active)
    val currentNote: NoteHead? get() = head(current?.uid)

    var dialog by mutableStateOf<DeskDialog?>(null)
    var palette by mutableStateOf(false)
    var paletteNewTab = false
        private set
    /** The editor of the tab in front, once it is there. */
    var editor by mutableStateOf<OpenEditor?>(null)
    var toast by mutableStateOf<Toast?>(null)
        private set
    private var toastJob: Job? = null
    /** What a long import or export is doing, or null. */
    var busy by mutableStateOf<String?>(null)
        private set
    /** Counts requests to put the caret into the search field. */
    var searchRequests by mutableIntStateOf(0)
        private set
    /** Locked notes opened with the passcode since the app was last left alone. */
    val unlocked = mutableStateMapOf<String, Unit>()

    init {
        scope.launch { library.index.collect(::take) }
        scope.launch {
            snapshotFlow { query.trim() to (place == Place.Trash) }.collectLatest { (text, inTrash) ->
                if (text.isEmpty()) { hits = null; return@collectLatest }
                delay(60)
                snapshotFlow { index }.collectLatest { index ->
                    suspend fun look() = withContext(Dispatchers.Default) { index.search(text, inTrash) { library.store.words.contains(it.uid, text) } }
                    // Titles at once; words as soon as they are in memory.
                    hits = look()
                    withContext(Dispatchers.IO) { library.store.words.prepare(index.notes) }
                    hits = look()
                }
            }
        }
        val saved = settings.value.tabs[libraryKey]
        saved?.notes.orEmpty().filter { byUid[it]?.deletedAt == null && it in byUid }.forEach { tabs += Tab(nextTab++, it) }
        active = (saved?.active ?: 0).coerceIn(0, (tabs.size - 1).coerceAtLeast(0))
        selection = setOfNotNull(current?.uid)
    }

    private fun take(next: LibraryIndex) {
        index = next
        val known = next.notes.mapTo(HashSet()) { it.uid }
        if (tabs.any { it.uid !in known }) {
            val open = current?.id
            tabs.removeAll { it.uid !in known }
            active = tabs.indexOfFirst { it.id == open }.takeIf { it >= 0 } ?: active.coerceIn(0, (tabs.size - 1).coerceAtLeast(0))
            saveTabs()
        }
        if (selection.any { it !in known }) selection = selection.filterTo(LinkedHashSet()) { it in known }
        (place as? Place.Folder)?.let { folder -> if (next.folders.none { it.uid == folder.uid }) go(Place.All) }
        (place as? Place.Tag)?.let { tag -> if (next.notes.none { n -> n.deletedAt == null && n.tags.any { it.equals(tag.name, true) } }) go(Place.All) }
    }

    // ---- getting around --------------------------------------------------------------------------

    fun go(to: Place) {
        place = to
        query = ""
        selection = setOfNotNull(current?.uid)
    }

    private var searchWaits = false
    fun focusSearch() {
        if (!settings.value.list) settings.update { copy(list = true) }
        searchWaits = true
        searchRequests++
    }
    /** For a search field that appears because it was asked for. */
    fun takeSearchRequest(): Boolean = searchWaits.also { searchWaits = false }

    fun openPalette(newTab: Boolean = false) { paletteNewTab = newTab; palette = true }

    /** Shows a note in the current tab, or in the tab that has it already. */
    fun open(uid: String, newTab: Boolean = false) {
        selection = setOf(uid)
        anchor = uid
        val there = tabs.indexOfFirst { it.uid == uid }
        when {
            there >= 0 -> active = there
            newTab || tabs.isEmpty() -> {
                val at = if (tabs.isEmpty()) 0 else active + 1
                tabs.add(at, Tab(nextTab++, uid))
                active = at
            }
            else -> tabs[active] = tabs[active].copy(uid = uid)
        }
        saveTabs()
    }

    fun activate(at: Int) {
        if (at !in tabs.indices) return
        active = at
        selection = setOf(tabs[at].uid)
        anchor = tabs[at].uid
        saveTabs()
    }

    fun nextTab(by: Int) { if (tabs.isNotEmpty()) activate((active + by).mod(tabs.size)) }

    fun closeTab(at: Int = active) {
        if (at !in tabs.indices) return
        val open = current?.id
        unlocked.remove(tabs.removeAt(at).uid)
        active = tabs.indexOfFirst { it.id == open }.takeIf { it >= 0 } ?: at.coerceIn(0, (tabs.size - 1).coerceAtLeast(0))
        selection = setOfNotNull(current?.uid)
        saveTabs()
    }

    fun closeOtherTabs(at: Int) {
        val keep = tabs.getOrNull(at) ?: return
        tabs.removeAll { it.id != keep.id }
        activate(0)
    }

    fun moveTab(from: Int, to: Int) {
        if (from !in tabs.indices || to !in tabs.indices || from == to) return
        val open = current?.id
        tabs.add(to, tabs.removeAt(from))
        active = tabs.indexOfFirst { it.id == open }
        saveTabs()
    }

    private fun saveTabs() = settings.update { copy(tabs = tabs + (libraryKey to SavedTabs(this@Desk.tabs.map { it.uid }, active))) }

    /** Adds or takes away one note, or everything from the last one clicked. */
    fun select(uid: String, toggle: Boolean, range: Boolean) {
        val list = shown.map { it.uid }
        val from = list.indexOf(anchor)
        when {
            range && from >= 0 -> { val to = list.indexOf(uid); selection = list.subList(minOf(from, to), maxOf(from, to) + 1).toSet() }
            toggle -> { selection = if (uid in selection) selection - uid else selection + uid; anchor = uid }
            else -> open(uid)
        }
    }

    /** Marks one note without opening it, for its context menu. */
    fun choose(uid: String) { selection = setOf(uid); anchor = uid }

    fun selectAll() { selection = shown.mapTo(LinkedHashSet()) { it.uid } }

    /** The next note down or up the list. With [extend] the selection grows instead. */
    fun step(by: Int, extend: Boolean = false): String? {
        val list = shown
        if (list.isEmpty()) return null
        val from = list.indexOfLast { it.uid == (if (extend) selection.lastOrNull() else current?.uid) }
        val next = list[(if (from < 0) 0 else from + by).coerceIn(0, list.lastIndex)].uid
        if (extend) selection = selection + next else open(next)
        return next
    }

    /** What an action from the menu bar or a key acts on. */
    val chosen: Set<String> get() = selection.ifEmpty { setOfNotNull(current?.uid) }

    val zooms = HashMap<Int, ReaderZoom>()
    fun zoom(tab: Tab): ReaderZoom = zooms.getOrPut(tab.id) { ReaderZoom() }

    /** An editor is done with a note. What it wrote last is saved even though the editor is gone. */
    fun release(uid: String) { act { library.close(uid) } }

    // ---- making things ---------------------------------------------------------------------------

    private val folderHere: String? get() = (place as? Place.Folder)?.uid
    private val tagsHere: List<String> get() = listOfNotNull((place as? Place.Tag)?.name)

    fun create(type: String, title: String = "", paper: Paper? = null) = act {
        if (searching || place == Place.Trash || place == Place.Archive) go(Place.All)
        val uid = library.create(
            NoteDraft(type, title, folderHere, paper?.style, paper?.color ?: 0, paper?.lineColor ?: 0, paper?.spacing ?: 0, paper?.format ?: "A4", tags = tagsHere),
        )
        open(uid, newTab = tabs.isNotEmpty() && currentNote?.let { it.uid in unlocked } == true)
    }

    fun created(uid: String) {
        if (searching || head(uid)?.let { it !in shown } == true) go(head(uid)?.folderUid?.let { Place.Folder(it) } ?: Place.All)
        open(uid)
    }

    fun createFolder(name: String, parentUid: String?) = act {
        val uid = library.createFolder(name, parentUid)
        if (uid == null) say("Folders can be ${Library.MAX_FOLDER_DEPTH} levels deep.", problem = true) else go(Place.Folder(uid))
    }

    // ---- changing notes --------------------------------------------------------------------------

    /** Actions that move notes out of sight can be taken back for a moment. */
    private fun moved(uids: Set<String>, message: String, action: suspend () -> Unit) {
        val before = uids.mapNotNull(::head)
        if (before.isEmpty()) return
        act {
            action()
            val what = if (before.size == 1) "“${before[0].shownTitle.take(40)}”" else "${before.size} notes"
            say("$what $message", "Undo") { act { library.restorePlaces(before) } }
        }
    }

    /** After an action takes the open note off the list, the one below it is the next to look at. */
    private fun leaving(uids: Set<String>) {
        val list = shown
        val at = list.indexOfFirst { it.uid in uids }
        val next = list.drop(at + 1).firstOrNull { it.uid !in uids } ?: list.take(at.coerceAtLeast(0)).lastOrNull { it.uid !in uids }
        val wasOpen = current?.uid in uids
        for (uid in uids) tabs.indexOfFirst { it.uid == uid }.takeIf { it >= 0 && tabs.size > 1 }?.let { closeTab(it) }
        if (wasOpen && current?.uid in uids) if (next != null) open(next.uid) else closeTab()
        selection = setOfNotNull(current?.uid)
    }

    fun trash(uids: Set<String> = chosen) {
        val live = uids.filterTo(LinkedHashSet()) { head(it)?.deletedAt == null }
        if (live.isEmpty()) return deleteForever(uids)
        moved(live, "moved to Trash") { leaving(live); library.trash(live) }
    }

    fun restore(uids: Set<String> = chosen) = moved(uids, "restored") { library.restore(uids) }

    fun archive(uids: Set<String>, archived: Boolean) = moved(uids, if (archived) "archived" else "taken out of the archive") {
        if (place != Place.All || archived) leaving(uids)
        library.setArchived(uids, archived)
    }

    fun move(uids: Set<String>, folderUid: String?) {
        val going = uids.filterTo(LinkedHashSet()) { head(it)?.folderUid != folderUid }
        val name = index.folders.firstOrNull { it.uid == folderUid }?.name
        moved(going, if (name == null) "taken out of its folder".takeIf { going.size == 1 } ?: "taken out of their folders" else "moved to $name") {
            library.move(going, folderUid)
        }
    }

    fun deleteForever(uids: Set<String> = chosen) {
        val gone = uids.mapNotNull(::head)
        if (gone.isEmpty()) return
        val what = if (gone.size == 1) "“${gone[0].shownTitle.take(60)}”" else "${gone.size} notes"
        dialog = DeskDialog.Confirm("Delete $what for good?", "This removes it from every device and cannot be undone.", "Delete") {
            act { leaving(uids); library.deleteForever(uids) }
        }
    }

    fun emptyTrash() {
        val count = index.notes.count { it.deletedAt != null }
        if (count == 0) return
        dialog = DeskDialog.Confirm("Empty the Trash?", "${if (count == 1) "One note" else "$count notes"} will be removed from every device. This cannot be undone.", "Empty Trash") {
            act { library.emptyTrash() }
        }
    }

    fun pin(uids: Set<String>, pinned: Boolean) = act { library.setPinned(uids, pinned) }
    fun color(uids: Set<String>, argb: Int) = act { library.setColor(uids, argb) }
    fun rename(uid: String, title: String) = act { library.rename(uid, title) }
    fun duplicate(uids: Set<String> = chosen) = act { uids.mapNotNull { library.duplicate(it) }.lastOrNull()?.let(::created) }
    fun darkPage(uid: String, dark: Boolean?) = act {
        library.change(listOf(uid)) { it.copy(appearance = when (dark) { null -> "FOLLOW"; true -> "DARK"; false -> "LIGHT" }) }
    }

    fun lock(uids: Set<String>) {
        val run = {
            settings.update { copy(lockedHere = lockedHere + uids) }
            act { library.setLocked(uids, true); uids.forEach(unlocked::remove) }
            Unit
        }
        if (settings.value.passcode.isEmpty()) dialog = DeskDialog.Passcode("Choose a passcode for locked notes on this computer.", then = run) else run()
    }

    /**
     * Only a note locked here opens with this computer's passcode. A note locked on a tablet is behind
     * that tablet's lock, and whoever sits here could otherwise pick a passcode and read it.
     */
    fun canUnlock(note: NoteHead) = note.locked && note.uid in settings.value.lockedHere && settings.value.passcode.isNotEmpty()

    fun unlock(uid: String) { dialog = DeskDialog.Passcode("Enter the passcode to open this note.") { unlocked[uid] = Unit } }

    fun removeLock(uids: Set<String>) {
        dialog = DeskDialog.Passcode("Enter the passcode to take the lock off.") {
            settings.update { copy(lockedHere = lockedHere - uids) }
            act { library.setLocked(uids, false) }
        }
    }

    fun canRead(note: NoteHead) = !note.locked || note.uid in unlocked

    /** Closes what the passcode opened, after the computer was left alone. */
    fun lockAgain() = unlocked.clear()

    /** Puts [uid] before [before] in the list, which thereby becomes the manual order. */
    fun reorder(uid: String, before: String?) = act {
        val manual = settings.value.sort == SortOrder.MANUAL
        library.reorder(uid, before, shown, manual)
        if (!manual) settings.update { copy(sort = SortOrder.MANUAL) }
    }

    // ---- folders and tags ------------------------------------------------------------------------

    fun deleteFolder(uid: String) {
        val folder = index.folders.firstOrNull { it.uid == uid } ?: return
        val inside = folderTree(index.folders, uid)
        val notes = index.notes.count { it.folderUid in inside && it.deletedAt == null }
        val message = buildString {
            append(if (inside.size > 1) "The ${if (inside.size == 2) "folder" else "${inside.size - 1} folders"} in it will go too. " else "")
            append(if (notes == 0) "It has no notes in it." else "${if (notes == 1) "Its note stays" else "Its $notes notes stay"} in your library, in no folder.")
        }
        dialog = DeskDialog.Confirm("Delete “${folder.name}”?", message, "Delete folder") { act { library.deleteFolder(uid) } }
    }

    fun toggleFolder(uid: String) = settings.update {
        copy(collapsedFolders = if (uid in collapsedFolders) collapsedFolders - uid else collapsedFolders + uid)
    }

    fun deleteTag(name: String) {
        dialog = DeskDialog.Confirm("Delete the tag “$name”?", "The notes that carry it stay as they are.", "Delete tag") { act { library.deleteTag(name) } }
    }

    // ---- saying and doing ------------------------------------------------------------------------

    fun say(message: String, action: String? = null, problem: Boolean = false, undo: (() -> Unit)? = null) {
        toast = Toast(message, action, undo, problem)
        toastJob?.cancel()
        toastJob = scope.launch { delay(if (problem || action != null) 7_000 else 3_500); toast = null }
    }

    fun dismissToast() { toastJob?.cancel(); toast = null }

    /** Runs something that touches the disk, and says so when that fails. */
    fun act(work: suspend () -> Unit): Job = scope.launch {
        try {
            work()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            say(error.message?.takeIf { it.isNotBlank() } ?: "That did not work.", problem = true)
        }
    }

    /** The same for work long enough to be told about while it runs. */
    fun work(message: String, work: suspend (progress: (String) -> Unit) -> Unit): Job = act {
        busy = message
        try { work { busy = it } } finally { busy = null }
    }
}
