package com.example.fucknotes.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import com.example.fucknotes.ui.home.NoteReorderState
import com.example.fucknotes.ui.home.ShelfItemBox
import com.example.fucknotes.ui.home.holdToDrag
import com.example.fucknotes.ui.home.reorderItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.fucknotes.data.ink.InkStroke
import com.example.fucknotes.data.ink.NotebookLayout
import com.example.fucknotes.data.ink.NotebookPageEdit
import com.example.fucknotes.data.ink.PageSpec
import com.example.fucknotes.data.model.PaperStyle
import com.example.fucknotes.ui.common.ImmersiveDialogWindow
import com.example.fucknotes.ui.common.PaperPreview
import com.example.fucknotes.ui.common.paperColorOr
import com.example.fucknotes.ui.components.ConfirmDialog
import com.example.fucknotes.ui.editor.ink.NightPalette
import com.example.fucknotes.ui.editor.ink.rememberPageInk
import com.example.fucknotes.ui.theme.brand
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Every page of the notebook, to jump between.
 *
 * Each thumbnail includes the ink that belongs to that page. The same Ink renderer is used as the
 * editor, with a page-local transform, so the preview is an actual miniature of the sheet rather
 * than a blank paper placeholder.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PagesSheet(
    pageCount: Int,
    currentPage: Int,
    style: PaperStyle,
    paperColorArgb: Int,
    lineColorArgb: Int,
    spacingDp: Float,
    page: PageSpec,
    strokes: List<InkStroke>,
    attachments: List<com.example.fucknotes.data.db.AttachmentEntity>,
    onGoToPage: (Int) -> Unit,
    onDismiss: () -> Unit,
    onEdit: (NotebookPageEdit) -> Unit,
    /** Thumbnails follow the page: night colours when dark mode is on. */
    darkReader: Boolean = false,
    load: com.example.fucknotes.ui.editor.ink.InkLoad = com.example.fucknotes.ui.editor.ink.InkLoad.Done,
) {
    var selected by remember(pageCount) { mutableStateOf<Int?>(null) }
    val images = remember(attachments) { attachments.groupBy { it.pageIndex } }
    // Build the index once off the UI thread instead of scanning the entire notebook for
    // every visible preview on every frame. Boundary strokes appear on both thumbnails.
    val ink by produceState<List<List<InkStroke>>>(emptyList(), strokes, page, pageCount) {
        value = withContext(Dispatchers.Default) {
            val pages = List(pageCount) { mutableListOf<InkStroke>() }
            for (stroke in strokes) {
                val box = stroke.bounds ?: continue
                val first = NotebookLayout.pageIndexAt(box.yMin, page).coerceAtLeast(0)
                val last = NotebookLayout.pageIndexAt(box.yMax, page).coerceAtMost(pageCount - 1)
                for (i in first..last) pages[i].add(stroke)
            }
            pages
        }
    }
    val grid = rememberLazyGridState(initialFirstVisibleItemIndex = currentPage)
    val scope = rememberCoroutineScope()
    val ids = remember(pageCount) { List(pageCount) { it.toLong() } }
    val edit by rememberUpdatedState(onEdit)
    val reorder = remember(grid, scope, pageCount) {
        NoteReorderState(
            visibleItems = { grid.boxes() },
            viewportHeight = { grid.layoutInfo.viewportSize.height.toFloat() },
            scrollBy = { grid.scrollBy(it) },
            scope = scope,
            onMove = { from, before, _ ->
                val to = if (before == null) 0 else if (before < from) before + 1 else before
                if (to != from) edit(NotebookPageEdit.Move(from.toInt(), to.toInt()))
            },
        )
    }
    // Once the pages themselves have moved, they are in order again.
    LaunchedEffect(strokes, attachments) { if (reorder.draggingId == null) reorder.cancel() }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetMaxWidth = 960.dp,
    ) {
        ImmersiveDialogWindow()
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            Text("Pages", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(4.dp))
            Text(
                if (pageCount == 1) "1 page" else "$pageCount pages · Hold and drag to rearrange, hold and let go for more",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(14.dp))

            val order = reorder.arrange(ids) { it }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(164.dp),
                state = grid,
                contentPadding = PaddingValues(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f, fill = false),
            ) {
                items(order.size, key = { order[it] }) { position ->
                    val index = order[position].toInt()
                    PageThumb(
                        index = index,
                        label = position + 1,
                        modifier = Modifier.animateItem(
                            fadeInSpec = null, fadeOutSpec = null,
                            placementSpec = if (reorder.draggingId == index.toLong()) null else spring(stiffness = 500f),
                        ).reorderItem(reorder, index.toLong()).holdToDrag(
                            state = reorder, id = index.toLong(), currentIds = { ids },
                            boxOf = { grid.boxes().firstOrNull { it.key == index.toLong() } },
                            onClick = { onGoToPage(index) },
                            onLongClick = { if (pageCount > 1) selected = index },
                        ),
                        current = index == currentPage,
                        style = style,
                        paperColorArgb = paperColorArgb,
                        lineColorArgb = lineColorArgb,
                        spacingDp = spacingDp,
                        page = page,
                        strokes = ink.getOrNull(index).orEmpty(),
                        allStrokes = strokes,
                        load = load,
                        attachments = images[index].orEmpty(),
                        darkReader = darkReader,
                    )
                }
            }
        }
    }
    selected?.let { index ->
        PageActions(index, pageCount, onDismiss = { selected = null }, onEdit = {
            selected = null
            onEdit(it)
        })
    }
}

