package com.example.fucknotes.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import com.example.fucknotes.data.ink.PageSpec
import com.example.fucknotes.ui.editor.ink.DefaultRuleColor
import com.example.fucknotes.ui.editor.ink.PaperWhite
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.fucknotes.data.db.NoteEntity
import com.example.fucknotes.data.model.NoteType
import com.example.fucknotes.ui.common.PaperPreview
import com.example.fucknotes.ui.editor.ink.NightPalette
import com.example.fucknotes.ui.components.relativeStamp
import com.example.fucknotes.ui.theme.Radii
import com.example.fucknotes.ui.theme.brand
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import com.example.fucknotes.sync.Arrival
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription

/**
 * A note as it appears on the shelf: the page itself, then its name underneath.
 *
 * The thumbnail is the real paper the note was made with — same template, same rule colour, same
 * spacing — so a shelf of notebooks is told apart by what they look like rather than by a row of
 * identical cards with different words on them.
 */
@Composable
fun NoteTile(
    note: NoteEntity,
    preview: String,
    selected: Boolean,
    selectionMode: Boolean,
    hasImages: Boolean,
    hasAudio: Boolean,
    firstPageImagePath: String? = null,
    /** Set only while something of the note has yet to come to this device. */
    arrival: Arrival? = null,
    darkReader: Boolean = false,
    /** Tap, long press and hold-to-drag, supplied by the shelf so the tile stays a picture. */
    interaction: Modifier = Modifier,
    modifier: Modifier = Modifier,
) {
    val brand = MaterialTheme.brand
    val card = RoundedCornerShape(14.dp)
    Column(
        modifier
            .clip(card)
            .background(brand.tile)
            .border(1.dp, brand.tileBorder, card)
            .then(interaction),
    ) {
        // No elevation shadow: HWUI re-tessellates a spot shadow on every frame a node moves, and
        // a scrolling shelf moves every tile. The card's own hairline carries the edge.
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(0.84f)
                .background(brand.desk)
        ) {
            NotePagePreview(
                note = note,
                preview = preview,
                firstPageImagePath = firstPageImagePath,
                darkReader = darkReader,
                modifier = Modifier.fillMaxSize().padding(start = 10.dp, end = 10.dp, top = 10.dp),
            )

            if (selected) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp))
                )
            }

            Row(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                typeBadge(note.type)?.let { TileBadge(it, note.type.name.lowercase()) }
                if (selectionMode && selected) {
                    Icon(
                        Icons.Filled.CheckCircle,
                        contentDescription = "Selected",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                note.title.ifBlank { "Untitled" },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = brand.heading,
                // Two lines of room either way, so the cards of a row end level.
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    noteCaption(note),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (hasImages) MetaIcon(Icons.Outlined.Image, "Has images")
                if (hasAudio) MetaIcon(Icons.Outlined.Mic, "Has a recording")
                arrival?.let { ArrivalMark(it) }
            }
        }
    }
}

/**
 * The page, in miniature.
 *
 * A locked note shows its paper and a padlock rather than its words — the point of the lock is that
 * the shelf gives nothing away.
 */
