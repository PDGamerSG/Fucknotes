package com.example.fucknotes.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.fucknotes.sync.DeviceInfo
import com.example.fucknotes.sync.FolderDoc
import com.example.fucknotes.sync.NoteDoc
import com.example.fucknotes.sync.RemoteStore
import com.example.fucknotes.sync.SyncStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private sealed interface Shelf {
    data object All : Shelf
    data object Archive : Shelf
    data object Trash : Shelf
    data class Folder(val uid: String) : Shelf
}

@Composable
internal fun LibraryWindow(
    index: LibraryIndex,
    assets: ReaderAssets,
    account: RemoteStore.Account,
    status: SyncStatus,
    devices: List<DeviceInfo>,
    device: DeviceInfo,
    initialNote: String? = null,
    onSignOut: (() -> Unit)? = null,
    onReconnect: (() -> Unit)? = null,
) {
    val c = LocalColors.current
    var shelf by remember { mutableStateOf<Shelf>(Shelf.All) }
    var selected by remember { mutableStateOf(initialNote) }
    val search = rememberTextFieldState()
    val searchFocus = remember { FocusRequester() }
    val listFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val query = search.text.toString().trim()
    val notes = remember(index.notes, shelf, query) {
        index.notes.filter { note ->
            val visible = if (query.isNotEmpty()) (note.deletedAt != null) == (shelf == Shelf.Trash) else when (val place = shelf) {
                Shelf.All -> note.deletedAt == null && !note.archived
                Shelf.Archive -> note.deletedAt == null && note.archived
                Shelf.Trash -> note.deletedAt != null
                is Shelf.Folder -> note.deletedAt == null && !note.archived && note.folderUid == place.uid
            }
            visible && note.matches(query)
        }.sortedWith(compareByDescending<NoteDoc> { it.pinned }.thenByDescending { it.updatedAt }.thenBy { it.uid })
    }
    val open = notes.firstOrNull { it.uid == selected } ?: notes.firstOrNull()
    val zoom = remember(open?.uid) { ReaderZoom() }
    val title = if (query.isNotEmpty()) "Search results" else when (val place = shelf) {
        Shelf.All -> "All notes"
        Shelf.Archive -> "Archive"
        Shelf.Trash -> "Trash"
        is Shelf.Folder -> index.folders.firstOrNull { it.uid == place.uid }?.name ?: "Folder"
    }
    LaunchedEffect(index.folders, shelf) {
        if (shelf is Shelf.Folder && index.folders.none { it.uid == (shelf as Shelf.Folder).uid }) shelf = Shelf.All
    }
    LaunchedEffect(open?.uid) { selected = open?.uid }
    LaunchedEffect(shelf, query) { listState.requestScrollToItem(0) }

    fun step(delta: Int): Boolean {
        if (notes.isEmpty()) return false
        val current = notes.indexOfFirst { it.uid == open?.uid }
        val next = (current + delta).coerceIn(0, notes.lastIndex)
        selected = notes[next].uid
        scope.launch {
            if (listState.layoutInfo.visibleItemsInfo.none { it.index == next }) listState.scrollToItem(next)
        }
        return true
    }

    Row(Modifier.fillMaxSize().onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown || !(event.isCtrlPressed || event.isMetaPressed)) return@onPreviewKeyEvent false
        when (event.key) {
            Key.F -> { searchFocus.requestFocus(); true }
            Key.Equals, Key.NumPadAdd -> { if (open?.locked == false) zoom.change(1.2f); true }
            Key.Minus, Key.NumPadSubtract -> { if (open?.locked == false) zoom.change(1f / 1.2f); true }
            Key.Zero, Key.NumPad0 -> { zoom.reset(); true }
            else -> false
        }
    }) {
        Sidebar(shelf, index.folders, account, status, devices, device, Modifier.width(208.dp), onSignOut, onReconnect) {
            shelf = it
            search.setTextAndPlaceCursorAtEnd("")
            selected = null
        }
        Spacer(Modifier.fillMaxHeight().width(1.dp).background(c.line))
        Column(Modifier.fillMaxHeight().width(300.dp).background(c.shelf)) {
            Column(Modifier.padding(horizontal = 18.dp).padding(top = 17.dp, bottom = 15.dp),
                verticalArrangement = Arrangement.spacedBy(13.dp)) {
                SearchBox(search, searchFocus) {
                    if (notes.isNotEmpty()) {
                        listFocus.requestFocus()
                        selected = open?.uid
                        true
                    } else false
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), color = c.text, style = MaterialTheme.typography.headlineSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${notes.size} ${if (notes.size == 1) "note" else "notes"}", color = c.muted,
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            if (notes.isEmpty()) {
                val (heading, hint) = when {
                    query.isNotEmpty() -> "No matching notes" to "Try a different title or word."
                    shelf == Shelf.Trash -> "Trash is empty" to "Notes you move to Trash on your phone or tablet appear here."
                    shelf == Shelf.Archive -> "Archive is empty" to "Notes you archive on your phone or tablet appear here."
                    else -> "No notes here yet" to "Create a note on your phone or tablet and let it sync."
                }
                ReadingEmpty(heading, hint, Glyph.NOTE, Modifier.fillMaxSize())
            } else {
                Box(Modifier.fillMaxSize().focusRequester(listFocus)
                    .onPreviewKeyEvent {
                        it.type == KeyEventType.KeyDown && when (it.key) {
                            Key.DirectionDown -> step(1)
                            Key.DirectionUp -> step(-1)
                            else -> false
                        }
                    }.focusable()) {
                    LazyColumn(state = listState, contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(notes, key = { it.uid }) { note ->
                            NoteTile(note, note.uid == open?.uid, assets) {
                                selected = note.uid
                                listFocus.requestFocus()
                            }
                        }
                    }
                    VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
                }
            }
        }
        Spacer(Modifier.fillMaxHeight().width(1.dp).background(c.line))
        NoteReader(open, assets, zoom, Modifier.weight(1f))
    }
}

