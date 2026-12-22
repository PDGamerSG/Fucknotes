package com.example.fucknotes

import android.content.Intent
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fucknotes.data.db.AppDatabase
import com.example.fucknotes.data.repo.SettingsRepository
import com.example.fucknotes.drive.DriveAuth
import com.example.fucknotes.drive.DriveAuthorization
import com.example.fucknotes.sync.OpenNotes
import com.example.fucknotes.sync.RemoteStore
import com.example.fucknotes.sync.RoomLocalStore
import com.example.fucknotes.sync.SyncFinisher
import com.example.fucknotes.sync.SyncService
import com.example.fucknotes.sync.SyncSessionEngine
import com.example.fucknotes.sync.SyncStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.SocketException

/** What was still on its way when the user left has to arrive, and nothing may run without a reason. */
@RunWith(AndroidJUnit4::class)
class LeavingTheAppTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private class Finisher : SyncFinisher {
        @Volatile var asked = false
        override fun ask() { asked = true }
        override fun drop() { asked = false }
    }

    private class Expired : DriveAuthorization {
        override suspend fun request(email: String): DriveAuth.Access = error("not here")
        override fun fromConsent(data: Intent?): String? = null
        override suspend fun token(forceRefresh: Boolean, email: String): String = "token"
        override fun forget(): String? = null
    }

    private fun test(block: suspend (service: SyncService, finisher: Finisher, passes: ArrayDeque<suspend () -> Unit>) -> Unit) = runBlocking {
        val prefs = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val file = File.createTempFile("leaving", ".preferences_pb", context.cacheDir)
        val settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = prefs) { file })
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).setDriver(BundledSQLiteDriver()).build()
        val finisher = Finisher()
        val passes = ArrayDeque<suspend () -> Unit>()
        try {
            settings.setSyncEmail("owner@example.test")
            settings.setSyncOwner("google:owner@example.test")
            val openNotes = OpenNotes()
            val service = SyncService(context, settings, RoomLocalStore(context, db, openNotes), openNotes, Expired(), engineFor = { _, _, _ ->
                SyncSessionEngine(MutableStateFlow(SyncStatus()), MutableStateFlow(emptyList()), run = { awaitCancellation() },
                    syncOnce = { passes.removeFirst()() }, removeDevice = {})
            }, finisher = finisher)
            withTimeout(20_000) { block(service, finisher, passes) }
        } finally {
            db.close()
            prefs.cancel()
            file.delete()
        }
    }

    private suspend fun SyncService.start() = withContext(Dispatchers.Main) { activityStarted() }
    private suspend fun SyncService.leave() = withContext(Dispatchers.Main) { activityStopped() }
    private suspend fun SyncService.finish() = withContext(Dispatchers.Main) { finishInBackground() }
    private suspend fun until(condition: () -> Boolean) { while (!condition()) delay(10) }

    @Test fun aPassThatGetsThroughLeavesNothingScheduled() = test { service, finisher, passes ->
        val going = CompletableDeferred<Unit>(); val done = CompletableDeferred<Unit>()
        passes += { going.complete(Unit); done.await() }
        service.start()
        service.email.let { flow -> until { flow.value != null } }
        service.leave()
        going.await()
        assertTrue("the system knows before the work begins", finisher.asked)
        done.complete(Unit)
        until { !finisher.asked }
    }

    @Test fun aLostConnectionIsTriedAgainAlsoAfterTheAppWasEnded() = test { service, finisher, passes ->
        // No activity was ever started: the system started the process for the job.
        passes += { throw SocketException("gone") }
        passes += { }
        assertTrue(service.finish())
        assertTrue(finisher.asked)
        assertFalse(service.finish())
        assertFalse(finisher.asked)
    }

    @Test fun whatOnlyTheUserCanMendIsNotTriedAgain() = test { service, _, passes ->
        passes += { throw IllegalStateException("One item could not sync") }
        assertFalse(service.finish())
        passes += { throw RemoteStore.SignInRequired("expired") }
        assertFalse(service.finish())
        assertFalse("nor asked for a token again", service.finish())
        assertTrue(passes.isEmpty())
    }

    @Test fun comingBackTakesTheWorkOver() = test { service, finisher, passes ->
        val going = CompletableDeferred<Unit>()
        passes += { going.complete(Unit); awaitCancellation() }
        service.start()
        until { service.email.value != null }
        service.leave()
        going.await()
        service.start()
        until { !finisher.asked }
        assertFalse("the open app syncs by itself", service.finish())
    }
}
