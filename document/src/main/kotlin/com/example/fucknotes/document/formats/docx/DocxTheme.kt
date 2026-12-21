package com.example.fucknotes.document.formats.docx

import com.example.fucknotes.document.formats.XmlNode

/** The theme's fonts and colours, which styles name instead of real ones. */
internal class DocxTheme(root: XmlNode?) {
    private val major: String?
    private val minor: String?
    private val colors: Map<String, Int>

    init {
        val elements = root?.child("a:themeElements")
        val fonts = elements?.child("a:fontScheme")
        fun latin(kind: String) = fonts?.path(kind, "a:latin")?.attr("typeface")?.takeIf { it.isNotBlank() }
        major = latin("a:majorFont")
        minor = latin("a:minorFont")
        colors = buildMap {
            for (node in elements?.child("a:clrScheme")?.children.orEmpty()) {
                val color = node.children.firstOrNull() ?: continue
                val hex = color.attr("lastClr") ?: color.attr("val")
                put(node.name.removePrefix("a:"), parseHex(hex) ?: continue)
            }
        }
    }

    fun font(name: String): String? = when {
        name.startsWith("major") -> major
        name.startsWith("minor") -> minor
        else -> null
    }

    /** Word's names for theme colours, with [tint] and [shade] as the two hex digits Word writes. */
    fun color(name: String?, tint: String? = null, shade: String? = null): Int? {
        val base = colors[ALIASES[name] ?: name ?: return null] ?: return null
        val lighter = tint?.toIntOrNull(16)?.let { 1f - it / 255f } ?: 0f
        val darker = shade?.toIntOrNull(16)?.let { it / 255f } ?: 1f
        return mix(base, lighter, darker)
    }

    /** A DrawingML colour: a plain one, or one of the theme's with its brightness changed. */
    fun drawingColor(holder: XmlNode?): Int? {
        val node = holder?.children?.firstOrNull() ?: return null
        val base = when (node.name) {
            "a:srgbClr" -> parseHex(node.attr("val"))
            "a:schemeClr" -> color(node.attr("val"))
            "a:sysClr" -> parseHex(node.attr("lastClr"))
            "a:prstClr" -> if (node.attr("val") == "white") -1 else 0xFF000000.toInt()
            else -> null
        } ?: return null
        val modulate = node.child("a:lumMod")?.attr("val")?.toFloatOrNull()?.div(100_000f) ?: 1f
        val offset = node.child("a:lumOff")?.attr("val")?.toFloatOrNull()?.div(100_000f) ?: 0f
        return mix(base, offset, if (offset > 0f) 1f else modulate)
    }

    private fun mix(color: Int, toWhite: Float, scale: Float): Int {
        fun channel(shift: Int): Int {
            val value = (color shr shift and 255) * scale
            return (value + (255 - value) * toWhite).toInt().coerceIn(0, 255) shl shift
        }
        return 0xFF000000.toInt() or channel(16) or channel(8) or channel(0)
    }

    companion object {
        private val ALIASES = mapOf(
            "text1" to "dk1", "dark1" to "dk1", "tx1" to "dk1", "background1" to "lt1", "light1" to "lt1", "bg1" to "lt1",
            "text2" to "dk2", "dark2" to "dk2", "tx2" to "dk2", "background2" to "lt2", "light2" to "lt2", "bg2" to "lt2",
            "hyperlink" to "hlink", "followedHyperlink" to "folHlink",
        )
    }
}

/** RRGGBB, with or without a hash, as an opaque colour. */
internal fun parseHex(text: String?): Int? {
    val hex = text?.trim()?.removePrefix("#") ?: return null
    return if (hex.length == 6) hex.toIntOrNull(16)?.let { it or 0xFF000000.toInt() } else null
}

internal fun hex(color: Int): String = (color and 0xFFFFFF).toString(16).uppercase().padStart(6, '0')
