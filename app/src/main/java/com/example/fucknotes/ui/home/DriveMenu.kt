package com.example.fucknotes.ui.home

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.Laptop
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.TabletAndroid
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalConfiguration
import com.example.fucknotes.sync.Arrival
import com.example.fucknotes.sync.offlineLine
import com.example.fucknotes.sync.DeviceInfo
import com.example.fucknotes.sync.SYNC_SIGN_IN_AGAIN
import com.example.fucknotes.sync.SyncService
import com.example.fucknotes.sync.SyncStatus
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DriveAction(service: SyncService) {
    val email by service.email.collectAsStateWithLifecycle()
    val status by service.status.collectAsStateWithLifecycle()
    val signIn = rememberSyncSignIn(service)
    var showSync by rememberSaveable { mutableStateOf(false) }
    var showDevices by rememberSaveable { mutableStateOf(false) }

    TextButton(onClick = { showSync = true }) {
        Icon(if (email != null && status.phase == SyncStatus.Phase.IDLE) Icons.Outlined.CloudDone
            else Icons.Outlined.CloudQueue, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(
            if (email == null) "Sync" else status.label(service.waitingFor()),
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 150.dp),
        )
    }

    if (showSync) {
        ModalBottomSheet(onDismissRequest = { showSync = false }) {
            Text("Sync", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 20.dp))
            SyncControls(service, signIn, onDevices = { showSync = false; showDevices = true })
        }
    }
    if (showDevices) DevicesSheet(service, onDismiss = { showDevices = false })
}

/** One consent launcher per screen, so a result still lands if the sync sheet was dismissed. */
@Composable
internal fun rememberSyncSignIn(service: SyncService): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        service.finishSignIn(result.data.takeIf { result.resultCode == Activity.RESULT_OK })
    }
    return remember(service, launcher) {
        { service.signIn { launcher.launch(IntentSenderRequest.Builder(it).build()) } }
    }
}

