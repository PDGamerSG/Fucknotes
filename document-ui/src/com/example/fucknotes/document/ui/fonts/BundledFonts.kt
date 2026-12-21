package com.example.fucknotes.document.ui.fonts

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import com.example.fucknotes.document.BuiltInStyles
import com.example.fucknotes.document.ui.DocumentFonts
import java.util.concurrent.ConcurrentHashMap

/**
 * The families both apps ship, and Word's own names mapped to the closest of them.
 *
 * Nothing is read until a family is drawn: a [FontFamily] here is only a list of descriptions, and
 * [load] should hand back one that opens its file when text is first measured with it.
 *
 * [load] gets a path below `document-ui/fonts`, such as `fonts/lora/Lora-Variable.ttf`. A variable
 * file holds every weight, so the loader must set the axis, or bold text comes out regular:
 * - Android: `Font(path, assets, weight, style, FontVariation.Settings(weight, style))`
 * - Desktop: `Font("$path@${weight.weight}", { bytes }, weight, style, FontVariation.Settings(weight, style))`
 *
 * The desktop's identity must name the weight too: fonts with the same identity share one typeface.
 */
class BundledFonts(
    private val load: (path: String, weight: FontWeight, style: FontStyle) -> Font,
    /** The names of the families installed on this device, listed after the bundled ones. */
    systemFamilies: List<String> = emptyList(),
    private val loadSystem: (String) -> FontFamily = { FontFamily.Default },
) : DocumentFonts {
    private val system = systemFamilies.filter { it.isNotBlank() && !it.startsWith(".") }
        .distinctBy { it.lowercase() }
        .filter { it.lowercase() !in bundledByName && it.lowercase() !in aliases }
        .sortedBy { it.lowercase() }
    private val systemByName = system.associateBy { it.lowercase() }
    private val loaded = ConcurrentHashMap<String, FontFamily>()

    override val families: List<String> = bundled.filter { it.listed }.map { it.name } + system

    override fun family(name: String): FontFamily = drawnAs(name).let { drawn ->
        loaded.getOrPut(drawn) { bundledByName[drawn.lowercase()]?.let(::build) ?: loadSystem(drawn) }
    }

    /** The family that draws text set in [name]; the document keeps the name it came with. */
    fun drawnAs(name: String): String {
        val key = name.trim().lowercase()
        bundledByName[key]?.let { return it.name }
        aliases[key]?.let { return it }
        // Word's twins win over an installed original, so that lines break alike on every device.
        systemByName[key]?.let { return it }
        return when {
            "mono" in key || "code" in key || "courier" in key || "console" in key -> "Cousine"
            "sans" in key -> BuiltInStyles.DEFAULT_FONT
            "serif" in key || "roman" in key || "garamond" in key || "times" in key -> "Tinos"
            "hand" in key || "script" in key -> "Caveat"
            else -> BuiltInStyles.DEFAULT_FONT
        }
    }

    private fun build(family: Bundled): FontFamily = FontFamily(family.files.map { (file, weight, style) ->
        load("fonts/${family.folder}/$file", weight, style)
    })

    internal class Bundled(val name: String, val kind: Kind, prefix: String = name.replace(" ", ""), val listed: Boolean = true) {
        val folder = prefix.lowercase()
        val files: List<Triple<String, FontWeight, FontStyle>> = buildList {
            val w = FontWeight.Normal
            val b = FontWeight.Bold
            val n = FontStyle.Normal
            val i = FontStyle.Italic
            when (kind) {
                Kind.STATIC -> {
                    add(Triple("$prefix-Regular.ttf", w, n)); add(Triple("$prefix-Bold.ttf", b, n))
                    add(Triple("$prefix-Italic.ttf", w, i)); add(Triple("$prefix-BoldItalic.ttf", b, i))
                }
                Kind.STATIC_UPRIGHT -> { add(Triple("$prefix-Regular.ttf", w, n)); add(Triple("$prefix-Bold.ttf", b, n)) }
                Kind.STATIC_ITALIC -> { add(Triple("$prefix-Regular.ttf", w, n)); add(Triple("$prefix-Italic.ttf", w, i)) }
                Kind.SINGLE -> add(Triple("$prefix-Regular.ttf", w, n))
                Kind.VARIABLE -> {
                    add(Triple("$prefix-Variable.ttf", w, n)); add(Triple("$prefix-Variable.ttf", b, n))
                    add(Triple("$prefix-VariableItalic.ttf", w, i)); add(Triple("$prefix-VariableItalic.ttf", b, i))
                }
                Kind.VARIABLE_UPRIGHT -> { add(Triple("$prefix-Variable.ttf", w, n)); add(Triple("$prefix-Variable.ttf", b, n)) }
            }
        }
    }

    /** Which files a family has. A style without a file of its own is slanted or thickened by the text engine. */
    internal enum class Kind { STATIC, STATIC_UPRIGHT, STATIC_ITALIC, SINGLE, VARIABLE, VARIABLE_UPRIGHT }

    companion object {
        internal val bundled = listOf(
            Bundled("Carlito", Kind.STATIC),
            Bundled("Caladea", Kind.STATIC),
            Bundled("Arimo", Kind.VARIABLE),
            Bundled("Tinos", Kind.STATIC),
            Bundled("Cousine", Kind.STATIC),
            Bundled("Gelasio", Kind.VARIABLE),
            Bundled("Abril Fatface", Kind.SINGLE),
            Bundled("Architects Daughter", Kind.SINGLE),
            Bundled("Atkinson Hyperlegible Next", Kind.VARIABLE),
            Bundled("Bebas Neue", Kind.SINGLE),
            Bundled("Caveat", Kind.VARIABLE_UPRIGHT),
            Bundled("Cinzel", Kind.VARIABLE_UPRIGHT),
            Bundled("Comic Relief", Kind.STATIC_UPRIGHT),
            Bundled("Dancing Script", Kind.VARIABLE_UPRIGHT),
            Bundled("DM Serif Display", Kind.STATIC_ITALIC),
            Bundled("Figtree", Kind.VARIABLE),
            Bundled("Inter", Kind.VARIABLE),
            Bundled("JetBrains Mono", Kind.VARIABLE),
            Bundled("Kalam", Kind.STATIC_UPRIGHT),
            Bundled("Libre Baskerville", Kind.VARIABLE),
            Bundled("Lora", Kind.VARIABLE),
            Bundled("Noto Sans Devanagari", Kind.VARIABLE_UPRIGHT),
            Bundled("Noto Serif Devanagari", Kind.VARIABLE_UPRIGHT),
            Bundled("Oswald", Kind.VARIABLE_UPRIGHT),
            Bundled("Patrick Hand", Kind.SINGLE),
            Bundled("Permanent Marker", Kind.SINGLE),
            Bundled("Playfair Display", Kind.VARIABLE),
            Bundled("Poppins", Kind.STATIC),
            Bundled("Quicksand", Kind.VARIABLE_UPRIGHT),
            Bundled("Special Elite", Kind.SINGLE),
            // For equations. As a text font it would only be a second, plainer sans in the menu.
            Bundled("Noto Sans Math", Kind.SINGLE, listed = false),
        )
        internal val bundledByName = bundled.associateBy { it.name.lowercase() }

        /** Twins share their original's letter widths. The others are the nearest in width and look. */
        internal val aliases: Map<String, String> = buildMap {
            fun map(to: String, vararg names: String) = names.forEach { put(it.lowercase(), to) }
            map("Carlito", "Calibri", "Calibri Light", "Calibri (Body)", "Candara", "Corbel")
            map("Atkinson Hyperlegible Next", "Aptos", "Aptos Display", "Aptos Light", "Aptos SemiBold")
            map("Carlito", "Aptos Narrow")
            map("Caladea", "Cambria", "Constantia", "Palatino", "Palatino Linotype", "Book Antiqua")
            map("Noto Sans Math", "Cambria Math")
            map("Arimo", "Arial", "Helvetica", "Helvetica Neue", "Liberation Sans", "Tahoma", "Microsoft Sans Serif")
            map("Tinos", "Times New Roman", "Times", "Liberation Serif", "Garamond", "EB Garamond")
            map("Cousine", "Courier New", "Courier", "Liberation Mono", "Aptos Mono", "Lucida Console")
            map("Gelasio", "Georgia", "Aptos Serif")
            map("JetBrains Mono", "Consolas", "Menlo", "Monaco", "SF Mono", "Cascadia Code", "Cascadia Mono", "Fira Code", "Source Code Pro")
            map("Comic Relief", "Comic Sans MS", "Comic Sans", "Comic Neue", "Chalkboard")
            map("Figtree", "Segoe UI", "Trebuchet MS", "Gill Sans", "Gill Sans MT")
            map("Inter", "Verdana", "Roboto", "Open Sans", "San Francisco")
            map("Poppins", "Century Gothic", "Futura", "Avenir", "Avenir Next", "Montserrat")
            map("Libre Baskerville", "Baskerville", "Baskerville Old Face", "Century Schoolbook", "Bookman Old Style")
            map("Playfair Display", "Didot", "Bodoni MT", "Bodoni 72")
            map("Oswald", "Impact", "Franklin Gothic Medium", "Haettenschweiler")
            map("Dancing Script", "Brush Script MT", "Lucida Handwriting", "Segoe Script")
            map("Caveat", "Segoe Print", "Bradley Hand", "Bradley Hand ITC", "Ink Free")
            map("Noto Sans Devanagari", "Mangal", "Nirmala UI", "Aparajita", "Utsaah", "Kohinoor Devanagari")
            map("Noto Serif Devanagari", "Kokila", "Sanskrit Text", "Devanagari MT")
        }
    }
}
