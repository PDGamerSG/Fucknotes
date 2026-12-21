package com.example.fucknotes.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.example.fucknotes.ui.theme.brand

/** Every menu in the app, made of the same material as the bars it opens from. */
@Composable
fun AppMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    /** Extra distance from what opened it; a button inside a bar needs [BelowBar] to clear the bar. */
    offset: DpOffset = DpOffset.Zero,
    content: @Composable ColumnScope.() -> Unit,
) {
    val brand = MaterialTheme.brand
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        offset = offset,
        shape = RoundedCornerShape(18.dp),
        containerColor = brand.chrome,
        tonalElevation = 0.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, brand.chromeBorder),
        content = content,
    )
}

/** From the foot of a bar button to a clear gap under the bar it sits in. */
val BelowBar = DpOffset(0.dp, 12.dp)

/** A quiet heading over a group of menu rows. */
@Composable
fun AppMenuLabel(text: String) = Text(
    text,
    style = MaterialTheme.typography.labelSmall,
    color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 2.dp),
)

/** One row: its icon, its name, and a switch or a mark at the end when it has a state. */
@Composable
fun AppMenuItem(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    danger: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .padding(horizontal = 6.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 36.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = if (danger) scheme.error else scheme.onSurfaceVariant)
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (danger) scheme.error else scheme.onSurface,
            modifier = Modifier.weight(1f, fill = true),
        )
        // A switch reserves far more height than a row this size has; it is drawn small instead.
        trailing?.let { Box(Modifier.size(width = 34.dp, height = 24.dp), contentAlignment = Alignment.Center) { it() } }
    }
}
