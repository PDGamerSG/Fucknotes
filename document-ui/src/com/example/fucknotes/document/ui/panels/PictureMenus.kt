package com.example.fucknotes.document.ui.panels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.ui.toolbar.Check
import com.example.fucknotes.document.ui.toolbar.Field
import com.example.fucknotes.document.ui.toolbar.Glyphs
import com.example.fucknotes.document.ui.toolbar.Label
import com.example.fucknotes.document.ui.toolbar.LocalEditorUi
import com.example.fucknotes.document.ui.toolbar.LocalSkin
import com.example.fucknotes.document.ui.toolbar.MenuRow
import com.example.fucknotes.document.ui.toolbar.NumberField
import com.example.fucknotes.document.ui.toolbar.Rule
import com.example.fucknotes.document.ui.toolbar.Setting
import com.example.fucknotes.document.ui.toolbar.TextButton
import com.example.fucknotes.document.ui.toolbar.image
import com.example.fucknotes.document.ui.toolbar.number
import kotlin.math.abs

private const val SMALLEST = 10f

/** The whole picture's size before cropping, from what shows of it now. */
private val ImageBlock.fullWidth get() = width / (cropRight - cropLeft)
private val ImageBlock.fullHeight get() = height / (cropBottom - cropTop)

@Composable
internal fun PictureSizeMenu() {
    val ui = LocalEditorUi.current
    val image = ui.controller.selection.image ?: return
    var locked by remember { mutableStateOf(true) }
    val room = ui.controller.document.setup.contentWidth
    val ratio = image.height / image.width
    fun width(to: Float) = ui.image { it.copy(width = to, height = if (locked) to * ratio else it.height) }
    fun height(to: Float) = ui.image { it.copy(height = to, width = if (locked) to / ratio else it.width) }
    Column(Modifier.padding(8.dp)) {
        Setting("Width") { LengthField(image.width, { width(it) }, "Picture width", from = SMALLEST, to = 1500f) }
        Setting("Height") { LengthField(image.height, { height(it) }, "Picture height", from = SMALLEST, to = 1500f) }
        Check("Keep the proportions", locked, { locked = it })
        Rule()
        for ((name, part) in listOf("Full width" to 1f, "Half" to 0.5f, "A third" to 1 / 3f))
            MenuRow(name, { ui.image { it.copy(width = room * part, height = room * part * ratio) } }, icon = if (part == 1f) Glyphs.fitWidth else null)
    }
}

/** How much is cut from each side, in hundredths of the picture. What stays keeps its scale. */
@Composable
internal fun CropMenu() {
    val ui = LocalEditorUi.current
    val image = ui.controller.selection.image ?: return
    fun crop(left: Float = image.cropLeft, top: Float = image.cropTop, right: Float = image.cropRight, bottom: Float = image.cropBottom) =
        ui.image { it.copy(cropLeft = left, cropTop = top, cropRight = right, cropBottom = bottom, width = it.fullWidth * (right - left), height = it.fullHeight * (bottom - top)) }
    Column(Modifier.padding(8.dp)) {
        val most = 95f
        Setting("Left") { NumberField(image.cropLeft * 100, { crop(left = it / 100) }, "Crop left", unit = "%", range = 0f..(image.cropRight * 100 - 5f).coerceIn(0f, most)) }
        Setting("Right") { NumberField((1 - image.cropRight) * 100, { crop(right = 1 - it / 100) }, "Crop right", unit = "%", range = 0f..((1 - image.cropLeft) * 100 - 5f).coerceIn(0f, most)) }
        Setting("Top") { NumberField(image.cropTop * 100, { crop(top = it / 100) }, "Crop top", unit = "%", range = 0f..(image.cropBottom * 100 - 5f).coerceIn(0f, most)) }
        Setting("Bottom") { NumberField((1 - image.cropBottom) * 100, { crop(bottom = 1 - it / 100) }, "Crop bottom", unit = "%", range = 0f..((1 - image.cropTop) * 100 - 5f).coerceIn(0f, most)) }
        Rule()
        val shown = image.width / image.height
        for ((name, shape) in listOf("Square" to 1f, "Wide, 16 to 9" to 16 / 9f, "Photo, 4 to 3" to 4 / 3f)) MenuRow(name, {
            // The largest part of that shape around the middle of what shows now.
            val (w, h) = if (shown > shape) shape / shown to 1f else 1f to shown / shape
            val cutX = (image.cropRight - image.cropLeft) * (1 - w) / 2
            val cutY = (image.cropBottom - image.cropTop) * (1 - h) / 2
            crop(image.cropLeft + cutX, image.cropTop + cutY, image.cropRight - cutX, image.cropBottom - cutY)
        })
        MenuRow("Whole picture", { crop(0f, 0f, 1f, 1f) }, enabled = image.cropLeft > 0f || image.cropTop > 0f || image.cropRight < 1f || image.cropBottom < 1f)
    }
}

