package com.example.fucknotes.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.fucknotes.data.db.AttachmentEntity
import com.example.fucknotes.data.ink.PageSpec
import com.example.fucknotes.ui.common.ImmersiveDialogWindow

/** The pictures on one page. A tap goes back to the page with that picture ready to size, crop or move. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageImagesSheet(
    images: List<AttachmentEntity>,
    onEdit: (AttachmentEntity) -> Unit, onRemove: (AttachmentEntity) -> Unit, onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        ImmersiveDialogWindow()
        Column(Modifier.padding(20.dp)) {
            Text("Images on this page", style = MaterialTheme.typography.titleLarge)
            if (images.isEmpty()) Text("Use Import image in the page menu to add a picture.")
            LazyColumn(Modifier.heightIn(max = 500.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                items(images, key = { it.id }) { image ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(model = java.io.File(image.path), contentDescription = "Page image",
                            contentScale = ContentScale.Fit, modifier = Modifier.weight(1f).height(120.dp).clickable { onEdit(image) })
                        TextButton(onClick = { onEdit(image) }) { Text("Edit") }
                        TextButton(onClick = { onRemove(image) }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
    }
}
