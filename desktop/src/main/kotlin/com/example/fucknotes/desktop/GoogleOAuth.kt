package com.example.fucknotes.desktop

import com.example.fucknotes.sync.DriveRemote
import com.example.fucknotes.sync.RemoteStore
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.awt.Desktop
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.util.Base64
import java.util.Properties

internal data class GoogleClient(val id: String, val secret: String) {
    companion object {
        /** The client built into the app, or else the one its owner put into the data folder. */
        fun load(root: Path): GoogleClient? {
            GoogleClient::class.java.getResourceAsStream("/google-desktop.properties")?.use(::read)?.let { return it }
            // Notepad likes to add an ending of its own.
            return listOf("google-desktop.properties", "google-desktop.properties.txt").map(root::resolve).filter(Files::isRegularFile)
                .firstNotNullOfOrNull { file -> runCatching { Files.newInputStream(file).use(::read) }.getOrNull() }
        }

        internal fun read(source: InputStream): GoogleClient? {
            val props = Properties().apply { load(source.reader().readText().removePrefix("\uFEFF").reader()) }
            val id = props.getProperty("clientId").orEmpty().trim()
            val secret = props.getProperty("clientSecret").orEmpty().trim()
            return if (id.isBlank() || secret.isBlank()) null else GoogleClient(id, secret)
        }
    }
}

@Serializable
internal data class GoogleToken(
    @SerialName("access_token") val access: String,
    @SerialName("refresh_token") val refresh: String? = null,
    @SerialName("expires_in") val lifetime: Long = 3600,
)

internal const val RECONNECT_PROMPT = "Sign in again to keep syncing"

@Serializable
private data class GoogleTokenError(val error: String)

internal class GoogleOAuth(
    private val client: GoogleClient,
    private val tokenEndpoint: URI = URI("https://oauth2.googleapis.com/token"),
    private val launchBrowser: (URI) -> Unit = ::openBrowser,
) {
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build()

    /** Keep the callback on loopback and require both the state and the PKCE verifier for each attempt. */
    suspend fun signIn(email: String? = null): GoogleToken {
        val state = randomCode()
        val verifier = randomCode()
        val challenge = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        val callback = CompletableDeferred<String?>()
        val server = withContext(Dispatchers.IO) {
            HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                createContext("/oauth") { exchange ->
                    val parameters = runCatching { decodeQuery(exchange.requestURI.rawQuery.orEmpty()) }.getOrDefault(emptyMap())
                    val received = parameters["state"]
                    val valid = exchange.requestMethod == "GET" && exchange.requestURI.path == "/oauth" &&
                        received != null && MessageDigest.isEqual(state.toByteArray(), received.toByteArray())
                    val code = parameters["code"]?.takeIf { it.isNotBlank() }
                    val response = when {
                        !valid -> "This sign-in request is invalid. Return to Fucknotes."
                        code == null -> "Google sign-in was canceled. Return to Fucknotes to try again."
                        else -> "You can close this tab and return to Fucknotes."
                    }
                    try {
                        exchange.responseHeaders.set("Content-Type", "text/plain; charset=utf-8")
                        exchange.responseHeaders.set("Cache-Control", "no-store")
                        val bytes = response.toByteArray()
                        exchange.sendResponseHeaders(if (valid) 200 else 400, bytes.size.toLong())
                        exchange.responseBody.use { it.write(bytes) }
                    } finally {
                        exchange.close()
                        if (valid) callback.complete(code)
                    }
                }
                start()
            }
        }
        try {
            val redirect = "http://127.0.0.1:${server.address.port}/oauth"
            val parameters = listOf(
                "client_id" to client.id, "response_type" to "code", "redirect_uri" to redirect,
                "scope" to "https://www.googleapis.com/auth/drive.appdata", "state" to state,
                "code_challenge" to challenge, "code_challenge_method" to "S256",
                "access_type" to "offline", "prompt" to (if (email == null) "consent select_account" else "consent"),
            ) + listOfNotNull(email?.let { "login_hint" to it })
            val query = form(*parameters.toTypedArray())
            withContext(Dispatchers.IO) { launchBrowser(URI("https://accounts.google.com/o/oauth2/v2/auth?$query")) }
            val code = withTimeoutOrNull(180_000) { callback.await() }
                ?: throw RemoteStore.SignInRequired("Google sign-in was canceled or timed out.")
            return exchange("authorization_code", "code" to code,
                "redirect_uri" to redirect, "code_verifier" to verifier)
        } finally {
            server.stop(0)
        }
    }

    suspend fun refresh(token: String): GoogleToken = exchange("refresh_token", "refresh_token" to token)

    private suspend fun exchange(grantType: String, vararg fields: Pair<String, String>): GoogleToken {
        val body = form("client_id" to client.id, "client_secret" to client.secret, "grant_type" to grantType, *fields)
        val request = HttpRequest.newBuilder(tokenEndpoint)
            .timeout(Duration.ofSeconds(30)).header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()
        val reply = try {
            runInterruptible(Dispatchers.IO) { http.send(request, HttpResponse.BodyHandlers.ofString()) }
        } catch (error: java.io.IOException) {
            // Timeouts and broken connections have types of their own here. They all mean being offline.
            throw java.net.SocketException(error.message ?: "Google could not be reached.").apply { initCause(error) }
        }
        if (reply.statusCode() !in 200..299) {
            val error = runCatching { desktopJson.decodeFromString<GoogleTokenError>(reply.body()).error }.getOrNull()
            if (grantType == "refresh_token" && error == "invalid_grant") {
                throw RemoteStore.SignInRequired(RECONNECT_PROMPT)
            }
            throw java.io.IOException("Google couldn't complete this sign-in.")
        }
        return desktopJson.decodeFromString<GoogleToken>(reply.body())
    }
}

