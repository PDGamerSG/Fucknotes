package com.example.fucknotes.ui.editor

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.example.fucknotes.data.model.ChecklistItem

@Composable
internal fun ChecklistBody(state: EditorUiState, viewModel: EditorViewModel, contentScroll: ScrollState) {
    Column(
        Modifier
            .verticalScroll(contentScroll)
            .padding(horizontal = 8.dp)
    ) {
        ChecklistRows(state.checklist, state.darkReader, viewModel, contentScroll)
        TextButton(onClick = { viewModel.addChecklistItem() }, modifier = Modifier.padding(start = 8.dp)) {
            Icon(Icons.Outlined.Add, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Add item")
        }
        if (state.checklist.any { it.checked }) {
            Row {
                TextButton(onClick = viewModel::uncheckAll) { Text("Uncheck all") }
                TextButton(onClick = viewModel::deleteCheckedItems) { Text("Delete ticked items") }
            }
        }
        Spacer(Modifier.height(80.dp))
    }
}

/**
 * The items, of which only the ones near the screen are built: each is a text field, and a list of
 * a thousand took seconds to open. It is not a lazy column because the ink above the list follows
 * [contentScroll], which needs to know the true height. Every item is one line, so all rows are as
 * tall as the first. The row being typed in stays built wherever the list is scrolled to, or the
 * keyboard would lose its field.
 */
@Composable
private fun ChecklistRows(
    items: List<ChecklistItem>, darkReader: Boolean, viewModel: EditorViewModel, contentScroll: ScrollState,
) {
    if (items.isEmpty()) return
    val density = LocalDensity.current
    var rowHeight by remember(density) { mutableIntStateOf(0) }
    var focusedId by remember { mutableStateOf<String?>(null) }
    val windowHeight = LocalWindowInfo.current.containerSize.height
    // Changes once per row, not once per pixel.
    val near by remember(windowHeight, density) {
        derivedStateOf {
            val height = rowHeight.coerceAtLeast(1)
            val shown = if (contentScroll.viewportSize > 0) contentScroll.viewportSize else windowHeight
            contentScroll.value / height - ROWS_AROUND..(contentScroll.value + shown) / height + ROWS_AROUND
        }
    }
    // Ids are unique in every list this app makes, but a list can come from another device.
    val keys = remember(items) {
        val seen = HashSet<String>(items.size * 2)
        items.mapIndexed { index, item -> if (seen.add(item.id)) item.id else index }
    }
    SubcomposeLayout { constraints ->
        val row = Constraints(minWidth = constraints.minWidth, maxWidth = constraints.maxWidth)
        fun measure(index: Int) = subcompose(keys[index]) {
            ChecklistRow(items[index], darkReader, viewModel) { focused ->
                if (focused) focusedId = items[index].id
                else if (focusedId == items[index].id) focusedId = null
            }
        }.single().measure(row)

        val built = HashMap<Int, Placeable>()
        if (rowHeight == 0) rowHeight = measure(0).also { built[0] = it }.height
        val focused = focusedId?.let { id -> items.indexOfFirst { it.id == id } } ?: -1
        for (index in near) if (index in items.indices) built.getOrPut(index) { measure(index) }
        if (focused >= 0) built.getOrPut(focused) { measure(focused) }
        val height = rowHeight
        layout(constraints.maxWidth, height * items.size) {
            built.forEach { (index, placeable) -> placeable.place(0, index * height) }
        }
    }
}

private const val ROWS_AROUND = 6

@Composable
private fun ChecklistRow(
    item: ChecklistItem, darkReader: Boolean, viewModel: EditorViewModel, onFocus: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(
            checked = item.checked,
            onCheckedChange = { viewModel.toggleChecklistItem(item.id) },
        )
        TextField(
            value = item.text,
            onValueChange = { viewModel.updateChecklistItem(item.id, it) },
            placeholder = { Text("List item") },
            colors = transparentTextFieldColors(darkReader),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(
                textDecoration = if (item.checked) TextDecoration.LineThrough else null,
            ),
            modifier = Modifier.weight(1f).onFocusChanged { onFocus(it.isFocused) },
        )
        IconButton(onClick = { viewModel.removeChecklistItem(item.id) }) {
            Icon(Icons.Filled.Close, contentDescription = "Remove item")
        }
    }
}
