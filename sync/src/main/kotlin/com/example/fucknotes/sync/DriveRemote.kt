package com.example.fucknotes.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.net.URLEncoder
import java.time.Instant
import java.util.UUID
import javax.net.ssl.SSLException

/**
 * The account's hidden app folder in Google Drive, over the plain REST API.
 *
 * Needs a token for the `drive.appdata` scope, which shows the app its own folder and nothing else
 * in the user's Drive. Connections are left open between calls: the poll that runs every few
 * seconds then costs one round trip instead of a new TLS handshake.
 */
class DriveRemote(
    private val tokens: Tokens,
    private val baseUrl: String = "https://www.googleapis.com",
) : RemoteStore {

    fun interface Tokens { suspend fun token(forceRefresh: Boolean): String }

    class HttpException(val status: Int, val reason: String, message: String) : IOException(message)

    @Serializable private data class DriveFile(val id: String, val name: String = "", val description: String = "") {
        fun toRemote() = RemoteStore.RemoteFile(id, name, description)
    }
    @Serializable private data class FileList(val files: List<DriveFile> = emptyList(), val nextPageToken: String? = null)
    @Serializable private data class Change(val fileId: String? = null, val removed: Boolean = false, val file: DriveFile? = null)
    @Serializable private data class ChangeList(
        val changes: List<Change> = emptyList(), val nextPageToken: String? = null, val newStartPageToken: String? = null,
    )
    @Serializable private data class StartToken(val startPageToken: String)

    /** Server time minus this device's time, from the last answer's Date header. */
    @Volatile private var clockOffset = 0L

    override fun serverNow(): Long = System.currentTimeMillis() + clockOffset

    override suspend fun account(): RemoteStore.Account {
        val user = json.parseToJsonElement(text("GET", "/drive/v3/about?fields=user(displayName,emailAddress)")).jsonObject["user"]!!.jsonObject
        return RemoteStore.Account(
            email = user["emailAddress"]?.jsonPrimitive?.content.orEmpty(),
            name = user["displayName"]?.jsonPrimitive?.content.orEmpty(),
        )
    }

    override suspend fun list(): RemoteStore.Listing {
        val cursor = json.decodeFromString<StartToken>(text("GET", "/drive/v3/changes/startPageToken?spaces=$SPACE")).startPageToken
        val files = mutableListOf<RemoteStore.RemoteFile>()
        var page: String? = null
        do {
            val next = page?.let { "&pageToken=${enc(it)}" }.orEmpty()
            val list = json.decodeFromString<FileList>(
                text("GET", "/drive/v3/files?spaces=$SPACE&pageSize=1000&fields=nextPageToken,files($FIELDS)$next")
            )
            list.files.mapTo(files) { it.toRemote() }
            page = list.nextPageToken
        } while (page != null)
        return RemoteStore.Listing(files, cursor)
    }

    /**
     * The change feed is complete but runs about three seconds late; a listing shows a new file at
     * once but says nothing of deletions. Asked together, they cost one round trip of waiting.
     */
    override suspend fun changesSince(cursor: String): RemoteStore.Delta = coroutineScope {
        val recent = async { createdSince(serverNow() - RECENT_MS) }
        val delta = feedSince(cursor)
        val known = delta.changed.mapTo(HashSet()) { it.id } + delta.removedIds
        delta.copy(changed = delta.changed + recent.await().filter { it.id !in known })
    }

    private suspend fun createdSince(time: Long): List<RemoteStore.RemoteFile> {
        val query = enc("createdTime > '${Instant.ofEpochMilli(time)}'")
        return json.decodeFromString<FileList>(
            text("GET", "/drive/v3/files?spaces=$SPACE&pageSize=100&orderBy=createdTime%20desc&q=$query&fields=files($FIELDS)")
        ).files.map { it.toRemote() }
    }

    private suspend fun feedSince(cursor: String): RemoteStore.Delta {
        val changed = LinkedHashMap<String, RemoteStore.RemoteFile>()
        val removed = LinkedHashSet<String>()
        var page = cursor
        while (true) {
            val list = json.decodeFromString<ChangeList>(
                text(
                    "GET", "/drive/v3/changes?spaces=$SPACE&pageSize=1000&includeRemoved=true&restrictToMyDrive=false" +
                        "&fields=nextPageToken,newStartPageToken,changes(fileId,removed,file($FIELDS))&pageToken=${enc(page)}",
                )
            )
            for (change in list.changes) {
                val id = change.fileId ?: continue
                if (change.removed || change.file == null) { removed += id; changed -= id }
                else { changed[id] = change.file.toRemote(); removed -= id }
            }
            page = list.nextPageToken ?: return RemoteStore.Delta(changed.values.toList(), removed.toList(), list.newStartPageToken ?: page)
        }
    }

    /** Metadata and bytes in one request; versions and device entries are small. */
    override suspend fun create(name: String, content: ByteArray, description: String): RemoteStore.RemoteFile {
        if (content.size > MULTIPART_LIMIT) return resumable(name, description, content.size.toLong()) { ByteArrayInputStream(content) }
        val boundary = "fucknotes-${UUID.randomUUID()}"
        val head = "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n${metadata(name, description)}\r\n" +
            "--$boundary\r\nContent-Type: $BINARY\r\n\r\n"
        val body = head.toByteArray() + content + "\r\n--$boundary--\r\n".toByteArray()
        return file(
            text("POST", "/upload/drive/v3/files?uploadType=multipart&fields=$FIELDS", body, "multipart/related; boundary=$boundary")
        )
    }

    override suspend fun create(name: String, content: File): RemoteStore.RemoteFile =
        if (content.length() <= MULTIPART_LIMIT) create(name, withContext(Dispatchers.IO) { content.readBytes() })
        else resumable(name, "", content.length()) { content.inputStream() }

    private suspend fun resumable(name: String, description: String, size: Long, open: () -> InputStream): RemoteStore.RemoteFile {
        val location = call(
            "POST", "$baseUrl/upload/drive/v3/files?uploadType=resumable&fields=$FIELDS",
            metadata(name, description).toByteArray(), JSON, mapOf("X-Upload-Content-Type" to BINARY, "X-Upload-Content-Length" to "$size"),
        ) { it.getHeaderField("Location") } ?: throw IOException("Drive gave no upload address")
        return withContext(Dispatchers.IO) {
            val connection = open(location, "PUT", UPLOAD_TIMEOUT_MS).apply {
                doOutput = true
                setRequestProperty("Content-Type", BINARY)
                setFixedLengthStreamingMode(size)
            }
            connection.outputStream.use { out -> open().use { it.copyTo(out, 256 * 1024) } }
            if (connection.status() !in 200..299) throw failure(connection)
            file(connection.answer().use { it.readBytes() }.decodeToString())
        }
    }

    override suspend fun describe(id: String, description: String) {
        val body = buildJsonObject { put("description", description) }.toString().toByteArray()
        try {
            text("PATCH", "/drive/v3/files/${enc(id)}?fields=id", body, JSON)
        } catch (error: HttpException) {
            throw if (error.status == 404) RemoteStore.Missing(id) else error
        }
    }

    override suspend fun read(id: String): ByteArray = download(id) { it.readBytes() }

    override suspend fun read(id: String, to: File) {
        download(id) { input -> to.outputStream().use { input.copyTo(it, 256 * 1024) } }
    }

    private suspend fun <T> download(id: String, take: (InputStream) -> T): T = try {
        call("GET", "$baseUrl/drive/v3/files/${enc(id)}?alt=media", timeout = UPLOAD_TIMEOUT_MS) { it.answer().use(take) }
    } catch (error: HttpException) {
        throw if (error.status == 404) RemoteStore.Missing(id) else error
    }

    override suspend fun delete(id: String) {
        try {
            call("DELETE", "$baseUrl/drive/v3/files/${enc(id)}") { }
        } catch (error: HttpException) {
            if (error.status != 404) throw error
        }
    }

    // ---- plumbing --------------------------------------------------------------------------------

    private suspend fun text(method: String, path: String, body: ByteArray? = null, type: String? = null): String =
        call(method, baseUrl + path, body, type) { connection -> connection.answer().use { it.readBytes() }.decodeToString() }

    /** One request. A stale token is renewed once; a busy server is asked again a little later. */
    private suspend fun <T> call(
        method: String, url: String, body: ByteArray? = null, type: String? = null,
        headers: Map<String, String> = emptyMap(), timeout: Int = READ_TIMEOUT_MS, take: (HttpURLConnection) -> T,
    ): T {
        var renewed = false
        var tries = 0
        while (true) {
            val token = tokens.token(forceRefresh = renewed && tries == 0)
            try {
                return withContext(Dispatchers.IO) {
                    val connection = open(url, method, timeout)
                    connection.setRequestProperty("Authorization", "Bearer $token")
                    headers.forEach(connection::setRequestProperty)
                    if (body != null) {
                        connection.doOutput = true
                        type?.let { connection.setRequestProperty("Content-Type", it) }
                        connection.setFixedLengthStreamingMode(body.size)
                        connection.outputStream.use { it.write(body) }
                    }
                    val status = connection.status()
                    connection.date.takeIf { it > 0 }?.let { clockOffset = it - System.currentTimeMillis() }
                    if (status !in 200..299) throw failure(connection)
                    take(connection)
                }
            } catch (error: HttpException) {
                when {
                    error.status == 401 && !renewed -> renewed = true
                    error.status == 401 -> throw RemoteStore.SignInRequired("Sign in with Google again", error)
                    error.isTemporary && ++tries <= MAX_RETRIES -> delay(500L shl tries)
                    else -> throw error
                }
            }
        }
    }

    /**
     * A connection that breaks off in the middle is told in many ways, some of them a bare IOException.
     * It means the same as having no network, and must not be taken for a failing disk either.
     */
    private inline fun <T> online(block: () -> T): T = try {
        block()
    } catch (error: IOException) {
        throw if (error is SocketException || error is SocketTimeoutException || error is UnknownHostException || error is SSLException) error
        else SocketException(error.message ?: "The connection broke off").apply { initCause(error) }
    }

    private fun HttpURLConnection.status(): Int = online { responseCode }

    private fun HttpURLConnection.answer(): InputStream = object : FilterInputStream(online { inputStream }) {
        override fun read(): Int = online { `in`.read() }
        override fun read(b: ByteArray, off: Int, len: Int): Int = online { `in`.read(b, off, len) }
    }

    private val HttpException.isTemporary: Boolean
        get() = status == 429 || status >= 500 || (status == 403 && reason in setOf("rateLimitExceeded", "userRateLimitExceeded"))

    private fun open(url: String, method: String, timeout: Int): HttpURLConnection =
        (URI(url).toURL().openConnection() as HttpURLConnection).apply {
            // Desktop Java refuses PATCH; Google takes it this way on every platform.
            requestMethod = if (method == "PATCH") "POST" else method
            if (method == "PATCH") setRequestProperty("X-HTTP-Method-Override", "PATCH")
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = timeout
            setRequestProperty("Accept", "application/json")
        }

    private fun failure(connection: HttpURLConnection): HttpException {
        val status = connection.status()
        val answer = connection.errorStream?.use { it.readBytes() }?.decodeToString().orEmpty()
        val error = runCatching { json.parseToJsonElement(answer).jsonObject["error"]!!.jsonObject }.getOrNull()
        val reason = runCatching { (error!!["errors"] as JsonArray).jsonArray[0].jsonObject["reason"]!!.jsonPrimitive.content }.getOrDefault("")
        val message = when (reason) {
            "storageQuotaExceeded" -> "Your Google Drive is full. Free up space to keep syncing."
            "accessNotConfigured" -> "The Google Drive API is off for this app's Google project."
            else -> (error?.get("message") as? JsonPrimitive)?.content ?: "Google Drive answered $status"
        }
        return HttpException(status, reason, message)
    }

    private fun metadata(name: String, description: String) = buildJsonObject {
        put("name", name)
        put("parents", JsonArray(listOf(JsonPrimitive(SPACE))))
        if (description.isNotEmpty()) put("description", description)
    }.toString()

    private fun file(text: String) = json.decodeFromString<DriveFile>(text).toRemote()

    private companion object {
        const val SPACE = "appDataFolder"
        const val FIELDS = "id,name,description"
        const val JSON = "application/json; charset=UTF-8"
        const val BINARY = "application/octet-stream"
        /** Longer than the change feed ever lags. */
        const val RECENT_MS = 60_000L
        const val MULTIPART_LIMIT = 4 * 1024 * 1024
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
        const val UPLOAD_TIMEOUT_MS = 5 * 60_000
        const val MAX_RETRIES = 3
        val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
        fun enc(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }
}
