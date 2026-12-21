package com.example.fucknotes.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.automirrored.outlined.MenuOpen
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.example.fucknotes.ui.common.AppMenu
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Brush as PaintBrush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.fucknotes.data.db.FolderEntity
import com.example.fucknotes.ui.common.RailArtwork
import com.example.fucknotes.ui.common.ToolButton
import com.example.fucknotes.ui.theme.brand

/** How wide the rail sits when it is permanent. Narrow enough to leave a tablet its whole sheet. */
val RailWidth = 280.dp
private val CompactRailWidth = 64.dp

/**
 * The folder rail.
 *
 * One tinted column holding everything that answers "which notes am I looking at" — scopes,
 * folders, tags, trash — so the sheet beside it can be nothing but notes. The pinned rail can
 * shrink to a row of navigation icons, while the drawer always shows the folder and tag tree.
 */
@Composable
fun HomeRail(
    state: HomeUiState,
    expandedFolders: Set<Long>,
    onToggleFolder: (Long) -> Unit,
    onScope: (Scope) -> Unit,
    onNewFolder: (parentId: Long?) -> Unit,
    onRenameFolder: (FolderEntity) -> Unit,
    onDeleteFolder: (Long) -> Unit,
    onDeleteTag: (Long) -> Unit,
    onExportFolder: (FolderEntity) -> Unit,
    onToggleTheme: () -> Unit,
    onTrash: () -> Unit,
    onSettings: () -> Unit,
    onToggleSidebar: () -> Unit,
    modifier: Modifier = Modifier,
    collapsed: Boolean = false,
    inDrawer: Boolean = false,
) {
    val brand = MaterialTheme.brand
    val darkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    Box(
        modifier
            .width(if (collapsed) CompactRailWidth else RailWidth)
            .fillMaxHeight()
            // Composited once: the gradient and the artwork's paths were re-triangulated and
            // re-drawn on every shelf frame otherwise. A ripple or a count change re-renders it.
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .background(PaintBrush.verticalGradient(listOf(brand.railTop, brand.railBottom)))
    ) {
        if (collapsed) {
            CompactHomeRail(
                scope = state.scope,
                darkTheme = darkTheme,
                onScope = onScope,
                onExpand = onToggleSidebar,
                onNewCollection = { onNewFolder(null) },
                onToggleTheme = onToggleTheme,
                onTrash = onTrash,
                onSettings = onSettings,
            )
            return@Box
        }

        // The horizon sits behind the rows and gives the list a bottom, so a short folder list does
        // not end in a stretch of empty wash.
        RailArtwork(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(220.dp)
        )
        // The theme, trash and settings rows sit on the scene. A wash under them keeps the labels
        // legible against a snow cap without hiding the horizon entirely.
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(168.dp)
                .background(
                    PaintBrush.verticalGradient(
                        listOf(
                            Color.Transparent,
                            brand.railBottom.copy(alpha = 0.70f),
                            brand.railBottom.copy(alpha = 0.88f),
                        ),
                    ),
                )
        )

        Column(Modifier.fillMaxHeight()) {
            RailHeader(
                inDrawer = inDrawer,
                onToggleSidebar = onToggleSidebar,
                onNewFolder = { onNewFolder(null) },
            )

            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
            ) {
                RailSectionLabel("Collections")

                RailRow(
                    label = "All notes",
                    icon = Icons.AutoMirrored.Outlined.Notes,
                    selected = state.scope == Scope.All,
                    count = state.countByFolder.values.sum(),
                    onClick = { onScope(Scope.All) },
                )
                RailRow(
                    label = "Unfiled",
                    icon = Icons.Outlined.Inbox,
                    selected = state.scope == Scope.Unfiled,
                    count = state.countByFolder[null] ?: 0,
                    onClick = { onScope(Scope.Unfiled) },
                )

                FolderTree(
                    folders = state.folders,
                    parentId = null,
                    depth = 0,
                    scope = state.scope,
                    countByFolder = state.countByFolder,
                    expandedIds = expandedFolders,
                    onToggleExpand = onToggleFolder,
                    onScope = onScope,
                    onNewSubfolder = onNewFolder,
                    onRename = onRenameFolder,
                    onDelete = onDeleteFolder,
                    onExport = onExportFolder,
                )

                RailRow(
                    label = "Archive",
                    icon = Icons.Outlined.Archive,
                    selected = state.scope == Scope.Archive,
                    onClick = { onScope(Scope.Archive) },
                )

                if (state.tags.isNotEmpty()) {
                    RailSectionLabel("Tags")
                    state.tags.forEach { tag ->
                        var menu by remember(tag.id) { mutableStateOf(false) }
                        Box {
                            RailRow(
                                label = "#${tag.name}",
                                icon = Icons.AutoMirrored.Outlined.Label,
                                selected = (state.scope as? Scope.Tag)?.id == tag.id,
                                onClick = { onScope(Scope.Tag(tag.id, tag.name)) },
                                onLongClick = { menu = true },
                            )
                            AppMenu(menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text("Delete tag") },
                                    leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                                    onClick = { menu = false; onDeleteTag(tag.id) },
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(24.dp))
            }

            RailRow(
                label = if (darkTheme) "Light mode" else "Dark mode",
                icon = if (darkTheme) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                onClick = onToggleTheme,
            )
            RailRow(label = "Trash", icon = Icons.Outlined.Delete, onClick = onTrash)

            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ToolButton(
                    icon = Icons.Outlined.Settings,
                    label = "Settings",
                    onClick = onSettings,
                    size = 40.dp,
                )
            }
        }
    }
}

