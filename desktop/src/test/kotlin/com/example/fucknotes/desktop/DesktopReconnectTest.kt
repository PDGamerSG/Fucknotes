package com.example.fucknotes.desktop

import com.example.fucknotes.sync.StateHash
import com.example.fucknotes.sync.Ancestor
import com.example.fucknotes.sync.Base
import com.example.fucknotes.sync.NoteDoc
import com.example.fucknotes.sync.RemoteStore
import com.example.fucknotes.sync.sha256
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLDecoder
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

class DesktopReconnectTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun expiredConsentKeepsTheLibraryAndOnlyResumesForTheConnectedAccount() = runBlocking {
        val root = temp.newFolder().toPath()
        val owner = "owner@example.test"
        val other = "other@example.test"
        val account = RemoteStore.Account(owner, "Owner")
        val accountFile = root.resolve("account.json")
        val profile = desktopJson.encodeToString(SavedAccount(owner, account.name, inKeyring = false))
        Files.writeString(accountFile, profile)
        val credentialDir = Files.createDirectory(root.resolve("credentials"))
        val id = sha256(root.toAbsolutePath().normalize().toString() + "\n" + owner)
        val credential = Files.writeString(credentialDir.resolve("refresh-$id"), "expired-grant")
        val refreshRequests = AtomicInteger()

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/token") { exchange ->
            val form = fields(exchange.requestBody.bufferedReader().use { it.readText() })
            val answer = when (form["grant_type"]) {
                "refresh_token" -> {
                    refreshRequests.incrementAndGet()
                    when (form["refresh_token"]) {
                        "expired-grant" -> 400 to """{"error":"invalid_grant","error_description":"Token has expired."}"""
                        "owner-renewal" -> 200 to """{"access_token":"owner-refreshed"}"""
                        else -> 400 to """{"error":"unexpected_refresh_token"}"""
                    }
                }
                "authorization_code" -> when (val code = form["code"]) {
                    "owner", "other" -> 200 to """{"access_token":"$code-access","refresh_token":"$code-renewal"}"""
                    else -> 400 to """{"error":"unexpected_code"}"""
                }
                else -> 400 to """{"error":"unexpected_grant_type"}"""
            }
            val bytes = answer.second.toByteArray()
            exchange.sendResponseHeaders(answer.first, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val config = GoogleClient("fixture-client", "fixture-secret")
            val tokenEndpoint = URI("http://127.0.0.1:${server.address.port}/token")
            var selection = "other"
            val oauth = GoogleOAuth(config, tokenEndpoint) { authorizationUrl ->
                val query = fields(authorizationUrl.rawQuery)
                assertEquals(owner, query["login_hint"])
                assertEquals("consent", query["prompt"])
                val callback = URI("${query.getValue("redirect_uri")}?state=${query.getValue("state")}&code=$selection")
                callback.toURL().openStream().use { it.readBytes() }
            }
            val sessions = DesktopSessions(root, config, oauth, driveAccount = { tokens ->
                when (tokens.token(false)) {
                    "owner-access" -> account
                    "other-access" -> RemoteStore.Account(other, "Other")
                    else -> error("Unexpected access token")
                }
            }, env = { null })

            val session = checkNotNull(sessions.restore())
            val tokens = checkNotNull(session.tokens)
            val note = NoteDoc("saved", title = "Available offline", body = "Keep this note")
            val base = Base("remote-revision", listOf(Ancestor("parent-revision", StateHash("", ""))), note.hash())
            assertTrue(session.store.apply(note, base, null))
            val bookkeeping = session.store.items()

            val expired = runCatching { tokens.token(forceRefresh = true) }.exceptionOrNull()
            assertTrue(expired is RemoteStore.SignInRequired)
            assertEquals(RECONNECT_PROMPT, expired?.message)
            assertTrue(runCatching { tokens.token(false) }.exceptionOrNull() is RemoteStore.SignInRequired)
            assertEquals("The poll loop waits for fresh consent", 1, refreshRequests.get())
            assertEquals(account, session.account)
            assertEquals(note, session.store.load(com.example.fucknotes.sync.Kind.NOTE, note.uid)?.doc)
            assertEquals(bookkeeping, session.store.items())

            val mismatch = runCatching { sessions.reconnect(session) }.exceptionOrNull()
            assertTrue(mismatch is RemoteStore.SignInRequired)
            assertTrue(mismatch?.message.orEmpty().contains("$owner is connected"))
            assertTrue(mismatch?.message.orEmpty().contains(other))
            assertEquals("expired-grant", Files.readString(credential))
            assertEquals(profile, Files.readString(accountFile))
            assertTrue(runCatching { tokens.token(false) }.exceptionOrNull() is RemoteStore.SignInRequired)
            assertFalse(Files.exists(root.resolve("libraries").resolve(sha256(other))))

            selection = "owner"
            sessions.reconnect(session)
            assertEquals("owner-access", tokens.token(false))
            assertEquals("owner-renewal", Files.readString(credential))
            assertEquals(account, session.account)
            assertEquals(bookkeeping, session.store.items())

            val reopened = checkNotNull(sessions.restore())
            assertEquals(session.device.id, reopened.device.id)
            assertEquals(session.cache, reopened.cache)
            assertEquals(account, reopened.account)
            assertEquals(note, reopened.store.load(com.example.fucknotes.sync.Kind.NOTE, note.uid)?.doc)
            assertEquals(bookkeeping, reopened.store.items())
            assertEquals("owner-refreshed", checkNotNull(reopened.tokens).token(false))
            assertEquals(2, refreshRequests.get())
        } finally {
            server.stop(0)
        }
    }

    private fun fields(encoded: String) = encoded.split('&').associate {
        URLDecoder.decode(it.substringBefore('='), Charsets.UTF_8) to
            URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8)
    }
}
