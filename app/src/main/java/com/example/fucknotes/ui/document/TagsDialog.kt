package com.example.fucknotes.ui.document

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.example.fucknotes.data.db.TagEntity
import com.example.fucknotes.ui.common.ImmersiveDialogWindow

/** The note's tags: a tap takes one away, the field adds one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TagsDialog(tags: List<TagEntity>, onAdd: (String) -> Unit, onRemove: (Long) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    val add = {
        if (name.isNotBlank()) onAdd(name.trim())
        name = ""
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tags") },
        text = {
            ImmersiveDialogWindow()
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (tags.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    tags.forEach { tag ->
                        InputChip(selected = false, onClick = { onRemove(tag.id) }, label = { Text(tag.name) },
                            trailingIcon = { Icon(Icons.Outlined.Close, "Remove ${tag.name}", Modifier.size(16.dp)) })
                    }
                }
                OutlinedTextField(
                    value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Add a tag") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { add() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        // A name typed and not confirmed is meant to be added too.
        confirmButton = { TextButton(onClick = { add(); onDismiss() }) { Text("Done") } },
    )
}
