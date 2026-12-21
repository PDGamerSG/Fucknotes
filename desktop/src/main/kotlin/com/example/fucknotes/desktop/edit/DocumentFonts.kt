package com.example.fucknotes.desktop.edit

import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.SystemFont
import com.example.fucknotes.document.ui.DocumentFonts
import org.jetbrains.skia.FontMgr
import java.util.concurrent.ConcurrentHashMap

/** The families a document can use: this computer's own. */
internal val desktopFonts: DocumentFonts by lazy { SystemFonts() }

private class SystemFonts : DocumentFonts {
    override val families: List<String> = with(FontMgr.default) { List(familiesCount) { getFamilyName(it) } }
        .filterNot { it.startsWith(".") }.distinctBy { it.lowercase() }.sortedBy { it.lowercase() }
    private val byName = families.associateBy { it.lowercase() }
    private val loaded = ConcurrentHashMap<String, FontFamily>()

    override fun family(name: String): FontFamily = loaded.getOrPut(name) { byName[name.trim().lowercase()]?.let(::systemFamily) ?: FontFamily.SansSerif }
}

@OptIn(ExperimentalTextApi::class)
internal fun systemFamily(name: String): FontFamily = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Bold).flatMap { weight -> listOf(FontStyle.Normal, FontStyle.Italic).map { SystemFont(name, weight, it) } },
)
