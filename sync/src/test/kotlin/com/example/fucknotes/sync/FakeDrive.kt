package com.example.fucknotes.sync

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.concurrent.Executors

/**
 * The part of the Drive REST API that [DriveRemote] uses, in memory, one folder per bearer token.
 * Lets real apps sync with each other on one machine without a Google account:
 * `./gradlew :sync:fakeDrive`.
 */
class FakeDrive(port: Int = 0) : AutoCloseable {
    class Stored(val id: String, var name: String, var description: String, val bytes: ByteArray, val createdAt: Long = System.currentTimeMillis())
    private class Folder {
        val files = LinkedHashMap<String, Stored>()
        /** File ids in the order they changed; the cursor is an index into it. */
        val log = mutableListOf<String>()
    }

    private val folders = HashMap<String, Folder>()
    private val uploads = HashMap<String, Pair<Folder, JsonObject>>()
    private var nextId = 0

    /** Answers the next requests that match with this status, once each. */
    val failures = java.util.concurrent.ConcurrentLinkedQueue<Pair<Regex, Int>>()
    /** Breaks the next answers that match off halfway, once each. */
    val cuts = java.util.concurrent.ConcurrentLinkedQueue<Regex>()
    /** No answer to anybody, as without a network. */
    @Volatile var unreachable = false
    /** The network goes after this many more downloads. */
    @Volatile var downloadsLeft = Int.MAX_VALUE
    val downloads = java.util.concurrent.atomic.AtomicInteger()
    @Volatile var downloadDelayMs = 0L
    @Volatile var rejectedToken: String? = null
    @Volatile var requests = 0

