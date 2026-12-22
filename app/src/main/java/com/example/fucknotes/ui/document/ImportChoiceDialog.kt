package com.example.fucknotes.ui.document

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.example.fucknotes.ui.common.ImmersiveDialogWindow

/** A Word file can be worked on in two ways, and they lead to different kinds of note. */
@Composable
fun ImportChoiceDialog(onDismiss: () -> Unit, onPick: (asDocument: Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Open Word file") },
        text = {
            ImmersiveDialogWindow()
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Choice(Icons.Outlined.Description, "Edit as a document", "Change the text, styles, tables and pictures", first = true) { onPick(true) }
                Choice(Icons.Outlined.Brush, "Write on its pages", "Keep it as it is and write over it by hand", first = false) { onPick(false) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun Choice(icon: ImageVector, title: String, detail: String, first: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        color = if (first) scheme.primaryContainer else scheme.surface,
        contentColor = if (first) scheme.onPrimaryContainer else scheme.onSurface,
        shape = RoundedCornerShape(14.dp),
        border = if (first) null else BorderStroke(1.dp, scheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(icon, null, Modifier.size(24.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(detail, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