@Composable
fun NotePagePreview(
    note: NoteEntity,
    preview: String,
    firstPageImagePath: String? = null,
    darkReader: Boolean = false,
    modifier: Modifier = Modifier,
    /** Longest edge the cover image is decoded at, in pixels. */
    thumbnailPx: Int = 512,
) {
    val brand = MaterialTheme.brand
    val spec = remember(note.pageFormat) { PageSpec.decode(note.pageFormat) }
    val cover = rememberCover(note, darkReader)
    val paper = if (darkReader) NightPalette.paper else if (note.colorArgb != 0) Color(note.colorArgb) else PaperWhite
    BoxWithConstraints(modifier.clipToBounds()) {
        // Every note takes the same room on the shelf. The page is as wide as that room: a tall one
        // runs off the bottom and shows how it begins; a slide sits whole on a sheet of its paper.
        val sheet = when (note.type) {
            NoteType.NOTEBOOK -> spec.widthDp / spec.heightDp
            // Its page size is part of the document, which the shelf does not read; the picture has it.
            NoteType.DOCUMENT -> cover?.let { it.width.toFloat() / it.height } ?: 0.707f
            else -> 0.707f
        }
        val whole = maxWidth / sheet <= maxHeight
        val corners = RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)
        if (whole) Box(Modifier.fillMaxSize().clip(corners).background(paper))
        Box(
            Modifier
                .align(if (whole) Alignment.Center else Alignment.TopCenter)
                .wrapContentHeight(Alignment.Top, unbounded = true)
                .fillMaxWidth()
                .requiredHeight(maxWidth / sheet)
                .then(if (whole) Modifier else Modifier.clip(corners)),
        ) {
            PaperPreview(
                style = note.paperStyle,
                modifier = Modifier.fillMaxSize(),
                paperColor = paper,
                lineColor = if (darkReader) NightPalette.rule
                else if (note.lineColorArgb != 0) Color(note.lineColorArgb) else DefaultRuleColor.copy(alpha = 0.55f),
                spacingDp = note.lineSpacingDp.takeIf { it > 0 }?.toFloat() ?: 24f,
                pageWidthDp = spec.widthDp,
                corner = if (whole) 0.dp else 6.dp,
                border = !whole,
            )
            if (cover != null && !note.locked) {
                val image = remember(cover) { cover.asImageBitmap() }
                Image(image, contentDescription = "First page preview", contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
            } else if (!note.locked && !firstPageImagePath.isNullOrBlank()) {
                // Until the cover is made. Decoded at thumbnail size: a PDF page is stored far larger.
                val context = LocalContext.current
                Image(
                    painter = rememberAsyncImagePainter(
                        remember(firstPageImagePath, thumbnailPx) {
                            ImageRequest.Builder(context).data(firstPageImagePath).size(thumbnailPx).build()
                        },
                    ),
                    contentDescription = "First page preview",
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.TopCenter,
                    colorFilter = if (darkReader) ColorFilter.colorMatrix(ColorMatrix(NightPalette.imageMatrix)) else null,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        if (note.locked) {
            Icon(Icons.Outlined.Lock, "Locked note", Modifier.align(Alignment.Center).size(24.dp),
                tint = if (paper.luminance() > 0.5f) Color(0xFF4A4A57) else Color(0xFFDAD7E6))
        } else if (cover == null && firstPageImagePath.isNullOrBlank() && preview.isNotBlank()) {
            Text(
                preview,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 7.sp, lineHeight = 11.sp),
                color = (if (paper.luminance() > 0.5f) Color(0xFF1B1B1F) else Color(0xFFECEAF4)).copy(alpha = 0.8f),
                maxLines = 14,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(10.dp),
            )
        }
    }
}

@Composable
private fun TileBadge(icon: ImageVector, label: String) {
    Box(
        Modifier
            .size(20.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = label,
            modifier = Modifier.size(12.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Quiet, and gone once the whole note is here: a note without it opens offline. */
@Composable
internal fun ArrivalMark(arrival: Arrival) {
    Row(
        Modifier.clearAndSetSemantics { contentDescription = arrival.label },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        MetaIcon(Icons.Outlined.CloudDownload, "")
        Text("${arrival.total - arrival.missing}/${arrival.total}", maxLines = 1,
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MetaIcon(icon: ImageVector, label: String) {
    Icon(
        icon,
        contentDescription = label,
        modifier = Modifier.size(12.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * The badge marks what is *not* an ordinary notebook. A shelf is mostly notebooks, so a book icon
 * on every tile said nothing; the brush on a canvas and the box on a checklist are the signal.
 */
private fun typeBadge(type: NoteType): ImageVector? = when (type) {
    NoteType.CHECKLIST -> Icons.Outlined.CheckBox
    NoteType.DRAWING -> Icons.Outlined.Brush
    NoteType.DOCUMENT -> Icons.Outlined.Description
    NoteType.NOTEBOOK, NoteType.TEXT -> null
}

/** When it was last edited, led by what it is where the picture alone could be a typed note. */
internal fun noteCaption(note: NoteEntity): String =
    if (note.type == NoteType.DOCUMENT) "Document · ${relativeStamp(note.updatedAt)}" else relativeStamp(note.updatedAt)
