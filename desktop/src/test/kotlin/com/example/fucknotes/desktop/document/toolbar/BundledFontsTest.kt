package com.example.fucknotes.desktop.document.toolbar

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.renderComposeScene
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.fucknotes.document.BuiltInStyles
import com.example.fucknotes.document.ui.fonts.BundledFonts
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalComposeUiApi::class)
class BundledFontsTest {
    private val families = BundledFonts.bundled.map { it.name }

    /** Dark pixels of a word, and the picture itself to tell two styles apart. */
    private fun ink(family: FontFamily, weight: FontWeight, style: FontStyle, text: String = "Hamburg"): Pair<Int, List<Int>> =
        renderComposeScene(360, 90) {
            BasicText(text, Modifier.fillMaxSize().background(Color.White).padding(6.dp), TextStyle(Color.Black, 44.sp, weight, style, fontFamily = family))
        }.use { image ->
            val bitmap = Bitmap().apply { allocN32Pixels(image.width, image.height) }
            image.readPixels(bitmap)
            val pixels = (0 until image.height).flatMap { y -> (0 until image.width).map { x -> bitmap.getColor(x, y) and 0xFF } }
            pixels.sumOf { 255 - it } / 255 to pixels
        }

    @Test fun everyFileIsThereWithItsLicence() {
        for (family in BundledFonts.bundled) {
            for ((file, _, _) in family.files) assertTrue(file, File("../document-ui/fonts/fonts/${family.folder}/$file").isFile)
            assertTrue(family.name, listOf("OFL.txt", "LICENSE.txt").any { File("../document-ui/fonts/fonts/${family.folder}/$it").isFile })
        }
        val used = BundledFonts.bundled.flatMap { f -> f.files.map { it.first } }.toSet()
        assertEquals("files nobody loads", emptyList<String>(), File("../document-ui/fonts/fonts").walk().filter { it.extension == "ttf" && it.name !in used }.map { it.name }.toList())
    }

    @Test fun boldIsHeavierAndItalicIsSlantedInEveryFamily() {
        val fallback = ink(FontFamily.SansSerif, FontWeight.Normal, FontStyle.Normal).second
        for (name in families) {
            val family = testFonts.family(name)
            val (regular, plain) = ink(family, FontWeight.Normal, FontStyle.Normal)
            val (bold, _) = ink(family, FontWeight.Bold, FontStyle.Normal)
            assertTrue("$name: bold $bold, regular $regular", bold > regular * 1.03)
            assertNotEquals("$name italic", plain, ink(family, FontWeight.Normal, FontStyle.Italic).second)
            assertTrue("$name: bold italic", ink(family, FontWeight.Bold, FontStyle.Italic).first > ink(family, FontWeight.Normal, FontStyle.Italic).first * 1.03)
            assertNotEquals("$name drew the system font", fallback, plain)
        }
    }

    @Test fun nothingIsReadBeforeItIsDrawn() {
        val read = mutableListOf<String>()
        val fonts = BundledFonts({ path, weight, style -> androidx.compose.ui.text.platform.Font(path, { read += path; ByteArray(0) }, weight, style) })
        assertEquals(30, fonts.families.size)
        fonts.families.forEach(fonts::family)
        assertEquals(emptyList<String>(), read)
    }

    @Test fun wordsNamesFindTheirTwins() {
        fun check(name: String, twin: String) = assertEquals(twin, testFonts.drawnAs(name))
        check("Calibri", "Carlito"); check("CALIBRI ", "Carlito"); check("Cambria", "Caladea"); check("Arial", "Arimo"); check("Helvetica", "Arimo")
        check("Times New Roman", "Tinos"); check("Courier New", "Cousine"); check("Georgia", "Gelasio"); check("Consolas", "JetBrains Mono")
        check("Comic Sans MS", "Comic Relief"); check("Aptos", "Atkinson Hyperlegible Next"); check("lora", "Lora")
        check("Nobody Mono", "Cousine"); check("Nobody Knows", BuiltInStyles.DEFAULT_FONT)
        for (to in BundledFonts.aliases.values) assertTrue(to, to in families)
    }

    @Test fun installedFamiliesFollowTheBundledOnes() {
        val fonts = BundledFonts({ _, _, _ -> error("not needed") }, listOf("Zapfino", ".Hidden UI", "Arial", "Lora", "Avenir Black"), { FontFamily.Monospace })
        assertEquals(listOf("Avenir Black", "Zapfino"), fonts.families.takeLast(2))
        assertEquals("a twin wins over an installed original", 1, fonts.families.count { it == "Lora" })
        assertTrue("Arial" !in fonts.families)
        assertEquals(FontFamily.Monospace, fonts.family("zapfino"))
    }

    /** A sheet with every family in its four styles, to be looked at. */
    @Test fun specimen() {
        renderComposeScene(1500, 34 * families.size + 40) {
            Column(Modifier.fillMaxSize().background(Color.White).padding(16.dp)) {
                for (name in families) Row(Modifier.padding(vertical = 2.dp)) {
                    for ((weight, style) in listOf(FontWeight.Normal to FontStyle.Normal, FontWeight.Bold to FontStyle.Normal, FontWeight.Normal to FontStyle.Italic, FontWeight.Bold to FontStyle.Italic))
                        BasicText(if (weight == FontWeight.Normal && style == FontStyle.Normal) "$name नमस्ते" else "Hamburg नमस्ते 1234", Modifier.width(if (weight == FontWeight.Normal && style == FontStyle.Normal) 440.dp else 340.dp),
                            TextStyle(Color.Black, 21.sp, weight, style, fontFamily = testFonts.family(name)), maxLines = 1)
                }
            }
        }.use { File("build/document-toolbar/fonts.png").apply { parentFile.mkdirs() }.writeBytes(checkNotNull(it.encodeToData(EncodedImageFormat.PNG)).bytes) }
    }
}
