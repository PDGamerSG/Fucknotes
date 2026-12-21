package com.example.fucknotes.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.Image
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.example.fucknotes.sync.RemoteStore
import com.example.fucknotes.sync.SyncStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import java.awt.Dimension
import java.lang.reflect.Proxy
import javax.swing.JComponent

fun main() = application {
    val sessions = remember { DesktopSessions(dataDirectory(), GoogleClient.load()) }
    val icon = remember {
        val bytes = checkNotNull(DesktopSessions::class.java.getResourceAsStream("/fucknotes.png")).use { it.readBytes() }
        BitmapPainter(Image.makeFromEncoded(bytes).toComposeImageBitmap())
    }
    Window(
        onCloseRequest = ::exitApplication,
        title = "Fucknotes",
        state = rememberWindowState(width = 1230.dp, height = 810.dp),
        icon = icon,
    ) {
        val magnification = remember { MutableSharedFlow<Float>(extraBufferCapacity = 16) }
        DisposableEffect(window) {
            window.minimumSize = Dimension(810, 550)
            val remove = if (platform == "macos") macPinch(window.rootPane) { magnification.tryEmit(it) } else null
            onDispose { remove?.invoke() }
        }
        DesktopTheme(isSystemInDarkTheme()) {
            CompositionLocalProvider(LocalMagnification provides magnification) { DesktopConnection(sessions) }
        }
    }
}

@Composable
private fun DesktopConnection(sessions: DesktopSessions) {
    val scope = rememberCoroutineScope()
    var active by remember { mutableStateOf<DesktopSession?>(null) }
    var engineJob by remember { mutableStateOf<Job?>(null) }
    var engineFailure by remember { mutableStateOf<SyncStatus?>(null) }
    var busy by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirming by remember { mutableStateOf(false) }

    fun attach(session: DesktopSession?) {
        active = session
        engineFailure = null
        engineJob = session?.let {
            scope.launch {
                try {
                    it.engine.run()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: NotImplementedError) {
                    engineFailure = SyncStatus(SyncStatus.Phase.ERROR, "Sync engine is unavailable.")
                } catch (e: RemoteStore.SignInRequired) {
                    engineFailure = SyncStatus(SyncStatus.Phase.SIGN_IN)
                } catch (_: Exception) {
                    engineFailure = SyncStatus(SyncStatus.Phase.ERROR, "Couldn't sync notes.")
                }
            }
        }
    }

    LaunchedEffect(sessions) {
        try {
            attach(sessions.restore())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            message = "Couldn't open your saved sign-in. Continue with Google again."
        } finally {
            busy = false
        }
    }

    fun connect() {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            try {
                val session = active
                if (session == null) {
                    attach(sessions.signIn())
                } else {
                    sessions.reconnect(session)
                    // Restart the same engine in case it stopped when the token expired.
                    engineJob?.cancelAndJoin()
                    attach(session)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: RemoteStore.SignInRequired) {
                message = e.message
            } catch (_: NotImplementedError) {
                message = "Drive sync is unavailable in this build."
            } catch (_: Exception) {
                message = "Couldn't sign in to Google Drive. Try again."
            } finally {
                busy = false
            }
        }
    }

    val session = active
    if (session == null) {
        Welcome(sessions.client != null, busy, message, ::connect)
        return
    }
    val library by session.store.index.collectAsState()
    val status by session.engine.status.collectAsState()
    val devices by session.engine.devices.collectAsState()
    val assets = remember(session) { ReaderAssets(session.store) }
    key(session) {
        LibraryWindow(
            library, assets, session.account,
            engineFailure ?: status,
            devices, session.device,
            onSignOut = if (sessions.testMode || busy) null else ({ confirming = true }),
            onReconnect = if (sessions.client == null || busy) null else ::connect,
        )
    }
    if (confirming) {
        fun signOut(remove: Boolean) {
            confirming = false
            busy = true
            message = null
            scope.launch {
                try {
                    engineJob?.cancelAndJoin()
                    sessions.signOut(session)
                    attach(null)
                    if (remove) sessions.removeCopies(session)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (active == null) message = "Signed out. The local copies couldn't all be removed."
                    else {
                        attach(session)
                        message = "Couldn't remove the saved Google sign-in."
                    }
                } finally {
                    busy = false
                }
            }
        }
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Sign out of Google Drive?") },
            text = { Text("Choose whether to keep the downloaded copies of your notes on this computer.") },
            confirmButton = { TextButton({ signOut(true) }) { Text("Sign out and remove copies") } },
            dismissButton = {
                TextButton({ signOut(false) }) { Text("Keep copies") }
            },
        )
    }
    if (message != null) {
        AlertDialog(onDismissRequest = { message = null }, text = { Text(message.orEmpty()) },
            confirmButton = { TextButton({ message = null }) { Text("OK") } })
    }
}

/** macOS trackpad gestures reach Swing through Apple's JDK adapter, not pointer events. */
private fun macPinch(component: JComponent, zoom: (Float) -> Unit): (() -> Unit)? = runCatching {
    val base = "com.apple.eawt.event"
    val listener = Class.forName("$base.GestureListener")
    val magnify = Class.forName("$base.MagnificationListener")
    val amount = Class.forName("$base.MagnificationEvent").getMethod("getMagnification")
    val utilities = Class.forName("$base.GestureUtilities")
    val proxy = Proxy.newProxyInstance(magnify.classLoader, arrayOf(magnify)) { self, method, args ->
        when (method.name) {
            "hashCode" -> System.identityHashCode(self)
            "equals" -> self === args.firstOrNull()
            "toString" -> "Desktop magnification listener"
            "magnify" -> {
                val factor = (1 + (amount.invoke(args[0]) as Double)).toFloat().coerceAtLeast(0.1f)
                zoom(factor)
                null
            }
            else -> null
        }
    }
    utilities.getMethod("addGestureListenerTo", JComponent::class.java, listener).invoke(null, component, proxy)
    val remove: () -> Unit = {
        utilities.getMethod("removeGestureListenerFrom", JComponent::class.java, listener).invoke(null, component, proxy)
    }
    remove
}.getOrNull()