private fun NoteDoc.matches(query: String) = query.isEmpty() || title.contains(query, ignoreCase = true) ||
    (!locked && (body.contains(query, ignoreCase = true) ||
        (type == "CHECKLIST" && checklist().any { it.text.contains(query, ignoreCase = true) })))

@Composable
private fun SearchBox(state: TextFieldState, focus: FocusRequester, down: () -> Boolean) {
    val c = LocalColors.current
    var focused by remember { mutableStateOf(false) }
    BasicTextField(state, Modifier.fillMaxWidth().height(36.dp).focusRequester(focus).onFocusChanged {
        focused = it.isFocused
    }.onPreviewKeyEvent {
        it.type == KeyEventType.KeyDown && when (it.key) {
            Key.DirectionDown -> down()
            Key.Escape -> { state.setTextAndPlaceCursorAtEnd(""); true }
            else -> false
        }
    }, lineLimits = TextFieldLineLimits.SingleLine, textStyle = MaterialTheme.typography.bodyMedium.copy(color = c.text),
        cursorBrush = SolidColor(c.accent), decorator = { field ->
            Row(Modifier.fillMaxSize().background(c.chrome, RoundedCornerShape(9.dp))
                .border(1.dp, if (focused) c.accent else c.line, RoundedCornerShape(9.dp)).padding(horizontal = 9.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                GlyphIcon(Glyph.SEARCH, c.muted)
                Box(Modifier.weight(1f)) {
                    if (state.text.isEmpty()) Text("Search notes", style = MaterialTheme.typography.bodySmall, color = c.muted)
                    field()
                }
                if (state.text.isEmpty()) {
                    Text(if (platform == "macos") "⌘F" else "Ctrl+F", style = MaterialTheme.typography.labelSmall, color = c.muted)
                } else {
                    Text("×", Modifier.clickable(role = Role.Button, onClickLabel = "Clear search") { state.setTextAndPlaceCursorAtEnd("") }
                        .padding(horizontal = 4.dp), color = c.muted)
                }
            }
        })
}

@Composable
private fun NoteTile(note: NoteDoc, selected: Boolean, assets: ReaderAssets, onClick: () -> Unit) {
    val c = LocalColors.current
    val shape = RoundedCornerShape(11.dp)
    Row(Modifier.fillMaxWidth().height(80.dp).clip(shape)
        .background(if (selected) c.selected else c.chrome)
        .border(1.dp, if (selected) c.accent.copy(alpha = 0.55f) else c.line, shape)
        .clickable(role = Role.Button, onClick = onClick).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        FirstPagePreview(note, assets, Modifier.width(57.dp).fillMaxHeight())
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(note.firstTitle, style = MaterialTheme.typography.titleMedium, color = c.text,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(note.kindLabel(), style = MaterialTheme.typography.bodySmall, color = c.muted)
            val date = dateLabel(note.updatedAt.takeIf { it > 0 } ?: note.createdAt)
            if (date.isNotEmpty()) Text(date, style = MaterialTheme.typography.bodySmall, color = c.muted)
        }
    }
}

@Composable
private fun FirstPagePreview(note: NoteDoc, assets: ReaderAssets, modifier: Modifier) {
    val c = LocalColors.current
    val dark = !note.locked && note.night(c.dark)
    val paper = if (dark) Color.Black else if (!note.locked && note.colorArgb != 0) Color(note.colorArgb) else Color.White
    val ink = if (dark) Color(0xffD8D8E3) else Color(0xff343441)
    val shape = RoundedCornerShape(4.dp)
    Box(modifier.clip(shape).background(paper).border(1.dp, c.line, shape), contentAlignment = Alignment.Center) {
        when {
            note.locked -> GlyphIcon(Glyph.LOCK, Color(0xff666483))
            note.isInk -> {
                val model = assets.inkPage(note)
                if (model != null) {
                    val refs = remember(model) {
                        model.images.filter { it.rect.top < model.page.height }.map { it.ref }.distinctBy { it.sha256 }
                    }
                    val images = assets.images(refs)
                    Canvas(Modifier.fillMaxSize()) {
                        val scale = minOf(size.width / model.page.width, size.height / model.page.height)
                        val view = Rect(0f, 0f, model.page.width, model.page.height)
                        val x = (size.width - model.page.width * scale) / 2
                        clipRect {
                            withTransform({
                                translate(x, 0f)
                                scale(scale, scale, Offset.Zero)
                            }) { with(model) { paint(view, scale, dark, images) } }
                        }
                    }
                }
            }
            else -> {
                val text = if (note.type == "CHECKLIST") remember(note.checklistJson) {
                    note.checklist().joinToString("\n") { (if (it.checked) "✓  " else "□  ") + it.text }
                } else note.body
                if (text.isNotBlank()) {
                    Text(text, Modifier.fillMaxSize().padding(5.dp), fontSize = 4.7.sp, lineHeight = 6.8.sp,
                        maxLines = 10, color = ink, overflow = TextOverflow.Clip)
                } else GlyphIcon(Glyph.NOTE, ink)
            }
        }
    }
}

@Composable
private fun Sidebar(shelf: Shelf, folders: List<FolderDoc>, account: RemoteStore.Account, status: SyncStatus,
    devices: List<DeviceInfo>, device: DeviceInfo, modifier: Modifier, onSignOut: (() -> Unit)?,
    onReconnect: (() -> Unit)?, select: (Shelf) -> Unit) {
    val c = LocalColors.current
    Column(modifier.fillMaxHeight().background(c.rail).padding(horizontal = 13.dp)) {
        Row(Modifier.height(66.dp).padding(horizontal = 7.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Box(Modifier.size(30.dp).background(c.accent, RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) {
                GlyphIcon(Glyph.NOTE, if (c.dark) Color(0xff16121F) else Color.White)
            }
            Text("Fucknotes", style = MaterialTheme.typography.titleLarge, color = c.text)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            NavRow("All notes", Glyph.LIBRARY, shelf == Shelf.All) { select(Shelf.All) }
            if (folders.isNotEmpty()) {
                Text("Folders", Modifier.padding(start = 11.dp, top = 14.dp, bottom = 4.dp),
                    style = MaterialTheme.typography.labelSmall, color = c.muted)
                FolderTree(folders, shelf, select)
            }
            Spacer(Modifier.height(9.dp))
            NavRow("Archive", Glyph.ARCHIVE, shelf == Shelf.Archive) { select(Shelf.Archive) }
            NavRow("Trash", Glyph.TRASH, shelf == Shelf.Trash) { select(Shelf.Trash) }
        }
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(c.line))
        AccountArea(account, status, devices, device, onSignOut, onReconnect)
    }
}

private data class FolderRow(val folder: FolderDoc, val depth: Int, val hasChildren: Boolean)

@Composable
private fun FolderTree(folders: List<FolderDoc>, shelf: Shelf, select: (Shelf) -> Unit) {
    var collapsed by remember { mutableStateOf(emptySet<String>()) }
    val rows = remember(folders, collapsed) {
        val allIds = folders.mapTo(HashSet()) { it.uid }
        val children = folders.sortedBy { it.name.lowercase() }.groupBy { it.parentUid?.takeIf(allIds::contains) }
        val visited = HashSet<String>()
        buildList {
            fun visit(folder: FolderDoc, depth: Int, hidden: Boolean) {
                if (!visited.add(folder.uid)) return
                val nested = children[folder.uid].orEmpty()
                if (!hidden) add(FolderRow(folder, depth, nested.isNotEmpty()))
                for (child in nested) visit(child, depth + 1, hidden || folder.uid in collapsed)
            }
            for (folder in children[null].orEmpty()) visit(folder, 0, false)
            for (folder in folders) if (folder.uid !in visited) visit(folder, 0, false)
        }
    }
    for ((folder, depth, nested) in rows) {
        val toggle = if (!nested) null else {{
            collapsed = if (folder.uid in collapsed) collapsed - folder.uid else collapsed + folder.uid
        }}
        NavRow(folder.name.ifBlank { "Untitled folder" }, Glyph.FOLDER, shelf == Shelf.Folder(folder.uid),
            depth.coerceAtMost(5), toggle, folder.uid in collapsed) { select(Shelf.Folder(folder.uid)) }
    }
}

@Composable
private fun NavRow(title: String, glyph: Glyph, active: Boolean, depth: Int = 0, toggle: (() -> Unit)? = null,
    collapsed: Boolean = false, action: () -> Unit) {
    val c = LocalColors.current
    Row(Modifier.fillMaxWidth().height(37.dp).clip(RoundedCornerShape(9.dp))
        .background(if (active) c.selected else Color.Transparent).clickable(role = Role.Button, onClick = action)
        .padding(start = (10 + depth * 11).dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        GlyphIcon(glyph, if (active) c.accent else c.muted)
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = if (active) c.accent else c.text,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (toggle != null) Box(Modifier.size(23.dp).clickable(role = Role.Button,
            onClickLabel = if (collapsed) "Expand folder" else "Collapse folder", onClick = toggle),
            contentAlignment = Alignment.Center) {
            GlyphIcon(if (collapsed) Glyph.RIGHT else Glyph.DOWN, c.muted)
        }
    }
}

@Composable
private fun AccountArea(account: RemoteStore.Account, status: SyncStatus, devices: List<DeviceInfo>, device: DeviceInfo,
    onSignOut: (() -> Unit)?, onReconnect: (() -> Unit)?) {
    val c = LocalColors.current
    var showDevices by remember { mutableStateOf(false) }
    val (message, dot) = when (status.phase) {
        SyncStatus.Phase.IDLE -> (if (status.lastSyncAt > 0) "Up to date" else "Waiting to sync") to Color(0xff39906A)
        SyncStatus.Phase.SYNCING -> (if (status.total > 0) "Syncing ${status.done} / ${status.total}" else "Syncing notes…") to c.accent
        SyncStatus.Phase.OFFLINE -> "Offline · Copies available" to Color(0xffA77334)
        SyncStatus.Phase.SIGN_IN -> RECONNECT_PROMPT to c.accent
        SyncStatus.Phase.ERROR -> status.message.ifBlank { "Couldn't sync notes" } to Color(0xffCE5768)
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(account.name.ifBlank { account.email.ifBlank { "Google Drive" } },
            color = c.text, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (account.email.isNotBlank() && account.name != account.email) Text(account.email, color = c.muted,
            style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (status.phase == SyncStatus.Phase.SIGN_IN) {
            Text(RECONNECT_PROMPT, color = c.muted, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { onReconnect?.invoke() }, enabled = onReconnect != null,
                modifier = Modifier.height(30.dp), contentPadding = PaddingValues(horizontal = 2.dp)) {
                Text("Sign in again", style = MaterialTheme.typography.labelLarge)
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Spacer(Modifier.size(6.dp).background(dot, CircleShape))
                Text(message, color = c.muted, style = MaterialTheme.typography.bodySmall, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
            }
        }
        Box {
            TextButton({ showDevices = true }, contentPadding = PaddingValues(horizontal = 2.dp),
                modifier = Modifier.height(30.dp)) {
                GlyphIcon(Glyph.LAPTOP, c.accent)
                Spacer(Modifier.width(7.dp))
                Text("Devices", color = c.accent, style = MaterialTheme.typography.labelLarge)
            }
            DropdownMenu(showDevices, { showDevices = false }, modifier = Modifier.width(260.dp).heightIn(max = 390.dp),
                containerColor = c.chrome) { DeviceList(devices, device) }
        }
        if (onSignOut != null) Text("Sign out", Modifier.clickable(role = Role.Button, onClick = onSignOut)
            .padding(vertical = 4.dp), color = c.muted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun DeviceList(devices: List<DeviceInfo>, device: DeviceInfo) {
    val c = LocalColors.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }
    val own = devices.firstOrNull { it.id == device.id } ?: device
    Text("Devices", Modifier.padding(start = 16.dp, bottom = 7.dp), style = MaterialTheme.typography.titleMedium, color = c.text)
    for (row in listOf(own) + devices.filter { it.id != device.id }.sortedByDescending { it.lastSeenAt }) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            val icon = when (row.platform) {
                "android" -> Glyph.ANDROID
                "macos" -> Glyph.MAC
                "windows" -> Glyph.WINDOWS
                "linux" -> Glyph.LINUX
                else -> Glyph.LAPTOP
            }
            GlyphIcon(icon, c.accent)
            Column {
                Text(row.name, color = c.text, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val platformName = when (row.platform) {
                    "android" -> "Android"
                    "macos" -> "macOS"
                    "windows" -> "Windows"
                    "linux" -> "Linux"
                    else -> "Desktop"
                }
                val activity = activityLabel(row, now)
                val subtitle = if (row.id == device.id) "This device · $activity" else "$platformName · $activity"
                Text(subtitle, color = c.muted, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private fun activityLabel(device: DeviceInfo, now: Long): String {
    if (device.lastSeenAt <= 0) return "Waiting to sync"
    if (device.isOnline(now)) return "Active now"
    val minutes = ((now - device.lastSeenAt) / 60_000).coerceAtLeast(1)
    val (value, unit) = when {
        minutes < 60 -> minutes to "minute"
        minutes < 60 * 24 -> minutes / 60 to "hour"
        else -> minutes / (60 * 24) to "day"
    }
    return "Last active $value $unit${if (value == 1L) "" else "s"} ago"
}

private fun dateLabel(epoch: Long): String = if (epoch <= 0) "" else DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(epoch))

@Composable
internal fun Welcome(available: Boolean, busy: Boolean, message: String?, connect: () -> Unit) {
    val c = LocalColors.current
    Box(Modifier.fillMaxSize().background(c.shelf), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 430.dp).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(60.dp).background(c.selected, RoundedCornerShape(19.dp)), contentAlignment = Alignment.Center) {
                GlyphIcon(Glyph.NOTE, c.accent)
            }
            Text("Fucknotes", style = MaterialTheme.typography.headlineSmall, color = c.text)
            Text("Read the notes synced from your phone or tablet.", color = c.muted, style = MaterialTheme.typography.bodyMedium,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Button(connect, enabled = available && !busy) { Text("Continue with Google") }
            if (busy) Text("Waiting for Google sign-in…", color = c.muted, style = MaterialTheme.typography.bodySmall)
            if (!available) Text("This build has no Google client.", color = c.muted, style = MaterialTheme.typography.bodySmall)
            if (message != null) Text(message, color = c.muted, style = MaterialTheme.typography.bodySmall,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}
