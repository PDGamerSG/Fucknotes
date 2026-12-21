package com.example.fucknotes.document.formats.html

import com.example.fucknotes.document.formats.hundredths

/** Style sheets as far as word processors use them on the clipboard: rules for a tag, a class, or both. */
internal class Css {
    private class Rule(val tag: String?, val className: String?, val id: String?, val declarations: Map<String, String>)

    private val byKey = HashMap<String, MutableList<Rule>>()
    /** Word's list levels: "l0:level1" to what it says about them. */
    val lists = HashMap<String, Map<String, String>>()
    private var count = 0

    fun add(sheet: String) {
        val text = strip(sheet)
        var at = 0
        while (at < text.length && count < MAX_RULES) {
            val open = text.indexOf('{', at)
            if (open < 0) break
            val selector = text.substring(at, open).trim()
            var depth = 1
            var end = open + 1
            while (end < text.length && depth > 0) { when (text[end]) { '{' -> depth++; '}' -> depth-- }; end++ }
            val body = text.substring(open + 1, maxOf(open + 1, end - 1))
            at = end
            if (selector.startsWith("@")) {
                if (selector.startsWith("@list")) lists[selector.removePrefix("@list").trim()] = declarations(body)
                // Rules for the screen or for print count as well as any; fonts and animations have no use here.
                else if (selector.startsWith("@media") && !selector.contains("dark")) add(body)
                continue
            }
            val declarations = declarations(body)
            if (declarations.isEmpty()) continue
            for (part in selector.split(',')) rule(part.trim(), declarations)
        }
    }

    private fun rule(selector: String, declarations: Map<String, String>) {
        if (selector.isEmpty() || selector.any { it in " >+~:[*" }) return
        val tag = selector.takeWhile { it != '.' && it != '#' }.lowercase().ifEmpty { null }
        val rest = selector.substring(tag?.length ?: 0)
        val className = if (rest.startsWith(".")) rest.drop(1) else null
        val id = if (rest.startsWith("#")) rest.drop(1) else null
        if (className?.contains('.') == true) return
        count++
        byKey.getOrPut(className ?: id ?: tag ?: return) { ArrayList(1) } += Rule(tag, className, id, declarations)
    }

    /** Everything the page says about [node], its own `style` last. */
    fun of(node: HtmlNode): Map<String, String> {
        val inline = node.attr("style")
        if (byKey.isEmpty() && inline == null) return emptyMap()
        val out = LinkedHashMap<String, String>()
        byKey[node.tag]?.forEach { if (it.className == null && it.id == null) out += it.declarations }
        for (name in node.classes) byKey[name]?.forEach { if (it.className != null && (it.tag == null || it.tag == node.tag)) out += it.declarations }
        node.attr("id")?.let { id -> byKey[id]?.forEach { if (it.id != null && (it.tag == null || it.tag == node.tag)) out += it.declarations } }
        inline?.let { out += declarations(it) }
        return out
    }

    companion object {
        private const val MAX_RULES = 20_000

        private fun strip(sheet: String): String {
            val out = StringBuilder(sheet.length)
            var at = 0
            while (at < sheet.length) {
                val comment = sheet.indexOf("/*", at)
                if (comment < 0) { out.append(sheet, at, sheet.length); break }
                out.append(sheet, at, comment)
                at = sheet.indexOf("*/", comment + 2).let { if (it < 0) sheet.length else it + 2 }
            }
            return out.toString().replace("<!--", " ").replace("-->", " ")
        }

        /** "a: b; c: d", where a value may hold a semicolon inside quotes or brackets. */
        fun declarations(text: String): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            var from = 0
            var quote = '\u0000'
            var brackets = 0
            fun take(to: Int) {
                val part = text.substring(from, to)
                val colon = part.indexOf(':')
                if (colon > 0) {
                    val name = part.substring(0, colon).trim().lowercase()
                    val value = part.substring(colon + 1).replace("!important", "").trim()
                    if (value.isNotEmpty()) {
                        out.remove(name)
                        // Inside a shorthand the later side wins, so sides are kept apart from the start.
                        if (name == "margin") sides(value)?.let { (t, r, b, l) -> out["margin-top"] = t; out["margin-right"] = r; out["margin-bottom"] = b; out["margin-left"] = l }
                        else out[name] = value
                    }
                }
                from = to + 1
            }
            for (i in text.indices) {
                val c = text[i]
                when {
                    quote != '\u0000' -> if (c == quote) quote = '\u0000'
                    c == '"' || c == '\'' -> quote = c
                    c == '(' -> brackets++
                    c == ')' -> brackets--
                    c == ';' && brackets <= 0 -> take(i)
                }
            }
            if (from < text.length) take(text.length)
            return out
        }