private fun LazyGridState.boxes(): List<ShelfItemBox> = layoutInfo.visibleItemsInfo.map {
    ShelfItemBox((it.key as? Long) ?: -1L, it.offset.x.toFloat(), it.offset.y.toFloat(), it.size.width.toFloat(), it.size.height.toFloat())
}

@Composable
private fun PageActions(
    index: Int, count: Int, onDismiss: () -> Unit, onEdit: (NotebookPageEdit) -> Unit,
) {
    var deleting by remember(index) { mutableStateOf(false) }
    var number by remember(index) { mutableStateOf("") }
    val target = number.toIntOrNull()?.takeIf { it in 1..count && it != index + 1 }
    if (deleting) {
        ConfirmDialog(
            title = "Delete page ${index + 1}?",
            message = "This permanently removes the page, including its handwriting and images.",
            confirmText = "Delete",
            destructive = true,
            onDismiss = onDismiss,
            onConfirm = { onEdit(NotebookPageEdit.Delete(index)) },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Page ${index + 1}") },
        text = {
            ImmersiveDialogWindow()
            Column {
                OutlinedTextField(
                    value = number,
                    onValueChange = { value ->
                        if (value.length <= count.toString().length && value.all { it.isDigit() }) number = value
                    },
                    label = { Text("Move to page") },
                    supportingText = { Text("Enter a different page number from 1 to $count") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    isError = number.isNotEmpty() && target == null,
                )
                TextButton(onClick = { deleting = true }) {
                    Text("Delete page", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = target != null,
                onClick = { target?.let { onEdit(NotebookPageEdit.Move(index, it - 1)) } },
            ) { Text("Move") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PageThumb(
    index: Int,
    current: Boolean,
    style: PaperStyle,
    paperColorArgb: Int,
    lineColorArgb: Int,
    spacingDp: Float,
    page: PageSpec,
    strokes: List<InkStroke>,
    allStrokes: List<InkStroke>,
    load: com.example.fucknotes.ui.editor.ink.InkLoad,
    attachments: List<com.example.fucknotes.data.db.AttachmentEntity>,
    label: Int,
    modifier: Modifier,
    darkReader: Boolean = false,
) {
    val inkBitmap = rememberPageInk(allStrokes, strokes, index, page, darkReader, load)
    val inkPaint = remember { android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG) }
    val awaited = com.example.fucknotes.ui.editor.ink.rememberAwaited(attachments)
    val images = com.example.fucknotes.ui.editor.ink.rememberPageImages(attachments, 512, awaited)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.semantics { contentDescription = "Page ${index + 1}" },
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(page.widthDp / page.heightDp)
                .clip(RoundedCornerShape(8.dp))
                .then(
                    if (current) {
                        Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp))
                    } else {
                        Modifier
                    }
                )
        ) {
            PaperPreview(
                style = style,
                modifier = Modifier.fillMaxSize(),
                paperColor = if (darkReader) NightPalette.paper else paperColorArgb.paperColorOr(Color.White),
                lineColor = if (darkReader) NightPalette.rule else lineColorArgb.paperColorOr(MaterialTheme.brand.tileBorder),
                spacingDp = spacingDp,
                pageWidthDp = page.widthDp,
                corner = 8.dp,
            )
            Canvas(Modifier.fillMaxSize()) {
                val scale = size.width / page.widthDp.coerceAtLeast(1f)
                val pageTop = NotebookLayout.topOf(index, page)
                val transform = android.graphics.Matrix().apply {
                    setScale(scale, scale)
                    postTranslate(0f, -pageTop * scale)
                }
                drawIntoCanvas { canvas ->
                    val native = canvas.nativeCanvas
                    native.save()
                    native.clipRect(0f, 0f, size.width, size.height)
                    native.concat(transform)
                    attachments.forEach { image ->
                        if (image.path in awaited) com.example.fucknotes.ui.editor.ink.drawAwaitedImage(native, image, page, darkReader = darkReader)
                        else images[image.id]?.let { bitmap ->
                            com.example.fucknotes.ui.editor.ink.drawPageImage(native, image, bitmap, page, darkReader = darkReader)
                        }
                    }
                    inkBitmap?.let {
                        native.drawBitmap(it, null,
                            android.graphics.RectF(0f, pageTop, page.widthDp, pageTop + page.heightDp), inkPaint)
                    }
                    native.restore()
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "$label",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
            color = if (current) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
