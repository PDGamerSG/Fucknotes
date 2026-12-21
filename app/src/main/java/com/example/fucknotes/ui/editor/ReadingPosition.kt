package com.example.fucknotes.ui.editor

import android.content.Context
import androidx.compose.foundation.ScrollState
import com.example.fucknotes.ui.editor.ink.InkCamera

/** Local reading state stays separate from note content, edit dates and sync. One per editor VM. */
internal class ReadingPosition(context: Context, noteId: Long) {
    private val prefs = context.getSharedPreferences("reading_positions", Context.MODE_PRIVATE)
    private val key = noteId.toString()
    val camera = InkCamera(context.resources.displayMetrics.density)
    val scroll = ScrollState(prefs.getInt("$key.scroll", 0).coerceAtLeast(0))

    init {
        if (prefs.contains("$key.zoom")) {
            camera.restore(InkCamera.Position(
                prefs.getFloat("$key.zoom", 1f),
                prefs.getFloat("$key.x", 0f),
                prefs.getFloat("$key.y", 0f),
                prefs.getBoolean("$key.fit", false),
            ))
        }
    }

    fun save(ink: Boolean) {
        if (ink) {
            val pos = camera.position() ?: return
            prefs.edit().putFloat("$key.zoom", pos.zoom)
                .putFloat("$key.x", pos.centreX)
                .putFloat("$key.y", pos.centreY)
                .putBoolean("$key.fit", pos.fitted).apply()
        } else {
            prefs.edit().putInt("$key.scroll", scroll.value).apply()
        }
    }
}
