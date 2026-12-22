package com.example.fucknotes.desktop

import com.example.fucknotes.desktop.ui.DeskDialog
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * True in the one run that happens while an installer is built. Java writes down which classes that
 * run used, already read and checked, and every later start takes them from there.
 */
internal val rehearsing = System.getProperty("compose.aot.training-run") == "true"

/** Everything that run writes goes here: it happens on a computer where someone may use the app. */
internal val rehearsalData: Path by lazy { Files.createTempDirectory("fucknotes") }

/** Shows what people open first, in a library that is thrown away. */
internal suspend fun rehearse(app: AppState) {
    // The build must go on even when this machine cannot draw.
    withTimeoutOrNull(2.minutes) {
        snapshotFlow { app.starting }.first { !it }
        app.stayLocal()
        val desk = snapshotFlow { app.library }.first { it != null }!!.desk
        for (type in listOf("TEXT", "CHECKLIST", "DOCUMENT")) {
            desk.create(type)
            delay(3.seconds)
        }
        desk.dialog = DeskDialog.NewPaper(canvas = false)
        delay(1.seconds)
        desk.dialog = null
        desk.create("NOTEBOOK")
        delay(3.seconds)
        desk.openPalette()
        delay(1.seconds)
        desk.palette = false
    }
}