@Composable
private fun RailHeader(inDrawer: Boolean, onToggleSidebar: () -> Unit, onNewFolder: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SidebarToggle(
            label = if (inDrawer) "Hide folders" else "Collapse sidebar",
            collapsed = false,
            onClick = onToggleSidebar,
        )
        if (inDrawer) {
            Spacer(Modifier.weight(1f))
        } else {
            Text(
                "Notes",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.brand.railText,
                modifier = Modifier.weight(1f).padding(start = 8.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box {
            ToolButton(
                icon = Icons.Outlined.CreateNewFolder,
                label = "New collection",
                onClick = onNewFolder,
            )
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(7.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape)
            )
        }
    }
}

@Composable
private fun SidebarToggle(label: String, collapsed: Boolean, onClick: () -> Unit) {
    FilledTonalIconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
        Icon(
            imageVector = if (collapsed) Icons.Outlined.Menu else Icons.AutoMirrored.Outlined.MenuOpen,
            contentDescription = label,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun CompactHomeRail(
    scope: Scope,
    darkTheme: Boolean,
    onScope: (Scope) -> Unit,
    onExpand: () -> Unit,
    onNewCollection: () -> Unit,
    onToggleTheme: () -> Unit,
    onTrash: () -> Unit,
    onSettings: () -> Unit,
) {
    Column(Modifier.fillMaxHeight().fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.padding(vertical = 10.dp)) {
            SidebarToggle(label = "Expand sidebar", collapsed = true, onClick = onExpand)
        }
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CompactRailItem(Icons.AutoMirrored.Outlined.Notes, "All notes", scope == Scope.All) { onScope(Scope.All) }
            CompactRailItem(Icons.Outlined.Inbox, "Unfiled", scope == Scope.Unfiled) { onScope(Scope.Unfiled) }
            CompactRailItem(Icons.Outlined.Archive, "Archive", scope == Scope.Archive) { onScope(Scope.Archive) }
            CompactRailItem(Icons.Outlined.CreateNewFolder, "New collection", onClick = onNewCollection)
            HorizontalDivider(Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
            CompactRailItem(
                icon = if (darkTheme) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                label = if (darkTheme) "Light mode" else "Dark mode",
                onClick = onToggleTheme,
            )
            CompactRailItem(Icons.Outlined.Delete, "Trash", onClick = onTrash)
            CompactRailItem(Icons.Outlined.Settings, "Settings", onClick = onSettings)
        }
    }
}

@Composable
private fun CompactRailItem(icon: ImageVector, label: String, active: Boolean? = null, onClick: () -> Unit) {
    ToolButton(
        icon = icon,
        label = label,
        onClick = onClick,
        modifier = if (active == null) Modifier else Modifier.semantics { selected = active },
        selected = active == true,
        size = 48.dp,
        tint = if (active == true) null else MaterialTheme.brand.railText,
    )
}
