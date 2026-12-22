package com.example.fucknotes

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import com.example.fucknotes.data.backup.BackupManager
import com.example.fucknotes.data.db.AppDatabase
import com.example.fucknotes.data.document.DocumentRepository
import com.example.fucknotes.data.repo.NotesRepository
import com.example.fucknotes.data.repo.SettingsRepository
import com.example.fucknotes.drive.DriveAuth
import com.example.fucknotes.drive.DriveSync
import com.example.fucknotes.sync.OpenNotes
import com.example.fucknotes.sync.RoomLocalStore
import com.example.fucknotes.sync.SyncService
import com.example.fucknotes.ui.editor.tabs.OpenTabs
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.memory.MemoryCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Manual dependency container. The app is small enough that a service locator beats pulling in a
 * DI framework, and it keeps the KSP round short.
 */
object ServiceLocator {

    @Volatile private var repo: NotesRepository? = null
    @Volatile private var documents: DocumentRepository? = null
    @Volatile private var settings: SettingsRepository? = null
    @Volatile private var backup: BackupManager? = null
    @Volatile private var drive: DriveSync? = null
    @Volatile private var localStore: RoomLocalStore? = null
    @Volatile private var sync: SyncService? = null
    @Volatile private var awaitedMedia: StateFlow<Set<String>>? = null
    internal val openNotes = OpenNotes()
    private val persistence = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    internal fun localStore(context: Context): RoomLocalStore = localStore ?: synchronized(this) {
        localStore ?: RoomLocalStore(context.applicationContext, AppDatabase.get(context), openNotes)
            .also { localStore = it }
    }

    fun sync(context: Context): SyncService = sync ?: synchronized(this) {
        sync ?: SyncService(context.applicationContext, settings(context), localStore(context), openNotes)
            .also { sync = it }
    }

    /** Paths of pictures and recordings that notes name and that have yet to come from the account. */
    internal fun awaitedMedia(context: Context): StateFlow<Set<String>> = awaitedMedia ?: synchronized(this) {
        awaitedMedia ?: AppDatabase.get(context).syncDao().observeAwaitedPaths().map { it.toSet() }
            .stateIn(persistence, SharingStarted.WhileSubscribed(5_000), emptySet()).also { awaitedMedia = it }
    }

    fun notes(context: Context): NotesRepository = repo ?: synchronized(this) {
        repo ?: NotesRepository(AppDatabase.get(context)) { gone ->
            com.example.fucknotes.ui.editor.ink.PageInkStore.forget(context.applicationContext, gone)
        }.also { repo = it }
    }

    fun documents(context: Context): DocumentRepository = documents ?: synchronized(this) {
        documents ?: DocumentRepository(AppDatabase.get(context)).also { documents = it }
    }

    fun settings(context: Context): SettingsRepository = settings ?: synchronized(this) {
        settings ?: SettingsRepository(context.applicationContext).also { settings = it }
    }

    fun backup(context: Context): BackupManager = backup ?: synchronized(this) {
        backup ?: BackupManager(context.applicationContext, AppDatabase.get(context)).also { backup = it }
    }

    fun drive(context: Context): DriveSync = drive ?: synchronized(this) {
        drive ?: DriveSync(
            context.applicationContext, AppDatabase.get(context), notes(context), settings(context),
            DriveAuth(context.applicationContext, DriveAuth.SCOPE_DRIVE_FILE),
        ).also { drive = it }
    }

    /** Short writes that must survive a screen being popped, such as adding a notebook sheet. */
    fun persistenceScope(): CoroutineScope = persistence
}

class NotesApp : Application(), ImageLoaderFactory, Application.ActivityLifecycleCallbacks {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * One loader for every cover and attachment thumbnail: a quarter of the heap as memory cache
     * so a scrolled shelf never re-decodes, no crossfade so a tile lands painted, and no disk
     * cache because every image is already a local file.
     */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.25).build() }
        .diskCache(null)
        .crossfade(false)
        .build()

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(this)
        scope.launch {
            // Trash keeps notes for 30 days, then drops them for good. The write lock and the disk
            // belong to the shelf and the first note until then.
            delay(10_000)
            ServiceLocator.notes(this@NotesApp).purgeOldTrash()
        }
        // The tab bar outlives any screen: restore it, then keep it saved.
        OpenTabs.bind(ServiceLocator.notes(this), ServiceLocator.settings(this), scope)
    }

    override fun onActivityStarted(activity: Activity) = ServiceLocator.sync(this).activityStarted()
    override fun onActivityStopped(activity: Activity) = ServiceLocator.sync(this).activityStopped()
    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
