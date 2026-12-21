package com.example.fucknotes.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.fucknotes.ui.theme.Radii
import com.example.fucknotes.ui.theme.brand

/**
 * The app's floating chrome.
 *
 * Everything that hovers over a page — the toolbars, the zoom readout, the page counter, the create
 * menu — is the same material: a soft-cornered panel with one hairline and a low, wide shadow. It is
 * defined once here so a new control cannot drift into being a slightly different white.
 */
@Composable
fun FloatingPanel(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(Radii.pill),
    elevation: Dp = 10.dp,
    content: @Composable () -> Unit,
) {
    val brand = MaterialTheme.brand
    Box(
        modifier
            .shadow(elevation, shape, ambientColor = Color(0x14000000), spotColor = Color(0x1F000000))
            .clip(shape)
            .background(brand.chrome)
            .border(1.dp, brand.chromeBorder, shape),
        content = { content() },
    )
}

/**
 * A control at writing-app scale.
 *
 * Material's `IconButton` reserves a 48 dp target, which is right for a form and wrong for a bar
 * that sits above a page all day; this is a plain clickable box, so eight tools and a pen tray fit
 * in one short row without the bar eating the sheet.
 */
@Composable
fun ToolButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    size: Dp = 40.dp,
    iconSize: Dp = 21.dp,
    /**
     * The selected disc, drawn inside the touch target rather than as all of it: a disc the size of
     * the target touches the bar's edge wherever the button sits at an end, and reads as a bar
     * that has been cut. Defaults to a ring of air equal to the pen swatches' own.
     */
    discSize: Dp = size - 8.dp,
    tint: Color? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String = "Hide controls",
) {
    val scheme = MaterialTheme.colorScheme
    val touches = remember { MutableInteractionSource() }
    val pressed by touches.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) 0.86f else 1f, spring(dampingRatio = 0.55f, stiffness = 900f), label = "press")
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .then(if (onLongClick == null) Modifier.clickable(touches, ripple(), enabled = enabled, role = Role.Button, onClick = onClick)
                else Modifier.combinedClickable(touches, ripple(), enabled = enabled, role = Role.Button,
                    onLongClickLabel = onLongClickLabel, onLongClick = onLongClick, onClick = onClick)),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Box(Modifier.size(discSize).background(scheme.primaryContainer, CircleShape))
        Icon(
            icon,
            contentDescription = label,
            modifier = Modifier.size(iconSize).graphicsLayer { scaleX = press; scaleY = press },
            tint = when {
                !enabled -> scheme.onSurfaceVariant.copy(alpha = 0.35f)
                selected -> tint ?: scheme.primary
                else -> tint ?: scheme.onSurfaceVariant
            },
        )
    }
}

/** A floating readout — the zoom percentage, the page counter — optionally with a leading icon. */
@Composable
fun StatusChip(
    text: String,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(Radii.pill)
    Row(
        modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.let {
            it()
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.surface,
        )
        trailing?.let {
            Spacer(Modifier.width(6.dp))
            it()
        }
    }
}

/** A thin vertical rule used to group tools inside a floating bar. */
@Composable
fun ToolDivider(modifier: Modifier = Modifier, height: Dp = 20.dp) {
    Box(
        modifier
            .padding(horizontal = 4.dp)
            .size(width = 1.dp, height = height)
            .background(MaterialTheme.colorScheme.outlineVariant)
    )
}

/**
 * Keeps the system bars hidden inside a dialog or bottom sheet.
 *
 * The activity hides them, but every dialog is its own window with its own insets controller, so
 * opening the pages sheet used to bring the status bar back over the toolbar. Called once from the
 * top of a dialog's content, this finds the dialog's window and applies the same immersive policy.
 */
@Composable
fun ImmersiveDialogWindow() {
    val view = LocalView.current
    LaunchedEffect(view) {
        var node: Any? = view
        var window: android.view.Window? = null
        while (node != null && window == null) {
            window = (node as? DialogWindowProvider)?.window
            node = (node as? android.view.View)?.parent
        }
        val target = window ?: return@LaunchedEffect
        WindowCompat.setDecorFitsSystemWindows(target, false)
        WindowInsetsControllerCompat(target, target.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }
}
