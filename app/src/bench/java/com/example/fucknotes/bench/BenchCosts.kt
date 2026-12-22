package com.example.fucknotes.bench

import android.content.Context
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
 * opening or save can be blamed on the right one. Leaves `costs.txt`: name, milliseconds of
 * processor for each round, then milliseconds on the clock, then megabytes allocated and written
 * in the last round.
 */
class BenchCosts(private val context: Context) {
    private val lines = StringBuilder()

    private inline fun <T> time(name: String, rounds: Int = 5, step: () -> T): T {
        var result: T? = null
        var megabytes = 0.0
        var written = 0.0
        val wall = ArrayList<Double>()
        val cpu = List(rounds) {
            Runtime.getRuntime().gc()
            val before = used()
            val start = SystemClock.elapsedRealtimeNanos()
            result = step()
            wall += (SystemClock.elapsedRealtimeNanos() - start) / 1e6
            val after = used()
            megabytes = (after[2] - before[2]) / 1e6
            written = (after[3] - before[3]) / 1e6
            (after[0] - before[0]).toDouble()
        }
        lines.append("$name cpu ${row(cpu)} wall ${row(wall)} mb ${row(listOf(megabytes))} written ${row(listOf(written))}\n")
        return result!!
    }

    private fun row(values: List<Double>) = values.joinToString(" ") { "%.1f".format(it) }

    private fun used() = BenchRecorder.used().split(' ').map(String::toLong)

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
        // A drawing that grew, as one does while writing: the whole note against what the editor's
        // save writes, and then a save in which only a word changed. Then all as it was.
        var grown = stored
        time("grown.whole") { grown += " "; repo.save(note.copy(drawingJson = grown)) }
        time("grown.content") { grown += " "; repo.saveContent(id, grown) { it } }
        var words = 0
        time("words.whole") { repo.save(note.copy(body = "${words++}")) }
        time("words.content") { repo.saveContent(id, null) { it.copy(body = "${words++}") } }
        dao.update(note)
        out.writeText(lines.toString())
    }
}