    // Loopback only: on a wildcard address another program can hold the same port on 127.0.0.1 and
    // answer in our place. An emulator still reaches it as 10.0.2.2.
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", port), 0).apply {
        executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
        createContext("/") { exchange -> exchange.use { runCatching { answer(it) }.onFailure { e -> e.printStackTrace(); runCatching { exchange.reply(500, "{}") } } } }
        start()
    }
    val url = "http://127.0.0.1:${server.address.port}"

    fun files(token: String): List<Stored> = synchronized(this) { folders[token]?.files?.values?.toList().orEmpty() }

    /** A file that is gone without any device having deleted it. Its bytes, to give them back. */
    fun lose(token: String, name: String): ByteArray? = synchronized(this) {
        val folder = folders[token] ?: return null
        val file = folder.files.values.firstOrNull { it.name == name } ?: return null
        folder.files.remove(file.id); folder.log += file.id
        file.bytes
    }

    override fun close() = server.stop(0)

    private fun HttpExchange.reply(status: Int, body: String) = reply(status, body.toByteArray())
    private fun HttpExchange.reply(status: Int, body: ByteArray) {
        responseHeaders.add("Content-Type", "application/json")
        sendResponseHeaders(status, if (status == 204) -1 else body.size.toLong())
        if (status != 204) responseBody.write(body)
    }

    private fun answer(exchange: HttpExchange) {
        val body = exchange.requestBody.readBytes()
        val path = exchange.requestURI.path
        val query = exchange.requestURI.rawQuery.orEmpty().split('&').filter { '=' in it }
            .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        val method = exchange.requestHeaders.getFirst("X-HTTP-Method-Override") ?: exchange.requestMethod
        if (unreachable) return // closing the exchange without an answer breaks the connection
        requests++
        failures.firstOrNull { it.first.containsMatchIn("$method $path") }?.let {
            failures.remove(it)
            return exchange.reply(it.second, """{"error":{"message":"made to fail","errors":[{"reason":"test"}]}}""")
        }
        if (downloadDelayMs > 0 && method == "GET" && path.startsWith("/drive/v3/files/")) Thread.sleep(downloadDelayMs)
        synchronized(this) {
            if (path.startsWith("/session/")) {
                val (folder, meta) = uploads.remove(path.substringAfterLast('/')) ?: return exchange.reply(404, "{}")
                return exchange.reply(200, add(folder, meta, body))
            }
            val token = exchange.requestHeaders.getFirst("Authorization")?.removePrefix("Bearer ")
            if (token.isNullOrBlank() || token == rejectedToken) return exchange.reply(401, """{"error":{"message":"Invalid Credentials"}}""")
            val folder = folders.getOrPut(token) { Folder() }
            val id = path.substringAfterLast('/')
            when {
                path == "/drive/v3/about" -> exchange.reply(200, """{"user":{"displayName":"$token","emailAddress":"$token@example.com"}}""")
                path == "/drive/v3/changes/startPageToken" -> exchange.reply(200, """{"startPageToken":"${folder.log.size}"}""")
                path == "/drive/v3/changes" -> exchange.reply(200, changes(folder, query.getValue("pageToken").toInt()))
                path == "/drive/v3/files" -> exchange.reply(200, buildJsonObject {
                    val since = query["q"]?.let { java.time.Instant.parse(it.substringAfter("'").substringBefore("'")).toEpochMilli() }
                    // Like the real one, which gives only the newest of what was made just now.
                    val shown = if (since == null) folder.files.values else
                        folder.files.values.filter { it.createdAt > since }.asReversed().take(query.getValue("pageSize").toInt())
                    put("files", buildJsonArray { shown.forEach { add(describe(it)) } })
                }.toString())
                path == "/upload/drive/v3/files" && query["uploadType"] == "resumable" -> {
                    val key = "u${nextId++}"
                    uploads[key] = folder to Json.parseToJsonElement(body.decodeToString()).jsonObject
                    exchange.responseHeaders.add("Location", "http://${exchange.requestHeaders.getFirst("Host")}/session/$key")
                    exchange.reply(200, "{}")
                }
                path == "/upload/drive/v3/files" -> {
                    val (meta, bytes) = multipart(body, exchange.requestHeaders.getFirst("Content-Type").substringAfter("boundary="))
                    exchange.reply(200, add(folder, meta, bytes))
                }
                id !in folder.files -> exchange.reply(404, """{"error":{"message":"File not found"}}""")
                method == "GET" -> {
                    val file = folder.files.getValue(id)
                    if (file.name.startsWith("blob.")) {
                        if (downloadsLeft-- <= 0) { unreachable = true; return }
                        downloads.incrementAndGet()
                    }
                    val cut = cuts.firstOrNull { it.containsMatchIn(file.name) }?.also(cuts::remove)
                    if (cut == null) exchange.reply(200, file.bytes)
                    else { exchange.sendResponseHeaders(200, file.bytes.size.toLong()); exchange.responseBody.write(file.bytes, 0, file.bytes.size / 2) }
                }
                method == "DELETE" -> { folder.files.remove(id); folder.log += id; exchange.reply(204, "") }
                method == "PATCH" -> {
                    val file = folder.files.getValue(id)
                    file.description = Json.parseToJsonElement(body.decodeToString()).jsonObject["description"]!!.jsonPrimitive.content
                    folder.log += id
                    exchange.reply(200, describe(file).toString())
                }
                else -> exchange.reply(400, "{}")
            }
        }
    }

    private fun add(folder: Folder, meta: JsonObject, bytes: ByteArray): String {
        val file = Stored("f%06d".format(nextId++), meta["name"]!!.jsonPrimitive.content, meta["description"]?.jsonPrimitive?.content.orEmpty(), bytes)
        folder.files[file.id] = file
        folder.log += file.id
        return describe(file).toString()
    }

    private fun describe(file: Stored) = buildJsonObject {
        put("id", file.id); put("name", file.name)
        if (file.description.isNotEmpty()) put("description", file.description)
    }

    /** Keeps the newest entries out of the change feed, the way the real one lags. */
    @Volatile var feedLag = 0

    private fun changes(folder: Folder, from: Int): String = buildJsonObject {
        val upTo = maxOf(from, folder.log.size - feedLag)
        put("newStartPageToken", upTo.toString())
        put("changes", buildJsonArray {
            folder.log.subList(from, upTo).distinct().forEach { id ->
                val file = folder.files[id]
                add(buildJsonObject {
                    put("fileId", JsonPrimitive(id)); put("removed", file == null)
                    file?.let { put("file", describe(it)) }
                })
            }
        })
    }.toString()

    private fun multipart(body: ByteArray, boundary: String): Pair<JsonObject, ByteArray> {
        // Latin-1 keeps one char per byte, so offsets found in the text hold for the bytes.
        val text = body.toString(Charsets.ISO_8859_1)
        val meta = text.indexOf("\r\n\r\n") + 4
        val metaEnd = text.indexOf("\r\n--$boundary", meta)
        val content = text.indexOf("\r\n\r\n", metaEnd) + 4
        return Json.parseToJsonElement(body.copyOfRange(meta, metaEnd).decodeToString()).jsonObject to
            body.copyOfRange(content, text.lastIndexOf("\r\n--$boundary--"))
    }
}

fun main(args: Array<String>) {
    val drive = FakeDrive(args.firstOrNull()?.toInt() ?: 8099)
    println("Fake Drive on ${drive.url}")
    Thread.currentThread().join()
}
