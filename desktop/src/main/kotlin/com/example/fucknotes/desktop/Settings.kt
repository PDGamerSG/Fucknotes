package com.example.fucknotes.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.fucknotes.desktop.library.SortOrder
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path

internal enum class ThemeMode(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark") }

/** The paper a new notebook or canvas starts with. The numbers are what Android's own sheet offers. */
@Serializable
internal data class Paper(
    val style: String = "DOTTED",
    val color: Int = COLORS.first(),
    val lineColor: Int = LINE_COLORS.first(),
    val spacing: Int = 24,
    val format: String = "A4",
) {
    companion object {
        val STYLES = listOf("PLAIN" to "Plain", "LINED" to "Lined", "GRID" to "Grid", "DOTTED" to "Dotted")
        val FORMATS = listOf("A4", "A5", "B5", "LETTER")
        val COLORS = listOf(0xFFF1F5FA.toInt(), 0xFFFFFFFF.toInt(), 0xFFFBF3DE.toInt(), 0xFFEDF3EC.toInt())
        val COLOR_NAMES = listOf("Mist", "White", "Cream", "Sage")
        val LINE_COLORS = listOf(0xFF8795AA.toInt(), 0xFFA9C8F0.toInt(), 0xFFE58A8A.toInt(), 0xFF6C4CE0.toInt())
        val LINE_COLOR_NAMES = listOf("Grey", "Blue", "Red", "Violet")
    }
}

@Serializable
internal data class SavedTabs(val notes: List<String> = emptyList(), val active: Int = 0)

@Serializable
internal data class WindowPlace(val x: Int = 0, val y: Int = 0, val width: Int = 1280, val height: Int = 820, val maximized: Boolean = false)

@Serializable
internal data class DesktopSettings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val accent: Accent = Accent.INDIGO,
    /** On top of what the system says. */
    val lessMotion: Boolean = false,
    val paper: Paper = Paper(),
    val sort: SortOrder = SortOrder.MANUAL,
    val grid: Boolean = false,
    val sidebar: Boolean = true,
    val list: Boolean = true,
    val sidebarWidth: Int = 216,
    val listWidth: Int = 296,
    val collapsedFolders: Set<String> = emptySet(),
    val window: WindowPlace? = null,
    /** Open tabs, for each library by its folder's name. */
    val tabs: Map<String, SavedTabs> = emptyMap(),
    /** Salt and hash of the passcode that opens locked notes on this computer; blank when there is none. */
    val passcode: String = "",
    /** The notes that were locked on this computer. Only these open with the passcode. */
    val lockedHere: Set<String> = emptySet(),
)

/** The choices made on this computer. They do not travel. */
internal class SettingsStore(private val path: Path?) {
    var value by mutableStateOf(read())
        private set

    private fun read(): DesktopSettings =
        path?.let { runCatching { json.decodeFromString<DesktopSettings>(Files.readString(it)) }.getOrNull() } ?: DesktopSettings()

    /** Saved at once: the file is small and choices are rare. Window moves come in through [remember]. */
    fun update(change: DesktopSettings.() -> DesktopSettings) {
        remember(change)
        save()
    }

    /** Kept in memory until the next [save], for what changes many times a second. */
    fun remember(change: DesktopSettings.() -> DesktopSettings) { value = value.change() }

    fun save() {
        val path = path ?: return
        runCatching {
            Files.createDirectories(path.parent)
            writeAtomically(path, json.encodeToString(value))
        }
    }

    private companion object {
        /** A value from a newer build falls back to its default instead of losing all the others. */
        val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    }
}