internal class GoogleTokens(
    private val refreshAccess: suspend (String) -> GoogleToken,
    private var refresh: String?,
    initial: GoogleToken? = null,
    private val saveRefresh: (String) -> Unit,
) : DriveRemote.Tokens {
    private val lock = Mutex()
    private var access = initial?.access.orEmpty()
    private var expires = initial?.let { System.currentTimeMillis() + it.lifetime * 1000 } ?: 0

    override suspend fun token(forceRefresh: Boolean): String = lock.withLock {
        val current = refresh ?: throw RemoteStore.SignInRequired(RECONNECT_PROMPT)
        val now = System.currentTimeMillis()
        if (forceRefresh || now >= expires - 30_000L) {
            val token = try {
                refreshAccess(current)
            } catch (e: RemoteStore.SignInRequired) {
                // Polling may continue while the owner reads their notes. Wait for consent before asking Google again.
                refresh = null
                access = ""
                expires = 0
                throw e
            }
            token.refresh?.takeIf { it != current }?.let {
                withContext(Dispatchers.IO) { saveRefresh(it) }
                refresh = it
            }
            access = token.access
            expires = now + token.lifetime * 1000
        }
        access
    }

    /** Replace the credentials behind the existing Drive client after the account has been verified. */
    suspend fun resume(grant: GoogleToken) = lock.withLock {
        val replacement = requireRefresh(grant)
        withContext(Dispatchers.IO) { saveRefresh(replacement) }
        refresh = replacement
        access = grant.access
        expires = System.currentTimeMillis() + grant.lifetime * 1000
    }
}

internal fun requireRefresh(grant: GoogleToken): String = grant.refresh?.takeIf { it.isNotBlank() }
    ?: throw RemoteStore.SignInRequired("Google did not grant offline access. Try signing in again.")

private val secureRandom = SecureRandom()

private fun randomCode(): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(secureRandom::nextBytes))

private fun form(vararg fields: Pair<String, String>) = fields.joinToString("&") { (key, value) ->
    "${URLEncoder.encode(key, Charsets.UTF_8)}=${URLEncoder.encode(value, Charsets.UTF_8)}"
}

private fun decodeQuery(query: String) = query.split('&').associate { part ->
    URLDecoder.decode(part.substringBefore('='), Charsets.UTF_8) to
        URLDecoder.decode(part.substringAfter('=', ""), Charsets.UTF_8)
}

private fun openBrowser(uri: URI) {
    if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
        Desktop.getDesktop().browse(uri)
    } else if (platform == "linux") {
        ProcessBuilder("xdg-open", uri.toASCIIString()).start()
    } else {
        throw RemoteStore.SignInRequired("Open a default browser to continue with Google.")
    }
}
