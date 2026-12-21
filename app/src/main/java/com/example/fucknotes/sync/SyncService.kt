package com.example.fucknotes.sync

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import com.example.fucknotes.BuildConfig
import com.example.fucknotes.data.repo.SettingsRepository
import com.example.fucknotes.drive.DriveAuth
import com.google.android.gms.common.api.ApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.URI

/** Owns one account's engine and keeps its polling tied to the app's foreground lifetime. */
class SyncService internal constructor(
    private val context: Context,
    private val settings: SettingsRepository,
    private val local: RoomLocalStore,
    private val openNotes: OpenNotes,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val control = Mutex()
    private val operations = Mutex()
    private val auth = DriveAuth(context, DriveAuth.SCOPE_APP_DATA)
    private var startedActivities = 0
    private var awaitingConsent = false
    private var session: Session? = null
    private var runner: Job? = null
    private var polling = false
    private val commands = mutableListOf<Job>()
    private var observers: Job? = null

    private data class Session(val engine: SyncEngine, val remote: DriveRemote, val debug: Boolean)

    private val _status = MutableStateFlow(SyncStatus(SyncStatus.Phase.IDLE))
    val status = _status.asStateFlow()
    private val _devices = MutableStateFlow<List<DeviceInfo>>(emptyList())
    val devices = _devices.asStateFlow()
    private val _email = MutableStateFlow<String?>(null)
    val email = _email.asStateFlow()
    private val _deviceId = MutableStateFlow("")
    val deviceId = _deviceId.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()

    fun activityStarted() {
        if (++startedActivities != 1) return
        scope.launch {
            control.withLock {
                if (startedActivities == 0) return@withLock
                // MainActivity can provide a debug backend before its first foreground callback.
                if (session == null) restoreSession()
                else startRunner()
            }
        }
    }

    fun activityStopped() {
        if (--startedActivities != 0) return
        scope.launch {
            control.withLock {
                if (startedActivities != 0) return@withLock
                stopWork()
                val current = session ?: return@withLock
                if (awaitingConsent) return@withLock
                runner = scope.launch {
                    runWork { openNotes.flush() }
                    runCommand { current.engine.syncOnce() }
                }
            }
        }
    }

    fun syncNow() = runManually { it.syncOnce() }

    fun removeDevice(id: String) {
        if (id != _deviceId.value) runManually { it.removeDevice(id) }
    }

    private fun runManually(action: suspend (SyncEngine) -> Unit) {
        scope.launch {
            control.withLock {
                val current = session ?: return@withLock
                if (awaitingConsent) return@withLock
                commands.removeAll { it.isCompleted }
                commands += scope.launch { runCommand { action(current.engine) } }
            }
        }
    }

    private suspend fun runCommand(action: suspend () -> Unit) = runWork {
        operations.withLock { withContext(Dispatchers.IO) { action() } }
    }

    fun signIn(onConsent: (PendingIntent) -> Unit) {
        scope.launch {
            control.withLock {
                if (awaitingConsent || session?.debug == true) return@withLock
                stopWork()
                _message.value = null
                runWork {
                    when (val access = auth.request(_email.value.orEmpty())) {
                        is DriveAuth.Access.Granted -> connectGoogle(access.token)
                        is DriveAuth.Access.NeedsConsent -> {
                            awaitingConsent = true
                            onConsent(access.intent)
                        }
                    }
                }
                startRunner()
            }
        }
    }

    fun finishSignIn(data: Intent?) {
        scope.launch {
            control.withLock {
                if (session?.debug == true) return@withLock
                stopWork()
                awaitingConsent = false
                runWork {
                    val token = auth.fromConsent(data) ?: return@runWork
                    connectGoogle(token)
                }
                startRunner()
            }
        }
    }

    fun signOut() {
        scope.launch {
            control.withLock {
                val debug = session?.debug == true
                runWork {
                    stopWork()
                    if (debug) settings.setDebugDrive(null)
                    else settings.setSyncEmail(null)
                    awaitingConsent = false
                    auth.forget()
                    detach()
                }
            }
        }
    }

    /** adb can select or clear a fake Drive on debug builds without opening Google consent. */
    internal fun acceptDebugIntent(intent: Intent) {
        if (!BuildConfig.DEBUG) return
        if (!intent.hasExtra("sync_url") && !intent.getBooleanExtra("sync_clear", false)) return
        scope.launch {
            control.withLock {
                runWork {
                    val url = intent.getStringExtra("sync_url").orEmpty().trimEnd('/')
                    val token = intent.getStringExtra("sync_token").orEmpty()
                    val clear = intent.getBooleanExtra("sync_clear", false) || url.isBlank()
                    if (!clear) {
                        val parsed = URI(url)
                        require(parsed.scheme in listOf("http", "https") && parsed.host != null && token.isNotBlank()) {
                            "A fake Drive URL and token are required"
                        }
                    }
                    detach()
                    awaitingConsent = false
                    settings.setDebugDrive(if (clear) null else SettingsRepository.DebugDrive(url, token))
                    restoreSession()
                }
            }
        }
    }

    fun serverNow(): Long = session?.remote?.serverNow() ?: System.currentTimeMillis()

    private suspend fun restoreSession() {
        runWork {
            val saved = settings.syncAccount()
            val debug = saved.debug
            val email = saved.email
            if (BuildConfig.DEBUG && debug != null) {
                val remote = DriveRemote(DriveRemote.Tokens { debug.token }, debug.url)
                val account = withContext(Dispatchers.IO) { remote.account() }
                require(account.email.isNotBlank()) { "Fake Drive did not return an account email" }
                prepareOwner("debug:${debug.url}:${account.email}")
                attach(remote, account.email, debug = true)
            } else if (email.isNotBlank()) {
                prepareOwner("google:${email.lowercase()}")
                attach(googleRemote(email), email)
            }
        }
    }

    private suspend fun connectGoogle(token: String) {
        val account = withContext(Dispatchers.IO) { DriveRemote(DriveRemote.Tokens { token }).account() }
        check(account.email.isNotBlank()) { "Google Drive did not return an account email" }
        detach()
        prepareOwner("google:${account.email.lowercase()}")
        settings.setSyncEmail(account.email)
        attach(googleRemote(account.email), account.email)
    }

    private fun googleRemote(email: String) = DriveRemote(DriveRemote.Tokens { force ->
        try {
            auth.token(force, email)
        } catch (error: DriveAuth.ConsentRequiredException) {
            throw RemoteStore.SignInRequired("Sign in to Google to continue syncing", error)
        }
    })

    private suspend fun prepareOwner(owner: String) {
        if (settings.syncAccount().baseOwner == owner) return
        local.resetBases()
        settings.setSyncOwner(owner)
    }

    private suspend fun attach(remote: DriveRemote, email: String, debug: Boolean = false) {
        val id = settings.installId()
        val name = Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
            ?.takeIf { it.isNotBlank() } ?: "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        val engine = SyncEngine(local, remote, DeviceInfo(id, name, "android", BuildConfig.VERSION_NAME))
        session = Session(engine, remote, debug)
        _deviceId.value = id
        _email.value = email
        observers = scope.launch {
            launch { engine.status.collect { _status.value = it } }
            launch { engine.devices.collect { _devices.value = it } }
        }
        startRunner()
    }

    private suspend fun startRunner() {
        val current = session ?: return
        if (startedActivities == 0 || awaitingConsent || (polling && runner?.isActive == true)) return
        runner?.cancelAndJoin()
        polling = true
        runner = scope.launch { runWork { withContext(Dispatchers.IO) { current.engine.run() } } }
    }

    private suspend fun stopWork() {
        runner?.cancel()
        commands.forEach { it.cancel() }
        runner?.join()
        commands.forEach { it.join() }
        commands.clear()
        runner = null
        polling = false
    }

    private suspend fun detach() {
        stopWork()
        observers?.cancelAndJoin()
        observers = null
        session = null
        _email.value = null
        _status.value = SyncStatus(SyncStatus.Phase.IDLE)
        _devices.value = emptyList()
        _message.value = null
    }

    private suspend fun runWork(block: suspend () -> Unit) {
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            _message.value = when (error) {
                is ApiException -> when (error.statusCode) {
                    10 -> "Google sign-in needs an OAuth client for this app and signing key."
                    16, 12501 -> "Google sign-in cancelled"
                    else -> error.localizedMessage ?: "Google sign-in failed"
                }
                else -> error.localizedMessage ?: "Sync could not finish"
            }
        }
    }
}
