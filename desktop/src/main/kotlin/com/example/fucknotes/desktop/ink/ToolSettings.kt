package com.example.fucknotes.desktop.ink

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.fucknotes.desktop.dataDirectory
import com.example.fucknotes.desktop.desktopJson
import com.example.fucknotes.desktop.writeAtomically
import kotlinx.serialization.Serializable
import java.nio.file.Files
import java.nio.file.Path

/** What the tool bar remembers from one note to the next. */
@Serializable
internal data class ToolChoice(
    val tray: List<PenPreset> = DefaultPenTray,
    val pen: Int = 0,
    val tool: InkTool = InkTool.PEN,
    val shape: InkShape = InkShape.LINE,
    val cleanShapes: Boolean = false,
    val eraserRadius: Int = 6,
) {
    val preset: PenPreset get() = tray[pen]

    fun withPen(index: Int) = if (index in tray.indices) copy(pen = index, tool = tray[index].tool) else this

    /** The slot last used for [wanted], or the first there is. */
    fun withKind(wanted: InkTool): ToolChoice =
        if (preset.tool == wanted) copy(tool = wanted) else withPen(tray.indexOfFirst { it.tool == wanted })

    fun withPreset(changed: PenPreset) =
        copy(tray = tray.mapIndexed { i, old -> if (i == pen) changed.copy(widthDp = changed.widthDp.coerceIn(changed.widthRange)) else old },
            tool = if (tool.isBrush) changed.tool else tool)

    /** A file from another version, or one edited by hand, must not leave the bar without a pen. */
    fun sound(): ToolChoice {
        val pens = tray.filter { it.tool.isBrush && it.widthDp.isFinite() }.map { it.copy(widthDp = it.widthDp.coerceIn(it.widthRange)) }
            .ifEmpty { DefaultPenTray }
        val at = pen.coerceIn(pens.indices)
        return copy(tray = pens, pen = at, tool = if (tool.isBrush) pens[at].tool else tool,
            eraserRadius = eraserRadius.coerceIn(EraserRadiusRange))
    }
}

/** The one [ToolChoice] of the app, kept in a small file. Without a [file] it only lasts as long as the app runs. */
internal class ToolSettings(private val file: Path?) {
    var choice: ToolChoice by mutableStateOf(
        file?.takeIf(Files::exists)?.let { runCatching { desktopJson.decodeFromString<ToolChoice>(Files.readString(it)).sound() }.getOrNull() }
            ?: ToolChoice())
        private set

    fun change(edit: (ToolChoice) -> ToolChoice) { choice = edit(choice) }

    /** Losing the choice of a pen is not worth interrupting anyone for, so a failure is let go. */
    fun save(value: ToolChoice) {
        val file = file ?: return
        runCatching {
            Files.createDirectories(file.parent)
            writeAtomically(file, desktopJson.encodeToString(value))
        }
    }

    companion object {
        val shared by lazy { ToolSettings(dataDirectory().resolve("ink-tools.json")) }
    }
}
