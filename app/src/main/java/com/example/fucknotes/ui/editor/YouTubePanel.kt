package com.example.fucknotes.ui.editor

import android.annotation.SuppressLint
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.example.fucknotes.ui.common.ImmersiveDialogWindow
import java.net.URI

private val videoId = Regex("[A-Za-z0-9_-]{11}")

/** Only the video ID is passed to the player. Never load the pasted URL in a WebView. */
internal fun youtubeVideoId(input: String): String? {
    val link = input.trim()
    val uri = runCatching { URI(if ("://" in link) link else "https://$link") }.getOrNull() ?: return null
    if (!uri.scheme.equals("https", true) || uri.userInfo != null || uri.port != -1) return null
    val path = uri.rawPath?.trim('/')?.split('/') ?: return null
    val id = when (uri.host?.lowercase()) {
        "youtu.be" -> path.singleOrNull()
        "youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "www.youtube-nocookie.com" ->
            when {
                path.singleOrNull() == "watch" ->
                    uri.rawQuery?.split('&')?.firstOrNull { it.startsWith("v=") }?.removePrefix("v=")
                path.size == 2 && path.first() in setOf("shorts", "embed", "live") -> path.last()
                else -> null
            }
        else -> null
    }
    return id?.takeIf(videoId::matches)
}

@Composable
internal fun YouTubeDialog(onDismiss: () -> Unit, onOpen: (String) -> Unit) {
    var link by rememberSaveable { mutableStateOf("") }
    val id = remember(link) { youtubeVideoId(link) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Watch YouTube while writing") },
        text = {
            ImmersiveDialogWindow()
            OutlinedTextField(
                value = link,
                onValueChange = { link = it.take(2048) },
                label = { Text("YouTube video link") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                isError = link.isNotBlank() && id == null,
                supportingText = { Text("Paste a youtube.com or youtu.be video link.") },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { TextButton(enabled = id != null, onClick = { id?.let(onOpen) }) { Text("Open video") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Keep controls outside the player and leave the rest of the editor usable. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun YouTubePanel(id: String, onClose: () -> Unit) {
    require(videoId.matches(id))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        if (remember { WebView.getCurrentWebViewPackage() == null }) {
            Text("Enable Android System WebView to play YouTube videos.", Modifier.weight(1f))
        } else key(id) {
            var player by remember { mutableStateOf<WebView?>(null) }
            LifecycleResumeEffect(player) {
                val active = player
                active?.onResume()
                onPauseOrDispose { if (player === active) active?.onPause() }
            }
            AndroidView(
                modifier = Modifier.weight(1f, fill = false).widthIn(max = 416.dp).fillMaxWidth().height(234.dp),
                factory = { context ->
                    WebView(context).apply {
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = true
                        webChromeClient = WebChromeClient()
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                request.isForMainFrame || request.url.scheme != "https"
                        }
                        loadUrl("https://www.youtube-nocookie.com/embed/$id",
                            mapOf("Referer" to "https://${context.packageName}/"))
                        player = this
                    }
                },
                onReset = null,
                onRelease = {
                    player = null
                    it.stopLoading()
                    it.destroy()
                },
            )
        }
        IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "Close YouTube") }
    }
}
