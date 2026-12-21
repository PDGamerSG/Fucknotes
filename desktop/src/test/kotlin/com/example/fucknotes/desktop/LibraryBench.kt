package com.example.fucknotes.desktop

import com.example.fucknotes.sync.sha256
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import kotlin.random.Random
import kotlin.time.measureTime

/**
 * `./gradlew :desktop:libraryBench`: how long a large library takes to open, in a JVM of its own.
 * The folder is written the way 1.3.0 wrote it, so the same numbers can be taken on old builds.
 */
fun main(args: Array<String>) = runBlocking {
    val root = Path.of(args[0])
    val notes = args.getOrNull(1)?.toInt() ?: 3000
    if (!Files.exists(root.resolve("items"))) generate(root, notes)
    val runtime = Runtime.getRuntime()
    val store: FileLocalStore
    val opened = measureTime { store = FileLocalStore(root) }
    val shown = store.index.value.notes.size
    val listed = measureTime { store.items() }
    System.gc()
    val memory = (runtime.totalMemory() - runtime.freeMemory()) / (1 shl 20)
    println("open: ${opened.inWholeMilliseconds} ms for $shown notes, sync listing: ${listed.inWholeMilliseconds} ms, heap after: $memory MB")
    store.close()
}

/** A tenth of the notes are notebooks with 0.3 to 3 MB of ink; the rest are typed. */
internal fun generate(root: Path, count: Int) {
    val random = Random(7)
    val items = Files.createDirectories(root.resolve("items"))
    fun hex(length: Int) = buildString { repeat(length) { append("0123456789abcdef"[random.nextInt(16)]) } }
    val words = "tide harbour survey bearing gauge shoreline chart reading depth morning cove signal".split(' ')
    val ink = buildString { while (length < 3_000_000) append(hex(2_000)) }
    fun text(size: Int) = buildString { while (length < size) { append(words.random(random)); append(' ') } }
    val folders = List(24) { "folder-$it" }
    val base = { """{"rev":"${hex(32)}","ancestors":[${List(random.nextInt(12)) { """{"rev":"${hex(32)}","hash":{"content":"${hex(64)}","meta":"${hex(64)}"}}""" }.joinToString(",")}],"hash":{"content":"${hex(64)}","meta":"${hex(64)}"}}""" }
    for ((i, uid) in folders.withIndex()) {
        Files.writeString(items.resolve("folder.${sha256(uid)}.json"),
            """{"base":${base()},"folder":{"uid":"$uid","name":"Folder $i"},"stamp":"s$i"}""")
    }
    for (i in 0 until count) {
        val uid = "note-$i"
        val body = if (i % 10 == 0) {
            val size = 300_000 + random.nextInt(2_700_000)
            """"type":"NOTEBOOK","drawingJson":"{\"version\":1,\"strokes\":[{\"data\":\"${ink.substring(0, size)}\"}]}","pageCount":${1 + size / 200_000}"""
        } else """"body":"${text(200 + random.nextInt(4_000))}""""
        Files.writeString(items.resolve("note.${sha256(uid)}.json"),
            """{"base":${base()},"note":{"uid":"$uid","title":"${text(20)}$i",$body,"folderUid":"${folders.random(random)}","updatedAt":${1_790_000_000_000 + i * 60_000L}},"stamp":"n$i"}""")
    }
}
