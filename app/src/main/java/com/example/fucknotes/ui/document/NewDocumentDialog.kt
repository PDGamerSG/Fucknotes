package com.example.fucknotes.ui.document

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.fucknotes.document.templates.DocumentTemplate
import com.example.fucknotes.document.templates.DocumentTemplates
import com.example.fucknotes.export.DocumentExporter
import com.example.fucknotes.ui.common.ImmersiveDialogWindow
import com.example.fucknotes.ui.theme.Radii
import com.example.fucknotes.ui.theme.brand
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What a new document starts from: every template with its real first page. One tap makes the note. */
@Composable
fun NewDocumentDialog(onDismiss: () -> Unit, onCreate: (DocumentTemplate) -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        ImmersiveDialogWindow()
        Surface(
            shape = RoundedCornerShape(Radii.sheet),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
            modifier = Modifier.padding(20.dp).widthIn(max = 660.dp).fillMaxWidth(),
        ) {
            Column(Modifier.heightIn(max = 760.dp)) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
                    TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.CenterStart)) { Text("Cancel") }
                    Text("New document", style = MaterialTheme.typography.titleMedium, modifier = Modifier.align(Alignment.Center))
                }
                HorizontalDivider()
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 150.dp),
                    contentPadding = PaddingValues(22.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    items(DocumentTemplates.all, key = { it.id }) { template -> TemplateCard(template) { onCreate(template) } }
                }
            }
        }
    }
}

@Composable
private fun TemplateCard(template: DocumentTemplate, onClick: () -> Unit) {
    val picture by rememberTemplatePicture(template)
    val shape = RoundedCornerShape(8.dp)
    Column(Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onClick).padding(4.dp)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(PAGE).clip(shape).background(Color.White)
                .border(1.dp, MaterialTheme.brand.tileBorder, shape),
        ) {
            picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillWidth, alignment = Alignment.TopCenter) }
        }
        Text(template.name, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
        Text(template.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Drawn by the same layout as the note it leads to, once while the app runs. */
@Composable
private fun rememberTemplatePicture(template: DocumentTemplate) = LocalContext.current.applicationContext.let { context ->
    produceState(pictures[template.id], template) {
        if (value != null) return@produceState
        value = try {
            withContext(Dispatchers.Default) {
                DocumentExporter(context).firstPage(template.create(), template.name, dark = false, width = 420).asImageBitmap()
            }.also { pictures[template.id] = it }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            // The name and the line under it still say what the template is.
            null
        }
    }
}

private val pictures = HashMap<String, ImageBitmap>()
private const val PAGE = 0.707f
