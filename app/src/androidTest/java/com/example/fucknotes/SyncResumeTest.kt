package com.example.fucknotes

import android.app.PendingIntent
import android.content.Intent
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fucknotes.data.db.AppDatabase
import com.example.fucknotes.data.model.NoteType
import com.example.fucknotes.data.repo.NotesRepository
import com.example.fucknotes.data.repo.SettingsRepository
import com.example.fucknotes.drive.DriveAuth
import com.example.fucknotes.drive.DriveAuthorization
import com.example.fucknotes.sync.Ancestor
import com.example.fucknotes.sync.Base
import com.example.fucknotes.sync.DriveRemote
import com.example.fucknotes.sync.OpenNotes
import com.example.fucknotes.sync.RemoteStore
import com.example.fucknotes.sync.RoomLocalStore
import com.example.fucknotes.sync.StateHash
import com.example.fucknotes.sync.SyncService
import com.example.fucknotes.sync.SyncSessionEngine
import com.example.fucknotes.sync.SyncStatus
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SyncResumeTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val consent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
    )

    @Test fun resumesSameAccountAfterInvalidGrant() = runBlocking {
        exerciseResume(IllegalStateException("Token refresh failed", IllegalArgumentException("invalid_grant")))
    }

    @Test fun resumesSameAccountWhenPlayServicesRequiresSignIn() = runBlocking {
        exerciseResume(ApiException(Status(CommonStatusCodes.SIGN_IN_REQUIRED)))
    }

    @Test fun resumesSameAccountWhenAndroidReturnsAConsentResolution() = runBlocking {
        exerciseResume(DriveAuth.ConsentRequiredException(consent))
    }

    @Test fun lateConsentAfterRecreationStillChecksTheSavedAccount() = runBlocking {
        exerciseResume(DriveAuth.ConsentRequiredException(consent), consentBeforeStart = true)
    }

    private suspend fun exerciseResume(expiry: Exception, consentBeforeStart: Boolean = false) = withTimeout(10_000) {
        val prefsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val file = File.createTempFile("sync-resume", ".preferences_pb", context.cacheDir)
        val settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = prefsScope) { file })
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .setDriver(BundledSQLiteDriver()).build()
        try {
            settings.setSyncEmail(OWNER)
            settings.setSyncOwner("google:$OWNER")
            val openNotes = OpenNotes()
            val local = RoomLocalStore(context, db, openNotes)
            val repo = NotesRepository(db)
            val id = repo.createNote(NoteType.TEXT, null, "Local note")
            val removed = repo.createNote(NoteType.TEXT, null, "Deleted note")
            local.items().forEach {
                val doc = checkNotNull(local.load(it.kind, it.uid))
                local.markSynced(it.kind, it.uid, doc.stamp, Base("base-${it.uid}", listOf(Ancestor("ancestor", StateHash("", ""))), doc.doc.hash()))
            }
            repo.deleteForever(listOf(removed))
            val bookkeeping = db.syncDao().items().toSet()
            val auth = ExpiredAuthorization(expiry)
            val tokenFailure = CompletableDeferred<RemoteStore.SignInRequired>()
            val engineStatus = MutableStateFlow(SyncStatus(SyncStatus.Phase.IDLE, lastSyncAt = 50))
            val usedToken = CompletableDeferred<String>()
            var engineCount = 0
            val service = SyncService(
                context, settings, local, openNotes, auth,
                remoteFor = { tokens, url ->
                    object : RemoteStore by DriveRemote(tokens, url) {
                        override suspend fun account() = RemoteStore.Account(tokens.token(false), "Test account")

                        override suspend fun list(): RemoteStore.Listing {
                            usedToken.complete(tokens.token(true))
                            return RemoteStore.Listing(emptyList(), "cursor")
                        }
                    }
                },
                engineFor = { _, remote, _ ->
                    engineCount++
                    SyncSessionEngine(engineStatus, MutableStateFlow(emptyList()), run = {
                        try {
                            remote.list()
                            engineStatus.value = SyncStatus(SyncStatus.Phase.IDLE, lastSyncAt = 100)
                            awaitCancellation()
                        } catch (error: RemoteStore.SignInRequired) {
                            tokenFailure.complete(error)
                            throw error
                        }
                    }, syncOnce = { error("Manual sync must wait for consent") }, removeDevice = {})
                },
            )

            try {
                if (consentBeforeStart) {
                    service.finishSignIn(Intent().putExtra("account", OTHER))
                    val warning = checkNotNull(service.message.first { it != null })
                    assertTrue(warning.contains("Sync is connected to $OWNER"))
                    assertEquals(OWNER, settings.syncAccount().email)
                    assertEquals(bookkeeping, db.syncDao().items().toSet())
                }
                withContext(Dispatchers.Main) { service.activityStarted() }
                if (!consentBeforeStart) assertSame(expiry, tokenFailure.await().cause)
                val paused = service.status.first { it.phase == SyncStatus.Phase.SIGN_IN }
                assertEquals("Sign in again to keep syncing", paused.message)
                assertEquals(50L, paused.lastSyncAt)
                assertEquals(OWNER, service.email.value)
                if (!consentBeforeStart) assertNull(service.message.value)
                repo.rename(id, "Edited while paused")

                suspend fun requestConsent() {
                    val requested = CompletableDeferred<PendingIntent>()
                    service.signIn { requested.complete(it) }
                    assertEquals(consent, requested.await())
                    assertEquals(OWNER, auth.requestedEmail)
                }

                requestConsent()
                service.finishSignIn(null)

                requestConsent()
                service.finishSignIn(Intent().putExtra("account", OTHER))
                val warning = checkNotNull(service.message.first { it != null })
                assertTrue(warning.contains("Sync is connected to $OWNER"))
                assertTrue(warning.contains(OTHER))
                assertEquals(SyncStatus.Phase.SIGN_IN, service.status.value.phase)
                assertEquals(OWNER, service.email.value)
                assertEquals(OWNER, settings.syncAccount().email)
                assertEquals(bookkeeping, db.syncDao().items().toSet())
                assertNull(auth.cached)
                assertFalse(usedToken.isCompleted)

                requestConsent()
                service.finishSignIn(Intent().putExtra("account", OWNER.uppercase()))
                assertEquals(OWNER.uppercase(), usedToken.await())
                service.status.first { it.phase == SyncStatus.Phase.IDLE && it.lastSyncAt == 100L }
                assertEquals(1, engineCount)
                assertEquals(OWNER, service.email.value)
                assertEquals(OWNER, settings.syncAccount().email)
                assertEquals("google:$OWNER", settings.syncAccount().baseOwner)
                assertEquals(bookkeeping, db.syncDao().items().toSet())
                assertEquals("Edited while paused", repo.getNote(id)?.title)
                assertNull(service.message.value)
            } finally {
                withContext(Dispatchers.Main) {
                    service.signOut()
                    service.activityStopped()
                }
                service.email.first { it == null }
            }
        } finally {
            db.close()
            prefsScope.cancel()
            file.delete()
        }
    }

    private inner class ExpiredAuthorization(private val expiry: Exception) : DriveAuthorization {
        var requestedEmail: String? = null
            private set
        @Volatile var cached: String? = null
            private set

        override suspend fun request(email: String): DriveAuth.Access {
            requestedEmail = email
            return DriveAuth.Access.NeedsConsent(consent)
        }

        override fun fromConsent(data: Intent?): String? =
            data?.getStringExtra("account").also { cached = it }

        override suspend fun token(forceRefresh: Boolean, email: String): String = cached ?: throw expiry

        override fun forget(): String? = cached.also { cached = null }
    }

    private companion object {
        const val OWNER = "owner@example.test"
        const val OTHER = "other@example.test"
    }
}
