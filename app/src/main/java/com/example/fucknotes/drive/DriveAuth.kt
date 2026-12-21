package com.example.fucknotes.drive

import android.accounts.Account
import android.app.PendingIntent
import com.google.android.gms.auth.GoogleAuthUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ResolvableApiException
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.tasks.await

internal interface DriveAuthorization {
    suspend fun request(email: String): DriveAuth.Access
    fun fromConsent(data: Intent?): String?
    suspend fun token(forceRefresh: Boolean, email: String): String
    fun forget(): String?
}

/**
 * The Google account's permission to touch Drive, through Play services.
 *
 * Each feature asks for its own Drive scope. The first request shows Google's account and consent
 * sheet through a [PendingIntent]. Later requests for the same account can use the existing grant.
 * Tokens are held in memory and bound to an account by the caller.
 *
 * Needs an Android OAuth client for this package and signing key in the Google Cloud project;
 * see docs/drive-sync.md.
 */
internal class DriveAuth(private val context: Context, private val scope: String) : DriveAuthorization {

    sealed class Access {
        data class Granted(val token: String) : Access()
        data class NeedsConsent(val intent: PendingIntent) : Access()
    }

    class ConsentRequiredException(val intent: PendingIntent) : Exception("Google Drive needs the account's permission")

    @Volatile private var cached: String? = null

    private val client get() = Identity.getAuthorizationClient(context)

    /** Asks Play services; silent when the account already agreed, otherwise a sheet to show. */
    override suspend fun request(email: String): Access {
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(scope)))
        if ('@' in email) request.setAccount(Account(email, GoogleAuthUtil.GOOGLE_ACCOUNT_TYPE))
        val result = try {
            client.authorize(request.build()).await()
        } catch (error: ResolvableApiException) {
            return Access.NeedsConsent(error.resolution)
        }
        val intent = result.pendingIntent
        if (result.hasResolution() && intent != null) return Access.NeedsConsent(intent)
        val token = result.accessToken ?: throw IllegalStateException("Google returned no access token")
        cached = token
        return Access.Granted(token)
    }

    /** The token from the consent sheet's result, or null when the user backed out. */
    override fun fromConsent(data: Intent?): String? = data?.let {
        client.getAuthorizationResultFromIntent(it).accessToken
    }?.also { cached = it }

    /** A token for a call; throws [ConsentRequiredException] when a sheet would be needed. */
    override suspend fun token(forceRefresh: Boolean, email: String): String {
        if (!forceRefresh) cached?.let { return it }
        // Play services also caches the rejected token. Dropping only our copy can retry the same 401.
        forget()?.let { token ->
            withContext(Dispatchers.IO) { GoogleAuthUtil.clearToken(context, token) }
        }
        return when (val access = request(email)) {
            is Access.Granted -> access.token
            is Access.NeedsConsent -> throw ConsentRequiredException(access.intent)
        }
    }

    override fun forget(): String? = cached.also { cached = null }

    companion object {
        const val SCOPE_DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"
        const val SCOPE_APP_DATA = "https://www.googleapis.com/auth/drive.appdata"
    }
}
