package com.example.fucknotes.bench

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** What the scripts in `tools-bench/` can ask of the bench build. */
class BenchReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        fun finish(result: String) {
            pending.resultData = result
            pending.finish()
        }
        when (val command = intent.getStringExtra("cmd")) {
            "clear" -> { BenchRecorder.clear(); finish("cleared") }
            "save" -> BenchRecorder.save(context, "events.txt") { finish("saved") }
            "watch-pen" -> finish(if (BenchRecorder.watchPen()) "watching" else "no page on screen")
            // What a note leaves behind for its next opening, so a first opening can be measured twice.
            "forget" -> {
                java.io.File(context.cacheDir, "page-ink").deleteRecursively()
                finish("forgotten")
            }
            // Seeding outlives the broadcast's time limit; the script waits for the file it leaves.
            "seed" -> {
                finish("seeding")
                CoroutineScope(Dispatchers.Default).launch {
                    BenchSeed(context.applicationContext).run(intent.getIntExtra("notes", 3000))
                }
            }
            "costs" -> {
                finish("timing")
                CoroutineScope(Dispatchers.Default).launch {
                    BenchCosts(context.applicationContext).run(intent.getStringExtra("title")?.replace('_', ' ') ?: "Bench 25k")
                }
            }
            else -> finish("unknown command $command")
        }
    }
}