        private fun sides(value: String): List<String>? {
            val v = value.split(' ').filter { it.isNotBlank() }
            return when (v.size) {
                1 -> listOf(v[0], v[0], v[0], v[0])
                2 -> listOf(v[0], v[1], v[0], v[1])
                3 -> listOf(v[0], v[1], v[2], v[1])
                4 -> v
                else -> null
            }
        }

        /** A length in points; [em] is what one em, or 100%, comes to. */
        fun length(text: String?, em: Float = 11f): Float? {
            val value = text?.trim()?.lowercase()?.ifEmpty { null } ?: return null
            val number = value.takeWhile { it.isDigit() || it == '.' || it == '-' || it == '+' }
            val n = number.toFloatOrNull() ?: return null
            val points = when (value.substring(number.length).trim()) {
                "pt" -> n
                "px" -> n * 0.75f
                "in" -> n * 72f
                "cm" -> n * 72f / 2.54f
                "mm" -> n * 72f / 25.4f
                "pc" -> n * 12f
                "em", "rem" -> n * em
                "%" -> n * em / 100f
                "" -> if (n == 0f) 0f else return null
                else -> return null
            }
            return points.takeIf { it.isFinite() && it in -5000f..5000f }?.let(::hundredths)
        }

        /** An opaque colour, 0 for a see-through one, null for one that says nothing here. */
        fun color(text: String?): Int? {
            val value = text?.trim()?.lowercase() ?: return null
            if (value == "transparent") return 0
            if (value.startsWith("#")) {
                val hex = value.drop(1)
                val full = when (hex.length) {
                    3, 4 -> hex.take(3).map { "$it$it" }.joinToString("")
                    6, 8 -> hex.take(6)
                    else -> return null
                }
                if (hex.length == 8 && hex.endsWith("00") || hex.length == 4 && hex.endsWith("0")) return 0
                return full.toIntOrNull(16)?.let { it or 0xFF000000.toInt() }
            }
            if (value.startsWith("rgb")) {
                val parts = value.substringAfter('(').substringBefore(')').split(',', ' ', '/').filter { it.isNotBlank() }
                if (parts.size < 3) return null
                if (parts.size > 3 && (parts[3].removeSuffix("%").toFloatOrNull() ?: 1f) == 0f) return 0
                fun channel(part: String) = (if (part.endsWith("%")) part.dropLast(1).toFloatOrNull()?.times(2.55f) else part.toFloatOrNull())?.toInt()?.coerceIn(0, 255)
                val (r, g, b) = parts.take(3).map { channel(it) ?: return null }
                return 0xFF000000.toInt() or (r shl 16) or (g shl 8) or b
            }
            return NAMED[value]?.let { it or 0xFF000000.toInt() }
        }

        private val NAMED = mapOf(
            "black" to 0x000000, "white" to 0xFFFFFF, "red" to 0xFF0000, "green" to 0x008000, "blue" to 0x0000FF, "yellow" to 0xFFFF00,
            "orange" to 0xFFA500, "purple" to 0x800080, "gray" to 0x808080, "grey" to 0x808080, "silver" to 0xC0C0C0, "maroon" to 0x800000,
            "olive" to 0x808000, "lime" to 0x00FF00, "aqua" to 0x00FFFF, "cyan" to 0x00FFFF, "teal" to 0x008080, "navy" to 0x000080,
            "fuchsia" to 0xFF00FF, "magenta" to 0xFF00FF, "pink" to 0xFFC0CB, "brown" to 0xA52A2A, "gold" to 0xFFD700, "indigo" to 0x4B0082,
            "violet" to 0xEE82EE, "crimson" to 0xDC143C, "tomato" to 0xFF6347, "coral" to 0xFF7F50, "salmon" to 0xFA8072, "khaki" to 0xF0E68C,
            "darkblue" to 0x00008B, "darkgreen" to 0x006400, "darkred" to 0x8B0000, "darkgray" to 0xA9A9A9, "darkgrey" to 0xA9A9A9,
            "lightgray" to 0xD3D3D3, "lightgrey" to 0xD3D3D3, "lightblue" to 0xADD8E6, "lightgreen" to 0x90EE90, "lightyellow" to 0xFFFFE0,
            "dimgray" to 0x696969, "royalblue" to 0x4169E1, "steelblue" to 0x4682B4, "skyblue" to 0x87CEEB, "turquoise" to 0x40E0D0,
            "beige" to 0xF5F5DC, "ivory" to 0xFFFFF0, "whitesmoke" to 0xF5F5F5, "gainsboro" to 0xDCDCDC, "darkorange" to 0xFF8C00,
        )
    }
}
