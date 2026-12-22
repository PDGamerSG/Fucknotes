package com.example.fucknotes.desktop.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.fucknotes.desktop.APP_VERSION
import com.example.fucknotes.desktop.Accent
import com.example.fucknotes.desktop.Glyph
import com.example.fucknotes.desktop.GlyphIcon
import com.example.fucknotes.desktop.LocalColors
import com.example.fucknotes.desktop.ThemeMode
import com.example.fucknotes.desktop.Type
import com.example.fucknotes.sync.DeviceInfo
import kotlinx.coroutines.delay

@Composable
internal fun SettingsDialog(desk: Desk, start: SettingsPage, close: () -> Unit, account: @Composable () -> Unit) {
    val c = LocalColors.current
    var page by remember { mutableStateOf(start) }
    Modal("Settings", close) {
        Row(Modifier.size(720.dp, 480.dp)) {
            Column(Modifier.width(188.dp).fillMaxHeight().background(c.rail, RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Settings", Modifier.padding(start = 8.dp, top = 8.dp, bottom = 10.dp), style = Type.heading, color = c.text)
                for (item in SettingsPage.entries) Row(
                    Modifier.fillMaxWidth().height(31.dp).pressable(selected = item == page, role = Role.Tab) { page = item }.padding(horizontal = 9.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    GlyphIcon(when (item) { SettingsPage.GENERAL -> Glyph.SETTINGS; SettingsPage.PAPER -> Glyph.PAPER; SettingsPage.SYNC -> Glyph.CLOUD; SettingsPage.ABOUT -> Glyph.INFO }, if (item == page) c.accent else c.muted, size = 16.dp)
                    Text(item.label, style = Type.body, color = c.text)
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 14.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(page.label, Modifier.weight(1f), style = Type.title, color = c.text)
                    IconButton(Glyph.CLOSE, "Close", onClick = close)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(top = 8.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    when (page) {
                        SettingsPage.GENERAL -> General(desk)
                        SettingsPage.PAPER -> PaperPage(desk)
                        SettingsPage.SYNC -> account()
                        SettingsPage.ABOUT -> About()
                    }
                }
            }
        }
    }
}

@Composable
internal fun Setting(title: String, detail: String = "", control: @Composable () -> Unit) {
    val c = LocalColors.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = Type.medium, color = c.text)
            if (detail.isNotEmpty()) Text(detail, style = Type.small, color = c.muted)
        }
        control()
    }
}

@Composable
private fun General(desk: Desk) {
    val settings = desk.settings.value
    Setting("Theme") { Segmented(ThemeMode.entries.map { it to it.label }, settings.theme) { desk.settings.update { copy(theme = it) } } }
    Setting("Accent", settings.accent.label) {
        val dark = LocalColors.current.dark
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for (accent in Accent.entries) Swatch(if (dark) accent.dark else accent.light, accent.label, settings.accent == accent, size = 22.dp) { desk.settings.update { copy(accent = accent) } }
        }
    }
    Setting("Less motion", "Panels and lists appear without moving. Your system can ask for this too.") { Switch(settings.lessMotion, "Less motion") { desk.settings.update { copy(lessMotion = it) } } }
    Divider()
    Setting("Saving", "Every change is saved on this computer within half a second of a pause, and when you switch notes or quit. There is nothing to press.") {}
    Setting("Passcode for locked notes", if (settings.passcode.isEmpty()) "Asked for the first time you lock a note here." else "Opens notes that were locked on this computer.") {
        if (settings.passcode.isNotEmpty()) PushButton("Change…") {
            desk.dialog = DeskDialog.Passcode("Enter the passcode you have now.") { desk.dialog = DeskDialog.Passcode("Choose a new passcode for locked notes on this computer.", renew = true) {} }
        }
    }
}

@Composable
private fun PaperPage(desk: Desk) {
    val c = LocalColors.current
    val paper = desk.settings.value.paper
    Text("New notebooks and canvases start with this paper. You can still change it for each one.", style = Type.body, color = c.muted)
    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Box(Modifier.size(196.dp, 278.dp).background(c.desk, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) { PaperPreview(paper, canvas = false) }
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) { PaperChoices(paper, canvas = true) { desk.settings.update { copy(paper = it) } } }
    }
}

