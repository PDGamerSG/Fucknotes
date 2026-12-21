package com.example.fucknotes.ui.editor

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.fucknotes.data.db.AttachmentEntity
import com.example.fucknotes.data.ink.PageSpec
import com.example.fucknotes.ui.common.ToolButton
import com.example.fucknotes.ui.editor.ink.InkCamera
import com.example.fucknotes.ui.editor.ink.InkIcons
import com.example.fucknotes.ui.editor.ink.LassoState
import com.example.fucknotes.ui.editor.ink.PictureEditState
import com.example.fucknotes.ui.editor.ink.PictureGeometry
import com.example.fucknotes.ui.editor.ink.Sheet

/** What the editor does to a picture on the page. The slow ones report back with the new picture. */
internal class PictureActions(
    val onChange: (before: AttachmentEntity, after: AttachmentEntity) -> Unit,
    /** Keeps the given part, in fractions of the picture. */
    val onCrop: (AttachmentEntity, Rect, (AttachmentEntity?) -> Unit) -> Unit,
    /** A quarter turn clockwise. */
    val onTurn: (AttachmentEntity, (AttachmentEntity?) -> Unit) -> Unit,
    val onDuplicate: (AttachmentEntity, (AttachmentEntity?) -> Unit) -> Unit,
    val onRemove: (AttachmentEntity) -> Unit,
) {
    companion object {
        val None = PictureActions({ _, _ -> }, { _, _, done -> done(null) }, { _, done -> done(null) }, { _, done -> done(null) }, {})
    }
}

/** Keeps the selected picture in step with the note and with the rest of the editor. */
@Composable
internal fun PictureSelection(
    pictures: PictureEditState, actions: PictureActions, lasso: LassoState,
    attachments: List<AttachmentEntity>, state: EditorUiState, enabled: Boolean,
) {
    SideEffect { pictures.onChange = actions.onChange }
    LaunchedEffect(attachments) { pictures.sync(attachments) }
    LaunchedEffect(enabled) { if (!enabled) pictures.clear() }
    // One thing is selected at a time.
    LaunchedEffect(pictures.active) { if (pictures.active) lasso.clear() }
    LaunchedEffect(lasso.active) { if (lasso.active) pictures.clear() }
    // Reaching for a pen is the end of arranging pictures.
    val inHand = state.effectiveTool to state.selectedPen
    var held by remember { mutableStateOf(inHand) }
    LaunchedEffect(inHand) {
        if (held != inHand) { held = inHand; pictures.clear() }
    }
}

/** The selected picture's own bar: size, crop, turn, copy, remove, done. */
@Composable
internal fun PictureActionBar(
    pictures: PictureEditState, actions: PictureActions, camera: InkCamera,
    page: PageSpec, notebook: Boolean, pageCount: () -> Int, topEdge: Dp,
) {
    val image = pictures.selected ?: return
    val sheet = Sheet(page, notebook, pageCount().coerceAtLeast(1))
    val rect = PictureGeometry.rectOf(image, sheet)
    fun finish(changed: AttachmentEntity?) {
        // The note may have moved on to another picture, or away from pictures, in the meantime.
        if (pictures.selected?.id != image.id) return
        if (changed != null) pictures.select(changed) else pictures.working = false
    }
    BesideSelection(rect, camera, topEdge, gapDp = 20.dp) {
        val crop = pictures.crop
        when {
            pictures.working -> CircularProgressIndicator(Modifier.padding(10.dp).size(20.dp), strokeWidth = 2.dp)
            crop != null -> {
                ToolButton(InkIcons.Close, "Cancel crop", onClick = pictures::stepBack)
                ToolButton(InkIcons.Done, "Crop picture", selected = true, onClick = {
                    if (crop == Rect(0f, 0f, 1f, 1f)) pictures.stepBack() else {
                        pictures.working = true
                        actions.onCrop(image, crop, ::finish)
                    }
                })
            }
            else -> {
                if (notebook) ToolButton(InkIcons.FitPage, "Fit picture to page", onClick = {
                    val next = PictureGeometry.laidOn(image, PictureGeometry.fitted(rect, sheet), sheet)
                    if (next != image) { pictures.select(next); actions.onChange(image, next) }
                })
                ToolButton(InkIcons.Crop, "Crop", onClick = pictures::startCrop)
                ToolButton(InkIcons.Turn, "Rotate picture", onClick = { pictures.working = true; actions.onTurn(image, ::finish) })
                ToolButton(InkIcons.Copy, "Duplicate picture", onClick = {
                    actions.onDuplicate(image) { copy -> if (copy != null) pictures.select(copy) }
                })
                ToolButton(InkIcons.Trash, "Delete picture", onClick = { pictures.clear(); actions.onRemove(image) })
                ToolButton(InkIcons.Done, "Done", onClick = pictures::clear)
            }
        }
    }
}

/** The picture a note was just made from, until its page opens. */
object NewPicture {
    @Volatile var id: Long? = null
}
