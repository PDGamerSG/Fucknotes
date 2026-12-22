package com.example.fucknotes.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.fucknotes.desktop.Glyph
import com.example.fucknotes.desktop.GlyphIcon
import com.example.fucknotes.desktop.LocalColors
import com.example.fucknotes.desktop.Type
import com.example.fucknotes.desktop.library.Library
import com.example.fucknotes.desktop.library.Place
import com.example.fucknotes.desktop.library.folderDepth
import com.example.fucknotes.desktop.library.folderRows
import com.example.fucknotes.sync.Arrival
import com.example.fucknotes.sync.RemoteStore
import com.example.fucknotes.sync.SyncStatus

/** What the foot of the sidebar tells about the account. */
internal data class SyncState(
    val account: RemoteStore.Account? = null,
    val status: SyncStatus = SyncStatus(),
    /** Changes not in the account yet. */
    val pending: Int = 0,
    /** Notes that wait for pictures or recordings. */
    val arriving: Collection<Arrival> = emptyList(),
    /** What can be read without internet, in a sentence. */
    val offline: String = "",
)

@Composable
internal fun Sidebar(desk: Desk, drag: NoteDrag, sync: SyncState, shell: ShellActions, modifier: Modifier = Modifier) {
    val c = LocalColors.current
    val index = desk.index
    val live = remember(index) { index.notes.filter { it.deletedAt == null } }
    val folders = remember(index.folders, desk.settings.value.collapsedFolders) { folderRows(index.folders, desk.settings.value.collapsedFolders) }
    val inFolder = remember(live) { live.filterNot { it.archived }.groupingBy { it.folderUid }.eachCount() }
    val tags = remember(live) {
        live.flatMap { it.tags }.groupBy { it.lowercase() }.values.map { it.first() to it.size }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.first })
    }
    Column(modifier.fillMaxHeight().background(c.rail)) {
        NewButton(desk, Modifier.padding(horizontal = 10.dp).padding(top = 4.dp, bottom = 10.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Nav(desk, drag, Place.All, "All notes", Glyph.LIBRARY, count = live.count { !it.archived }, onNotes = { desk.move(it, null) }, accepts = { false })
            if (index.folders.isNotEmpty() && live.any { !it.archived && index.folders.none { f -> f.uid == it.folderUid } }) {
                Nav(desk, drag, Place.Unfiled, "Not in a folder", Glyph.INBOX, count = live.count { !it.archived && index.folders.none { f -> f.uid == it.folderUid } }, onNotes = { desk.move(it, null) })
            }
            Section("Folders", "New folder") { desk.dialog = DeskDialog.FolderName(null, null) }
            if (folders.isEmpty()) Text("Folders you make appear here.", Modifier.padding(start = 9.dp, bottom = 4.dp), style = Type.small, color = c.faint)
            for ((folder, depth, nested) in folders) {
                val collapsed = folder.uid in desk.settings.value.collapsedFolders
                Nav(
                    desk, drag, Place.Folder(folder.uid), folder.name.ifBlank { "Untitled folder" }, if (nested && !collapsed) Glyph.FOLDER_OPEN else Glyph.FOLDER,
                    depth, inFolder[folder.uid] ?: 0, tint = folder.colorArgb.takeIf { it != 0 }?.let(::Color),
                    toggle = if (nested) ({ desk.toggleFolder(folder.uid) }) else null, collapsed = collapsed,
                    load = { NoteDrag.Load(folder = folder.uid, label = folder.name) },
                    accepts = { load -> load.folder == null || desk.library.canMoveFolder(load.folder, folder.uid) },
                    onNotes = { desk.move(it, folder.uid) }, onFolder = { uid -> desk.act { desk.library.moveFolder(uid, folder.uid) } },
                ) {
                    listOf(
                        MenuItem.Action("New note here", Glyph.COMPOSE) { desk.go(Place.Folder(folder.uid)); desk.create("DOCUMENT") },
                        MenuItem.Action("New folder inside…", Glyph.FOLDER_PLUS, enabled = folderDepth(index.folders, folder.uid) < Library.MAX_FOLDER_DEPTH) {
                            desk.dialog = DeskDialog.FolderName(null, folder.uid)
                        },
                        MenuItem.Action("Rename…", Glyph.RENAME) { desk.dialog = DeskDialog.FolderName(folder.uid, folder.parentUid) },
                        MenuItem.Swatches(FOLDER_COLORS.map { (argb, name) -> Triple(argb, name, folder.colorArgb == argb) }) { argb ->
                            desk.act { desk.library.changeFolder(folder.uid) { it.copy(colorArgb = argb) } }
                        },
                        MenuItem.Action("Move to the top level", Glyph.MOVE, enabled = folder.parentUid != null) { desk.act { desk.library.moveFolder(folder.uid, null) } },
                        MenuItem.Line,
                        MenuItem.Action("Delete folder…", Glyph.TRASH, danger = true) { desk.deleteFolder(folder.uid) },
                    )
                }
            }
            if (tags.isNotEmpty()) {
                Section("Tags")
                for ((tag, count) in tags) Nav(
                    desk, drag, Place.Tag(tag), tag, Glyph.TAG, count = count, active = (desk.place as? Place.Tag)?.name.equals(tag, true),
                    onNotes = { uids -> desk.act { desk.library.addTag(uids, tag); desk.say("Tagged with $tag") } },
                ) {
                    listOf(
                        MenuItem.Action("Rename…", Glyph.RENAME) { desk.dialog = DeskDialog.TagName(tag) },
                        MenuItem.Action("Delete tag…", Glyph.TRASH, danger = true) { desk.deleteTag(tag) },
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Nav(desk, drag, Place.Archive, "Archive", Glyph.ARCHIVE, count = live.count { it.archived }, onNotes = { desk.archive(it, true) })
            Nav(desk, drag, Place.Trash, "Trash", Glyph.TRASH, count = index.notes.size - live.size, onNotes = { desk.trash(it) }) {
                listOf(MenuItem.Action("Empty Trash…", Glyph.TRASH, enabled = index.notes.size > live.size, danger = true) { desk.emptyTrash() })
            }
            Spacer(Modifier.height(10.dp))
        }
        Divider()
        AccountFoot(desk, sync, shell)
    }
}

@Composable
private fun NewButton(desk: Desk, modifier: Modifier) {
    val c = LocalColors.current
    var open by remember { mutableStateOf(false) }
    Row(modifier.fillMaxWidth().height(32.dp).background(c.chrome, ControlShape).border(1.dp, c.line, ControlShape), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).fillMaxHeight().pressable(label = "New document") { desk.create("DOCUMENT") }.padding(start = 9.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GlyphIcon(Glyph.COMPOSE, c.accent, size = 16.dp)
            Text("New document", style = Type.medium, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.size(1.dp, 16.dp).background(c.line))
        Box {
            Box(Modifier.size(30.dp).pressable(selected = open, label = "Other kinds of note") { open = true }.semantics { contentDescription = "New note of another kind" }, contentAlignment = Alignment.Center) {
                GlyphIcon(Glyph.DOWN, c.muted, size = 14.dp)
            }
            Menu(open, { open = false }, newNoteEntries(desk).asMenu())
        }
    }
}

@Composable
private fun Section(title: String, addLabel: String = "", add: (() -> Unit)? = null) {
    val c = LocalColors.current
    Row(Modifier.fillMaxWidth().padding(top = 12.dp).height(26.dp).padding(start = 9.dp, end = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = Type.label, color = c.faint)
        if (add != null) IconButton(Glyph.PLUS, addLabel, size = 22.dp, icon = 14.dp, onClick = add)
    }
}

@Composable
private fun Nav(
    desk: Desk, drag: NoteDrag, place: Place, title: String, glyph: Glyph, depth: Int = 0, count: Int = 0,
    active: Boolean = desk.place == place, tint: Color? = null, toggle: (() -> Unit)? = null, collapsed: Boolean = false,
    load: (() -> NoteDrag.Load)? = null, accepts: (NoteDrag.Load) -> Boolean = { it.folder == null },
    onNotes: (Set<String>) -> Unit, onFolder: (String) -> Unit = {}, menu: (() -> List<MenuItem>)? = null,
) {
    val c = LocalColors.current
    val on = active && !desk.searching
    var menuAt by remember { mutableStateOf<Offset?>(null) }
    val take by rememberUpdatedState(accepts)
    val dropNotes by rememberUpdatedState(onNotes)
    val dropFolder by rememberUpdatedState(onFolder)
    val target = remember { NoteDrag.Target({ take(it) }, { what, _, _ -> if (what.folder != null) dropFolder(what.folder) else dropNotes(what.notes) }) }
    DisposableEffect(place) { drag.register(place, target); onDispose { drag.unregister(place) } }
    val aimed = drag.over == place
    Box(Modifier.dropTarget(target).then(if (load != null) Modifier.draggedAs(drag, place, load) else Modifier)) {
        Row(
            Modifier.fillMaxWidth().height(29.dp).pressable(selected = on, role = Role.Tab) { desk.go(place) }
                .then(if (aimed) Modifier.border(2.dp, c.accent, ControlShape) else Modifier)
                .then(if (menu != null) Modifier.onSecondaryClick(place) { menuAt = it } else Modifier)
                .padding(start = (8 + depth * 13).dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GlyphIcon(glyph, tint ?: if (on) c.accent else c.muted, size = 16.dp)
            Text(title, Modifier.weight(1f), style = if (on) Type.strong else Type.body, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (count > 0) Text("$count", style = Type.label, color = c.faint)
            if (toggle != null) Box(
                Modifier.size(18.dp).pressable(label = if (collapsed) "Expand" else "Collapse", onClick = toggle)
                    .semantics { contentDescription = if (collapsed) "Expand folder" else "Collapse folder" },
                contentAlignment = Alignment.Center,
            ) { GlyphIcon(if (collapsed) Glyph.RIGHT else Glyph.DOWN, c.faint, size = 12.dp) }
        }
        if (menu != null) Menu(menuAt != null, { menuAt = null }, menu(), at = menuAt ?: Offset.Zero)
    }
}

private val FOLDER_COLORS = listOf(
    0 to "No colour", 0xFF6C5CE7.toInt() to "Violet", 0xFF3E7CB1.toInt() to "Blue", 0xFF3E8E5A.toInt() to "Green",
    0xFFD98E32.toInt() to "Amber", 0xFFD0556A.toInt() to "Red",
)

/** Quiet while all is well; a colour and a sentence when it is not. */
@Composable
private fun AccountFoot(desk: Desk, sync: SyncState, shell: ShellActions) {
    val c = LocalColors.current
    val line = syncLine(sync)
    Row(
        Modifier.fillMaxWidth().padding(8.dp).pressable(label = "Account and sync") {
            if (line.reconnect) shell.signIn() else desk.dialog = DeskDialog.Settings(SettingsPage.SYNC)
        }.padding(horizontal = 9.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        GlyphIcon(line.glyph, when (line.tone) { Tone.QUIET -> c.muted; Tone.BUSY -> c.accent; Tone.WARN -> c.warn; Tone.BAD -> c.danger }, size = 17.dp)
        Column(Modifier.weight(1f)) {
            Text(line.title, style = Type.medium, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(line.detail, style = Type.label, color = when (line.tone) { Tone.WARN -> c.warn; Tone.BAD -> c.danger; else -> c.faint }, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (line.tone == Tone.WARN || line.tone == Tone.BAD) Spacer(Modifier.size(7.dp).background(if (line.tone == Tone.BAD) c.danger else c.warn, CircleShape))
    }
}

internal enum class Tone { QUIET, BUSY, WARN, BAD }
internal class SyncLine(val title: String, val detail: String, val glyph: Glyph, val tone: Tone, val reconnect: Boolean = false)

internal fun syncLine(sync: SyncState): SyncLine {
    val account = sync.account ?: return SyncLine("On this computer only", "Sign in to have your notes everywhere", Glyph.CLOUD_OFF, Tone.QUIET)
    val name = account.name.ifBlank { account.email.ifBlank { "Google Drive" } }
    val waiting = if (sync.pending == 1) "1 change" else "${sync.pending} changes"
    val status = sync.status
    return when (status.phase) {
        SyncStatus.Phase.SYNCING -> SyncLine(name, if (status.total > 0) "Syncing ${status.done} of ${status.total}" else "Syncing…", Glyph.SYNC, Tone.BUSY)
        SyncStatus.Phase.OFFLINE -> SyncLine(name, if (sync.pending > 0) "Offline. $waiting will sync later" else "Offline. You can keep working", Glyph.CLOUD_OFF, Tone.WARN)
        SyncStatus.Phase.SIGN_IN -> SyncLine("Sign in again", "Sync has stopped until you do", Glyph.ALERT, Tone.BAD, reconnect = true)
        SyncStatus.Phase.ERROR -> SyncLine(name, status.message.ifBlank { "Sync did not work. It will try again" }, Glyph.ALERT, Tone.BAD)
        SyncStatus.Phase.IDLE -> when {
            status.mediaProblem.isNotEmpty() -> SyncLine(name, "No room left on this computer", Glyph.ALERT, Tone.BAD)
            sync.pending > 0 -> SyncLine(name, "$waiting to sync", Glyph.CLOUD, Tone.QUIET)
            status.lastSyncAt > 0 && sync.arriving.isNotEmpty() ->
                SyncLine(name, "Downloading ${sync.arriving.sumOf { it.here }} of ${sync.arriving.sumOf { it.total }}", Glyph.SYNC, Tone.BUSY)
            status.lastSyncAt > 0 -> SyncLine(name, "Synced ${since(status.lastSyncAt)}", Glyph.CLOUD_CHECK, Tone.QUIET)
            else -> SyncLine(name, "Waiting to sync", Glyph.CLOUD, Tone.QUIET)
        }
    }
}