@Composable
private fun About() {
    val c = LocalColors.current
    Text("Fucknotes $APP_VERSION", style = Type.heading, color = c.text)
    Text("Notebooks, documents and notes on all your devices. What you write is kept on this computer and, once you sign in, in your own Google Drive.", style = Type.body, color = c.muted)
    Text("Icons by Lucide, ISC licence. PDF by Apache PDFBox, Apache License 2.0.", style = Type.small, color = c.faint)
}

/** The account, how sync is doing, and every device that shares the notes. */
@Composable
internal fun AccountPage(sync: SyncState, devices: List<DeviceInfo>, device: DeviceInfo, busy: Boolean, message: String?, available: Boolean, shell: ShellActions) {
    val c = LocalColors.current
    val line = syncLine(sync)
    val account = sync.account
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(40.dp).background(c.selected, RoundedCornerShape(20.dp)), contentAlignment = Alignment.Center) { GlyphIcon(if (account == null) Glyph.LAPTOP else Glyph.USER, c.accent, size = 20.dp) }
        Column(Modifier.weight(1f)) {
            Text(account?.let { it.name.ifBlank { it.email.ifBlank { "Google Drive" } } } ?: "On this computer only", style = Type.heading, color = c.text)
            Text(account?.email?.takeIf { it.isNotBlank() && it != account.name } ?: line.detail, style = Type.small, color = c.muted)
        }
        when {
            line.reconnect -> PushButton("Sign in again", emphasis = Emphasis.PRIMARY, enabled = !busy) { shell.signIn() }
            account == null -> PushButton("Sign in with Google", emphasis = Emphasis.PRIMARY, enabled = available && !busy) { shell.signIn() }
            shell.canSignOut -> PushButton("Sign out…", enabled = !busy) { shell.signOut() }
        }
    }
    if (busy) Text("Waiting for Google in your browser…", style = Type.small, color = c.muted)
    if (message != null) Text(message, style = Type.small, color = c.danger)
    if (account == null) {
        Text(if (available) "Your notes join your account when you sign in. Nothing is lost and nothing appears twice." else "This build has no Google client, so it cannot sign in.", style = Type.body, color = c.muted)
        return
    }
    Divider()
    Setting("Sync", listOfNotNull(line.detail, "${sync.pending} waiting".takeIf { sync.pending > 0 }).distinct().joinToString(". ")) { PushButton("Sync now", glyph = Glyph.SYNC) { shell.syncNow() } }
    if (sync.offline.isNotEmpty()) Setting("Offline", sync.offline) {}
    if (sync.status.mediaProblem.isNotEmpty() && sync.status.mediaProblem != line.detail) Text(sync.status.mediaProblem, style = Type.small, color = c.danger)
    if (sync.status.heldBack > 0) Text("${sync.status.heldBack} locked ${if (sync.status.heldBack == 1) "note stays" else "notes stay"} on this computer. Locked notes are not sent to the account until you unlock them.", style = Type.small, color = c.muted)
    Divider()
    Text("Devices", style = Type.medium, color = c.text)
    Devices(devices, device)
}

@Composable
private fun Devices(devices: List<DeviceInfo>, device: DeviceInfo) {
    val c = LocalColors.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }
    val own = devices.firstOrNull { it.id == device.id } ?: device
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (row in listOf(own) + devices.filter { it.id != device.id }.sortedByDescending { it.lastSeenAt }) Row(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            val here = row.id == device.id
            val active = here || row.isOnline(now)
            GlyphIcon(when (row.platform) { "android" -> Glyph.ANDROID; "macos" -> Glyph.MAC; "windows" -> Glyph.WINDOWS; "linux" -> Glyph.LINUX; else -> Glyph.LAPTOP }, c.muted, size = 18.dp)
            Column(Modifier.weight(1f)) {
                Text(row.name, color = c.text, style = Type.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val system = when (row.platform) { "android" -> "Android"; "macos" -> "macOS"; "windows" -> "Windows"; "linux" -> "Linux"; else -> "Desktop" }
                Text(if (here) "$system. This computer" else "$system. " + if (active) "Active now" else if (row.lastSeenAt <= 0) "Waiting to sync" else "Last active ${since(row.lastSeenAt, now)}", color = c.muted, style = Type.small)
            }
            if (active) Spacer(Modifier.size(7.dp).background(c.good, RoundedCornerShape(4.dp)))
        }
    }
}
