package com.example.fucknotes.lock

import android.view.Window
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.fucknotes.ServiceLocator
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** A successful check is scoped to the specific operation. Never save it across process death. */
@Composable
fun rememberNoteAuthentication(): (String, String, () -> Unit) -> Unit {
    val activity = LocalActivity.current as? FragmentActivity
    val context = LocalContext.current
    return remember(activity, context) {
        { title, subtitle, success ->
            val fail: (String) -> Unit = { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
            if (activity == null) fail("Device authentication unavailable")
            else BiometricGate.prompt(activity, title, subtitle, success, fail)
        }
    }
}

/** Check before creating an editor, including when restoring tabs or a split after process death. */
@Composable
fun canOpenNote(noteId: Long, onCancel: () -> Unit): Boolean = key(noteId) {
    val context = LocalContext.current
    val locked: Boolean? by remember(noteId) { ServiceLocator.notes(context).observeLocked(noteId) }
        .collectAsStateWithLifecycle(initialValue = null)
    when (locked) {
        null -> false
        false -> true
        true -> {
            SecureNoteWindow()
            var granted by remember { mutableStateOf(false) }
            LifecycleEventEffect(Lifecycle.Event.ON_STOP) { granted = false }
            if (!granted) {
                val authenticate = rememberNoteAuthentication()
                val lifecycle = LocalLifecycleOwner.current.lifecycle
                val unlock = {
                    authenticate("Open locked note", "Verify your identity to view this note") { granted = true }
                }
                LaunchedEffect(noteId) {
                    lifecycle.currentStateFlow.first { it == Lifecycle.State.RESUMED }
                    unlock()
                }
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                ) {
                    Icon(Icons.Outlined.Lock, "Locked note")
                    Button(onClick = unlock) { Text("Unlock note") }
                    TextButton(onClick = onCancel) { Text("Cancel") }
                }
            }
            granted
        }
    }
}

// Two locked panes and outgoing navigation transitions can share the same window.
private val securePanes = java.util.WeakHashMap<Window, Int>()

@Composable
private fun SecureNoteWindow() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        val count = securePanes[window] ?: if (window.attributes.flags and flag != 0) 1 else 0
        if (count == 0) window.addFlags(flag)
        securePanes[window] = count + 1
        onDispose {
            val remaining = securePanes.getValue(window) - 1
            if (remaining == 0) {
                securePanes.remove(window)
                window.clearFlags(flag)
            } else securePanes[window] = remaining
        }
    }
}

@Composable
fun rememberBackupAccess(): (String, () -> Unit) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val authenticate = rememberNoteAuthentication()
    return { title, proceed ->
        scope.launch {
            if (ServiceLocator.notes(context).hasLockedNotes()) {
                authenticate(title, "Backups include locked notes in readable form", proceed)
            } else proceed()
        }
    }
}
