package com.example.fucknotes.desktop.edit

import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.platform.SystemFont
import com.example.fucknotes.document.ui.DocumentFonts
import com.example.fucknotes.document.ui.fonts.BundledFonts
import org.jetbrains.skia.FontMgr

/** The families a document can use: the bundled ones, which every device has, and this computer's own after them. */
internal val desktopFonts: DocumentFonts by lazy {
    BundledFonts(
        // Fonts with the same identity share one typeface, and a variable file holds every weight.
        load = { path, weight, style -> Font("$path@${weight.weight}", { read(path) }, weight, style, FontVariation.Settings(weight, style)) },
        systemFamilies = with(FontMgr.default) { List(familiesCount) { getFamilyName(it) } },
        loadSystem = ::systemFamily,
    )
}

private fun read(path: String): ByteArray = checkNotNull(BundledFonts::class.java.getResourceAsStream("/$path")) { "$path is missing" }.use { it.readBytes() }

@OptIn(ExperimentalTextApi::class)
internal fun systemFamily(name: String): FontFamily = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Bold).flatMap { weight -> listOf(FontStyle.Normal, FontStyle.Italic).map { SystemFont(name, weight, it) } },
)
