package com.example.fucknotes.bench

import android.content.Context
import android.os.Debug
import android.os.SystemClock
import com.example.fucknotes.ServiceLocator
import com.example.fucknotes.data.db.AppDatabase
import com.example.fucknotes.data.db.NoteEntity
import com.example.fucknotes.data.ink.InkCodec
import com.example.fucknotes.data.model.SortOrder
import com.example.fucknotes.ui.editor.ink.PageInkStore
import kotlinx.coroutines.flow.first
import java.io.File

/**
 * What the steps behind the screens cost by themselves, one at a time on one thread, so a slow
 * opening or save can be blamed on the right one. Leaves `costs.txt`: name, milliseconds of this
 * thread's work for each round, then megabytes allocated in the last round.
 */
class BenchCosts(private val context: Context) {
    private val lines = StringBuilder()

    private inline fun <T> time(name: String, rounds: Int = 5, step: () -> T): T {
        var result: T? = null
        val spent = List(rounds) {
            Runtime.getRuntime().gc()
            val before = allocated()
            val start = SystemClock.elapsedRealtimeNanos()
            result = step()
            val wall = (SystemClock.elapsedRealtimeNanos() - start) / 1e6
            wall to (allocated() - before) / 1e6
        }
        lines.append(name).append(' ').append(spent.joinToString(" ") { "%.1f".format(it.first) })
            .append(" mb %.1f".format(spent.last().second)).append('\n')
        return result!!
    }

    private fun allocated() = Debug.getRuntimeStat("art.gc.bytes-allocated").toLong()

    suspend fun run(title: String) {
        val out = File(context.getExternalFilesDir(null), "costs.txt").also { it.delete() }
        val repo = ServiceLocator.notes(context)
        val dao = AppDatabase.get(context).noteDao()
        val shelf = time("shelf.query") { repo.observeShelf(null, inFolderView = false, archived = false, sort = SortOrder.MANUAL).first() }
        time("search.query") { repo.search("an").first() }
        val id = shelf.first { it.title == title }.id
        val note: NoteEntity = time("note.read") { dao.getNote(id)!! }
        lines.append("note.chars ${note.drawingJson.length}\n")
        time("note.key") { PageInkStore.keyOf(note.drawingJson + " ") }
        val dtos = time("ink.parse") { InkCodec.parse(note.drawingJson) }
        val inputs = time("ink.inputs") { dtos.map(InkCodec::decodeInputs) }
        val strokes = time("ink.build", rounds = 2) { dtos.mapIndexedNotNull { i, dto -> inputs[i]?.let { InkCodec.build(dto, it) } } }
        val stored = time("ink.encode") { InkCodec.encode(strokes) }
        lines.append("ink.same ${stored == note.drawingJson}\n")
        // Rewrites the row with what it already holds.
        time("note.write") { dao.update(note.copy(drawingJson = stored)) }
        out.writeText(lines.toString())
    }
}
