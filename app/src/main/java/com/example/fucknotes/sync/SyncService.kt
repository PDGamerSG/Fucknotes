package com.example.fucknotes.sync

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import com.example.fucknotes.BuildConfig
import com.example.fucknotes.data.repo.SettingsRepository
import com.example.fucknotes.drive.DriveAuth
import com.example.fucknotes.drive.DriveAuthorization
import com.google.android.gms.auth.UserRecoverableAuthException
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.URI

internal const val SYNC_SIGN_IN_AGAIN = "Sign in again to keep syncing"

/** The service restarts these jobs after consent while keeping the account's engine alive. */
internal class SyncSessionEngine(
    val status: StateFlow<SyncStatus>,
    val devices: StateFlow<List<DeviceInfo>>,
    val run: suspend () -> Unit,
    val syncOnce: suspend () -> Unit,
    val removeDevice: suspend (String) -> Unit,
) {
    constructor(engine: SyncEngine) : this(engine.status, engine.devices, engine::run, engine::syncOnce, engine::removeDevice)
}

/** Owns one account's engine and keeps its polling tied to the app's foreground lifetime. */
class SyncService internal constructor(
    private val context: Context,
    private val settings: SettingsRepository,
    private val local: RoomLocalStore,
    private val openNotes: OpenNotes,
    private val auth: DriveAuthorization = DriveAuth(context, DriveAuth.SCOPE_APP_DATA),
    private val remoteFor: (DriveRemote.Tokens, String) -> RemoteStore = ::DriveRemote,
    private val engineFor: (LocalStore, RemoteStore, DeviceInfo) -> SyncSessionEngine = { store, remote, device ->
        SyncSessionEngine(SyncEngine(store, remote, device))
    },
    private val finisher: SyncFinisher = FinishSyncJob.Scheduler(context),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val control = Mutex()
    private val operations = Mutex()
    private var startedActivities = 0
    private var awaitingConsent = false
    private var session: Session? = null
    private var runner: Job? = null
    private var polling = false
    /** The last pass after the app was left broke off for a reason that goes away by itself. */
    private var lastPassBrokeOff = false
    private val commands = mutableListOf<Job>()
    private var observers: Job? = null

    private data class Session(val engine: SyncSessionEngine, val remote: RemoteStore, val debug: Boolean)

    private val _status = MutableStateFlow(SyncStatus(SyncStatus.Phase.IDLE))
    val status = _status.asStateFlow()
    private val needsSignIn get() = _status.value.phase == SyncStatus.Phase.SIGN_IN
    private val _devices = MutableStateFlow<List<DeviceInfo>>(emptyList())
    val devices = _devices.asStateFlow()
    private val _email = MutableStateFlow<String?>(null)
    val email = _email.asStateFlow()
    private val _deviceId = MutableStateFlow("")
    val deviceId = _deviceId.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()

    /** Pictures and recordings that notes on the shelf are waiting for, by note. */
    val waiting = local.waiting
    val noteCount = local.noteCount
    /** What the notes take up on this device. */
    suspend fun bytesUsed() = local.bytesUsed()

    fun activityStarted() {
        if (++startedActivities != 1) return
        scope.launch {
            withContext(Dispatchers.IO) {
                finisher.drop()
                // Also without a network, so that it comes before most edits.
                local.findShortened()
            }
            control.withLock {
                if (startedActivities == 0) return@withLock
                // MainActivity can provide a debug backend before its first foreground callback.
                if (session == null) restoreSession()
                startRunner()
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
                if (awaitingConsent || needsSignIn) return@withLock
                startLastPass(current)
            }
        }
    }

    private fun startLastPass(current: Session) = scope.launch {
        // Asked before anything runs: from here on the system may stop the process at any moment.
        withContext(Dispatchers.IO) { finisher.ask() }
        runWork { openNotes.flush() }
        lastPassBrokeOff = true
        runCommand {
            try {
                current.engine.syncOnce()
                lastPassBrokeOff = false
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                lastPassBrokeOff = error.passes() && current.engine.status.value.mediaProblem.isEmpty()
                throw error
            }
        }
        if (!lastPassBrokeOff) withContext(Dispatchers.IO) { finisher.drop() }
    }.also { runner = it }

    /** Lost connections and a busy server do; a full Drive or an expired sign-in waits for the user. */
    private fun Exception.passes() =
        this is IOException && (this !is DriveRemote.HttpException || status == 429 || status >= 500)

    /** Called by the system's scheduler. Returns true when it should ask again later. */
    internal suspend fun finishInBackground(): Boolean {
        val pass = control.withLock {
            if (startedActivities > 0) return false
            if (session == null) restoreSession()
            val current = session ?: return false
            if (awaitingConsent || needsSignIn) return false
            runner?.takeIf { it.isActive } ?: startLastPass(current)
        }
        pass.join()
        return lastPassBrokeOff && startedActivities == 0 && !needsSignIn
    }

    fun syncNow() = runManually { it.syncOnce() }

    fun removeDevice(id: String) {
        if (id != _deviceId.value) runManually { it.removeDevice(id) }
    }

    private fun runManually(action: suspend (SyncSessionEngine) -> Unit) {
        scope.launch {
            control.withLock {
                val current = session ?: return@withLock
                if (awaitingConsent || needsSignIn) return@withLock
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
                if (awaitingConsent) return@withLock
                if (session == null) restoreSession()
                if (session?.debug == true) return@withLock
                stopWork()
                _message.value = null
                runWork {
                    when (val access = requestGoogleAccess { auth.request(_email.value.orEmpty()) }) {
                        is DriveAuth.Access.Granted -> connectGoogle(access.token)
                        is DriveAuth.Access.NeedsConsent -> {
                            awaitingConsent = true
                            try {
                                onConsent(access.intent)
                            } catch (error: Exception) {
                                awaitingConsent = false
                                throw error
                            }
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
                // Activity results can arrive before the first onStart after process recreation.
                if (session == null) restoreSession()
                if (session?.debug == true) return@withLock
                stopWork()
                awaitingConsent = false
                runWork {
                    val token = requestGoogleAccess { auth.fromConsent(data) } ?: return@runWork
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
                    startRunner()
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
                val remote = remoteFor(DriveRemote.Tokens { debug.token }, debug.url)
                val owner = "debug:${debug.url}:"
                val email = try {
                    withContext(Dispatchers.IO) { remote.account() }.email
                } catch (error: IOException) {
                    // Without a network it is the account of last time, as with Google.
                    saved.baseOwner.takeIf { it.startsWith(owner) }?.removePrefix(owner) ?: throw error
                }
                require(email.isNotBlank()) { "Fake Drive did not return an account email" }
                prepareOwner(owner + email)
                attach(remote, email, debug = true)
            } else if (email.isNotBlank()) {
                prepareOwner("google:${email.lowercase()}")
                attach(googleRemote(email), email)
            }
        }
    }

    private suspend fun connectGoogle(token: String) {
        // Work is stopped while the candidate grant is checked. It must never reach the old engine
        // until Drive confirms it belongs to the email that owns that engine's bookkeeping.
        val account = try {
            requestGoogleAccess {
                withContext(Dispatchers.IO) { remoteFor(DriveRemote.Tokens { token }, GOOGLE_DRIVE).account() }
            }.also { check(it.email.isNotBlank()) { "Google Drive did not return an account email" } }
        } catch (error: Exception) {
            auth.forget()
            throw error
        }
        val connected = _email.value ?: settings.syncAccount().email.takeIf { it.isNotBlank() }
        if (connected != null) {
            if (connected.equals(account.email, ignoreCase = true)) {
                if (session == null) attach(googleRemote(connected), connected)
                _status.value = _status.value.copy(phase = SyncStatus.Phase.IDLE, message = "", done = 0, total = 0)
            } else {
                auth.forget()
                pauseForSignIn()
                _message.value = "Sync is connected to $connected. You selected ${account.email}. Use $connected to sign in again."
            }
            return
        }

        prepareOwner("google:${account.email.lowercase()}")
        settings.setSyncEmail(account.email)
        attach(googleRemote(account.email), account.email)
    }

    private fun googleRemote(email: String) = remoteFor(DriveRemote.Tokens { force ->
        if (needsSignIn) throw RemoteStore.SignInRequired(SYNC_SIGN_IN_AGAIN)
        try {
            requestGoogleAccess { auth.token(force, email) }
        } catch (error: RemoteStore.SignInRequired) {
            withContext(Dispatchers.Main.immediate) { pauseForSignIn() }
            throw error
        }
    }, GOOGLE_DRIVE)

    private fun pauseForSignIn() {
        if (needsSignIn || _email.value == null) return
        auth.forget()
        _message.value = null
        _status.value = _status.value.copy(phase = SyncStatus.Phase.SIGN_IN, message = SYNC_SIGN_IN_AGAIN)
    }

    private suspend fun prepareOwner(owner: String) {
        if (settings.syncAccount().baseOwner == owner) return
        local.resetBases()
        settings.setSyncOwner(owner)
    }

    private suspend fun attach(remote: RemoteStore, email: String, debug: Boolean = false) {
        val id = settings.installId()
        val name = Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
            ?.takeIf { it.isNotBlank() } ?: "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        val engine = engineFor(local, remote, DeviceInfo(id, name, "android", BuildConfig.VERSION_NAME))
        session = Session(engine, remote, debug)
        _deviceId.value = id
        _email.value = email
        observers = scope.launch {
            launch {
                engine.status.collect {
                    if (it.phase == SyncStatus.Phase.SIGN_IN) pauseForSignIn()
                    else if (!needsSignIn) _status.value = it
                }
            }
            launch { engine.devices.collect { _devices.value = it } }
        }
    }

    private suspend fun startRunner() {
        val current = session ?: return
        if (startedActivities == 0 || awaitingConsent || needsSignIn || (polling && runner?.isActive == true)) return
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
        } catch (error: RemoteStore.SignInRequired) {
            pauseForSignIn()
        } catch (error: Exception) {
            _message.value = when (error) {
                is ApiException -> when (error.statusCode) {
                    10 -> "Google sign-in needs an OAuth client for this app and signing key."
                    CommonStatusCodes.CANCELED, 12501 -> if (needsSignIn) null else "Google sign-in cancelled"
                    else -> error.localizedMessage ?: "Google sign-in failed"
                }
                else -> error.localizedMessage ?: "Sync could not finish"
            }
        }
    }

    private companion object {
        const val GOOGLE_DRIVE = "https://www.googleapis.com"
    }
}

/** Testing-mode grants expire normally. Surface the actionable state to the sync engine. */
private suspend fun <T> requestGoogleAccess(block: suspend () -> T): T = try {
    block()
} catch (error: Exception) {
    if (error is CancellationException) throw error
    val needsConsent = generateSequence<Throwable>(error) { it.cause }.any { cause ->
        when (cause) {
            is DriveAuth.ConsentRequiredException, is UserRecoverableAuthException -> true
            is ApiException -> cause.statusCode == CommonStatusCodes.SIGN_IN_REQUIRED ||
                cause.statusCode == CommonStatusCodes.RESOLUTION_REQUIRED ||
                cause.message?.contains("invalid_grant", ignoreCase = true) == true
            else -> cause.message?.contains("invalid_grant", ignoreCase = true) == true
        }
    }
    if (!needsConsent) throw error
    throw RemoteStore.SignInRequired(SYNC_SIGN_IN_AGAIN, error)
}
