package com.example.fucknotes.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.fucknotes.sync.Arrival
import com.example.fucknotes.data.db.NoteEntity
import com.example.fucknotes.ui.components.relativeStamp
import com.example.fucknotes.ui.theme.Radii
import com.example.fucknotes.ui.theme.brand

/**
 * A note in the list layout.
 *
 * Same page thumbnail as the tile, turned on its side: the list is for scanning many notes by name
 * and date, so the paper shrinks to a marker and the text takes the width.
 */
@Composable
fun NoteRow(
    note: NoteEntity,
    preview: String,
    firstPageImagePath: String? = null,
    arrival: Arrival? = null,
    darkReader: Boolean = false,
    selected: Boolean,
    /** Tap, long press and hold-to-drag, supplied by the shelf. */
    interaction: Modifier = Modifier,
    modifier: Modifier = Modifier,
    /** Row-end actions, such as restore and delete in the trash. */
    trailing: (@Composable () -> Unit)? = null,
) {
    val brand = MaterialTheme.brand
    val shape = RoundedCornerShape(Radii.card)
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(brand.tile)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) MaterialTheme.colorScheme.primary else brand.tileBorder,
                shape = shape,
            )
            .then(interaction)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        NotePagePreview(
            note = note,
            preview = "",
            firstPageImagePath = firstPageImagePath,
            darkReader = darkReader,
            thumbnailPx = 160,
            modifier = Modifier
                .width(44.dp)
                .height(58.dp),
        )

        Column(Modifier.weight(1f)) {
            Text(
                note.title.ifBlank { "Untitled" },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = brand.heading,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!note.locked && preview.isNotBlank()) {
                Text(
                    preview,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        arrival?.let { ArrivalMark(it) }
        Text(
            noteCaption(note),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (selected) Icon(
            Icons.Filled.CheckCircle,
            contentDescription = "Selected",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        trailing?.invoke()
    }
}