@Composable
internal fun SyncControls(service: SyncService, signIn: () -> Unit, onDevices: () -> Unit) {
    val email by service.email.collectAsStateWithLifecycle()
    val status by service.status.collectAsStateWithLifecycle()
    val message by service.message.collectAsStateWithLifecycle()
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (email == null) {
            Text("Keep notes and folders up to date across your devices using your private Google Drive app folder.")
            Button(onClick = signIn) { Text("Continue with Google") }
        } else {
            Text(checkNotNull(email), style = MaterialTheme.typography.titleMedium)
            val waiting = service.waitingFor()
            Text(status.label(waiting), color = MaterialTheme.colorScheme.onSurfaceVariant)
            OfflineLine(service, status, waiting)
            if (status.heldBack > 0) {
                val count = status.heldBack
                Text(
                    if (count == 1) "1 locked note stays on this device" else "$count locked notes stay on this device",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (status.phase == SyncStatus.Phase.SIGN_IN) {
                Button(onClick = signIn) { Text("Sign in again") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (status.phase != SyncStatus.Phase.SIGN_IN) {
                    TextButton(onClick = service::syncNow, enabled = status.phase != SyncStatus.Phase.SYNCING) {
                        Text("Sync now")
                    }
                }
                TextButton(onClick = onDevices) { Text("Devices") }
                TextButton(onClick = service::signOut) { Text("Sign out") }
            }
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DevicesSheet(service: SyncService, onDismiss: () -> Unit) {
    val devices by service.devices.collectAsStateWithLifecycle()
    val ownId by service.deviceId.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(service.serverNow()) }
    var removing by remember { mutableStateOf<DeviceInfo?>(null) }
    LaunchedEffect(service, devices) {
        while (true) {
            now = service.serverNow()
            delay(15_000)
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text("Devices", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 20.dp))
        if (devices.isEmpty()) {
            Text("No devices yet", modifier = Modifier.padding(20.dp))
        } else {
            LazyColumn(Modifier.heightIn(max = 420.dp).padding(vertical = 8.dp)) {
                items(devices, key = { it.id }) { device ->
                    val thisDevice = device.id == ownId
                    val activity = if (device.isOnline(now)) "Active now" else "Last active ${lastActive(device.lastSeenAt, now)}"
                    ListItem(
                        headlineContent = { Text(device.name) },
                        supportingContent = { Text(if (thisDevice) "This device · $activity" else activity) },
                        leadingContent = { Icon(device.icon(), contentDescription = null) },
                        trailingContent = {
                            if (!thisDevice) TextButton(onClick = { removing = device }) { Text("Remove") }
                        },
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 20.dp))
                }
            }
        }
    }
    removing?.let { device ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove ${device.name}?") },
            text = { Text("This only takes the device off this list until it is used again.") },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
            confirmButton = {
                TextButton(onClick = { service.removeDevice(device.id); removing = null }) { Text("Remove") }
            },
        )
    }
}

@Composable
private fun SyncService.waitingFor(): Map<Long, Arrival> =
    remember(this) { waiting }.collectAsStateWithLifecycle(emptyMap()).value

/** Whether everything opens without internet, said where the account is. */
@Composable
private fun OfflineLine(service: SyncService, status: SyncStatus, waiting: Map<Long, Arrival>) {
    val notes by remember(service) { service.noteCount }.collectAsStateWithLifecycle(null)
    val bytes by produceState<Long?>(null, service, waiting.isEmpty(), notes) { value = service.bytesUsed() }
    val place = if (LocalConfiguration.current.smallestScreenWidthDp >= 600) "tablet" else "phone"
    Text(
        offlineLine(notes ?: return, waiting.values, bytes, levelWithAccount = status.lastSyncAt > 0, place),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (status.mediaProblem.isNotEmpty()) {
        Text(status.mediaProblem, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

private fun SyncStatus.label(waiting: Map<Long, Arrival>) = when (phase) {
    SyncStatus.Phase.IDLE -> when {
        mediaProblem.isNotEmpty() -> "Device is full"
        waiting.isNotEmpty() && lastSyncAt > 0 -> waiting.values.let { "Downloading ${it.sumOf(Arrival::here)} of ${it.sumOf(Arrival::total)}" }
        lastSyncAt > 0 -> "Up to date"
        else -> "Waiting to sync"
    }
    SyncStatus.Phase.SYNCING -> if (total > 0) "Syncing $done of $total" else "Syncing"
    SyncStatus.Phase.OFFLINE -> "Offline. Changes will sync later"
    SyncStatus.Phase.SIGN_IN -> SYNC_SIGN_IN_AGAIN
    SyncStatus.Phase.ERROR -> message.ifBlank { "Sync needs attention" }
}

private fun DeviceInfo.icon() = when (platform.lowercase()) {
    "android" -> if (name.contains("pad", ignoreCase = true) || name.contains("tab", ignoreCase = true))
        Icons.Outlined.TabletAndroid else Icons.Outlined.PhoneAndroid
    "ios" -> Icons.Outlined.PhoneAndroid
    "macos" -> Icons.Outlined.Laptop
    else -> Icons.Outlined.DesktopWindows
}

private fun lastActive(at: Long, now: Long): String {
    if (at <= 0) return "unknown"
    val minutes = ((now - at) / 60_000).coerceAtLeast(0)
    val hours = minutes / 60
    val days = hours / 24
    return when {
        days > 0 -> if (days == 1L) "1 day ago" else "$days days ago"
        hours > 0 -> if (hours == 1L) "1 hour ago" else "$hours hours ago"
        minutes > 0 -> if (minutes == 1L) "1 minute ago" else "$minutes minutes ago"
        else -> "just now"
    }
}

/** "just now", "5 min ago", "2 h ago", then the date. */
fun relative(at: Long, now: Long = System.currentTimeMillis()): String {
    val minutes = (now - at) / 60_000
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "$minutes min ago"
        minutes < 24 * 60 -> "${minutes / 60} h ago"
        else -> DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(at))
    }
}