@Composable
internal fun RotateMenu() {
    val ui = LocalEditorUi.current
    val image = ui.controller.selection.image ?: return
    fun turn(to: Float) = ui.image { it.copy(rotation = ((to % 360f) + 360f) % 360f) }
    Column(Modifier.padding(8.dp)) {
        MenuRow("Turn left", { turn(image.rotation - 90f) }, icon = Glyphs.rotateLeft)
        MenuRow("Turn right", { turn(image.rotation + 90f) }, icon = Glyphs.rotateRight)
        Setting("Angle") { NumberField(image.rotation, { turn(it) }, "Angle", unit = "°", step = 5f, range = -360f..360f) }
        if (image.rotation != 0f) MenuRow("Straighten", { turn(0f) })
    }
}

@Composable
internal fun PictureBorderMenu() {
    val ui = LocalEditorUi.current
    val image = ui.controller.selection.image ?: return
    Column(Modifier.padding(8.dp)) {
        MenuRow("No border", { ui.image { it.copy(borderWidth = 0f) } }, selected = image.borderWidth == 0f)
        for ((name, width) in listOf("Fine" to 0.75f, "Medium" to 1.5f, "Thick" to 3f)) MenuRow(name, {
            ui.image { it.copy(borderWidth = width, borderColor = if (it.borderColor == 0) 0xFF000000.toInt() else it.borderColor) }
        }, selected = image.borderWidth == width, detail = "${number(width)} pt")
        Rule()
        Setting("Colour") {
            ColorChoice(image.borderColor.takeIf { it != 0 }, "Border colour") { color ->
                ui.image { it.copy(borderColor = color ?: 0, borderWidth = if (color == null) 0f else if (it.borderWidth == 0f) 0.75f else it.borderWidth) }
            }
        }
        Setting("Width") { NumberField(image.borderWidth, { width -> ui.image { it.copy(borderWidth = width, borderColor = if (it.borderColor == 0) 0xFF000000.toInt() else it.borderColor) } },
            "Picture border width", unit = " pt", step = 0.5f, range = 0f..20f) }
    }
}

@Composable
internal fun CornerMenu() {
    val ui = LocalEditorUi.current
    val image = ui.controller.selection.image ?: return
    val round = minOf(image.width, image.height) / 2
    Column(Modifier.padding(8.dp)) {
        for ((name, radius) in listOf("Square" to 0f, "Soft" to 8f, "Round" to 20f, "Full" to round))
            MenuRow(name, { ui.image { it.copy(cornerRadius = radius) } }, selected = abs(image.cornerRadius - radius) < 0.01f)
        Rule()
        Setting("Radius") { NumberField(image.cornerRadius, { radius -> ui.image { it.copy(cornerRadius = radius) } }, "Corner radius", unit = " pt", range = 0f..round) }
    }
}

@Composable
internal fun PictureTextForm(caption: Boolean) {
    val ui = LocalEditorUi.current
    val skin = LocalSkin.current
    val image = ui.controller.selection.image ?: return
    var text by remember { mutableStateOf(if (caption) image.caption else image.alt) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    fun save() {
        ui.image { if (caption) it.copy(caption = text.trim()) else it.copy(alt = text.trim()) }
        ui.closeAll()
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label(if (caption) "Printed under the picture." else "Read aloud to people who cannot see the picture.", Modifier.padding(horizontal = 2.dp), skin.small, skin.muted, maxLines = 2)
        Field(text, { text = it }, if (caption) "Caption" else "What the picture shows", Modifier.fillMaxWidth(), lines = 2, focus = focus, onDone = { save() })
        Row(Modifier.align(Alignment.End)) { TextButton("Save", { save() }, filled = true) }
    }
}
