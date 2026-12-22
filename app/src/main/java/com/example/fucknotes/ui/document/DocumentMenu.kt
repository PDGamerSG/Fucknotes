package com.example.fucknotes.ui.document

import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.automirrored.outlined.ViewSidebar
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.unit.dp
import com.example.fucknotes.ui.common.AppMenu
import com.example.fucknotes.ui.common.AppMenuItem
import com.example.fucknotes.ui.common.AppMenuLabel
import com.example.fucknotes.ui.components.SAVE_AS_PDF
import com.example.fucknotes.ui.editor.ink.InkIcons
import java.text.DateFormat
import java.util.Date

/** What the ⋯ menu of a document can start. One list, so the menu and its handler cannot drift apart. */
internal enum class DocumentAction {
    DARK, SPLIT, PIN, LOCK, REMINDER, MOVE, TAGS, PDF, EXPORT, PRINT, SHARE_TEXT, DUPLICATE, TRASH
}

@Composable
internal fun DocumentMenu(expanded: Boolean, state: DocumentUiState, onDismiss: () -> Unit, onPick: (DocumentAction) -> Unit) {
    AppMenu(expanded, onDismissRequest = onDismiss, modifier = Modifier.width(232.dp)) {
        AppMenuItem("Dark mode", if (state.dark) Icons.Outlined.LightMode else Icons.Outlined.DarkMode, { onPick(DocumentAction.DARK) }) {
            Switch(checked = state.dark, onCheckedChange = { onPick(DocumentAction.DARK) }, modifier = Modifier.requiredSize(52.dp, 32.dp).scale(0.62f))
        }
        AppMenuItem("Split screen", Icons.AutoMirrored.Outlined.ViewSidebar, { onPick(DocumentAction.SPLIT) })

        AppMenuLabel("Share")
        AppMenuItem(SAVE_AS_PDF, Icons.Outlined.PictureAsPdf, { onPick(DocumentAction.PDF) })
        AppMenuItem("Export and share…", Icons.Outlined.UploadFile, { onPick(DocumentAction.EXPORT) })
        AppMenuItem("Print", Icons.Outlined.Print, { onPick(DocumentAction.PRINT) })
        AppMenuItem("Share as text", Icons.Outlined.Share, { onPick(DocumentAction.SHARE_TEXT) })

        AppMenuLabel("Note")
        AppMenuItem(if (state.pinned) "Unpin" else "Pin", Icons.Outlined.PushPin, { onPick(DocumentAction.PIN) })
        AppMenuItem(if (state.locked) "Unlock" else "Lock", if (state.locked) Icons.Outlined.LockOpen else Icons.Outlined.Lock, { onPick(DocumentAction.LOCK) })
        AppMenuItem(
            state.reminderAt?.takeIf { it > System.currentTimeMillis() }
                ?.let { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it)) } ?: "Remind me",
            Icons.Outlined.Notifications, { onPick(DocumentAction.REMINDER) },
        )
        AppMenuItem("Move to notebook", Icons.AutoMirrored.Outlined.DriveFileMove, { onPick(DocumentAction.MOVE) })
        AppMenuItem("Tags", Icons.AutoMirrored.Outlined.Label, { onPick(DocumentAction.TAGS) })
        AppMenuItem("Duplicate", InkIcons.Copy, { onPick(DocumentAction.DUPLICATE) })
        AppMenuItem("Move to trash", InkIcons.Trash, { onPick(DocumentAction.TRASH) }, danger = true)
    }
}
