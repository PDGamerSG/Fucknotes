package com.example.fucknotes.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.fucknotes.desktop.Glyph
import com.example.fucknotes.desktop.GlyphIcon
import com.example.fucknotes.desktop.LocalColors
import com.example.fucknotes.desktop.Type

/** The first thing anybody sees: two ways in, neither of which closes the other. */
@Composable
internal fun Welcome(available: Boolean, busy: Boolean, message: String?, connect: () -> Unit, stayLocal: () -> Unit) {
    val c = LocalColors.current
    Box(Modifier.fillMaxSize().background(c.shelf), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 440.dp).padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Fucknotes", style = Type.hero, color = c.text)
            Text("Write documents, draw in notebooks, keep lists. On this computer, your phone and your tablet.",
                Modifier.padding(top = 8.dp, bottom = 26.dp), color = c.muted, style = Type.heading.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Normal), textAlign = TextAlign.Center)
            PushButton(if (busy) "Waiting for your browser…" else "Continue with Google", Modifier.fillMaxWidth().height(38.dp), Emphasis.PRIMARY, enabled = available && !busy, onClick = connect)
            Spacer(Modifier.height(8.dp))
            PushButton("Use on this computer only", Modifier.fillMaxWidth().height(38.dp), onClick = stayLocal)
            Spacer(Modifier.height(18.dp))
            for ((glyph, text) in listOf(
                Glyph.CLOUD to "Signed in, notes are kept in a private folder of your own Google Drive and follow you to every device.",
                Glyph.LAPTOP to "Without an account everything works too. Sign in later and your notes come along.",
            )) Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                GlyphIcon(glyph, c.faint, Modifier.padding(top = 1.dp), size = 16.dp)
                Text(text, style = Type.small, color = c.muted)
            }
            if (!available) Text("This build has no Google client, so signing in is off.", Modifier.padding(top = 10.dp), color = c.muted, style = Type.small)
            if (message != null) Text(message, Modifier.padding(top = 10.dp), color = c.danger, style = Type.small, textAlign = TextAlign.Center)
        }
    }
}
