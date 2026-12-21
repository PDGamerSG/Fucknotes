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
        fun load(): GoogleClient? {
            val props = Properties()
            GoogleClient::class.java.getResourceAsStream("/google-desktop.properties")?.use { props.load(it) }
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

internal class GoogleOAuth(private val client: GoogleClient) {
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build()

    /** Keep the callback on loopback and require both the state and the PKCE verifier for each attempt. */
    suspend fun signIn(): GoogleToken {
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
            val query = form(
                "client_id" to client.id, "response_type" to "code", "redirect_uri" to redirect,
                "scope" to "https://www.googleapis.com/auth/drive.appdata", "state" to state,
                "code_challenge" to challenge, "code_challenge_method" to "S256",
                "access_type" to "offline", "prompt" to "consent select_account",
            )
            withContext(Dispatchers.IO) { openBrowser(URI("https://accounts.google.com/o/oauth2/v2/auth?$query")) }
            val code = withTimeoutOrNull(180_000) { callback.await() }
                ?: throw RemoteStore.SignInRequired("Google sign-in was canceled or timed out.")
            return exchange("grant_type" to "authorization_code", "code" to code,
                "redirect_uri" to redirect, "code_verifier" to verifier)
        } finally {
            server.stop(0)
        }
    }

    suspend fun refresh(token: String): GoogleToken = exchange("grant_type" to "refresh_token", "refresh_token" to token)

    private suspend fun exchange(vararg fields: Pair<String, String>): GoogleToken {
        val request = HttpRequest.newBuilder(URI("https://oauth2.googleapis.com/token"))
            .timeout(Duration.ofSeconds(30)).header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(form("client_id" to client.id, "client_secret" to client.secret, *fields)))
            .build()
        val reply = runInterruptible(Dispatchers.IO) { http.send(request, HttpResponse.BodyHandlers.ofString()) }
        if (reply.statusCode() !in 200..299) {
            if (reply.statusCode() in 400..401) throw RemoteStore.SignInRequired("Sign in to Google again.")
            throw java.io.IOException("Google sign-in is temporarily unavailable.")
        }
        return desktopJson.decodeFromString<GoogleToken>(reply.body())
    }
}

internal class GoogleTokens(
    private val oauth: GoogleOAuth,
    private var refresh: String,
    initial: GoogleToken? = null,
) : DriveRemote.Tokens {
    private val lock = Mutex()
    private var access = initial?.access.orEmpty()
    private var expires = initial?.let { System.currentTimeMillis() + it.lifetime * 1000 } ?: 0
    var saveRefresh: (String) -> Unit = {}

    override suspend fun token(forceRefresh: Boolean): String = lock.withLock {
        val now = System.currentTimeMillis()
        if (forceRefresh || now >= expires - 30_000L) {
            val token = oauth.refresh(refresh)
            token.refresh?.takeIf { it != refresh }?.let {
                withContext(Dispatchers.IO) { saveRefresh(it) }
                refresh = it
            }
            access = token.access
            expires = now + token.lifetime * 1000
        }
        access
    }
}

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
