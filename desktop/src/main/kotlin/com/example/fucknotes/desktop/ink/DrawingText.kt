package com.example.fucknotes.desktop.ink

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

/**
 * A note's `drawingJson` cut into its strokes without reading them.
 *
 * Each stroke keeps the exact text it was stored in. What the desktop does not touch goes back
 * byte for byte, and fields a newer build may add stay where they are, on the page and on a stroke.
 */
internal class DrawingText private constructor(private val before: String, private val after: String, val strokes: List<String>) {
    /** Null when the text is not a drawing this build understands; such a note must not be written over. */
    companion object {
        val Empty = DrawingText("""{"strokes":[""", "]}", emptyList())

        fun parse(text: String): DrawingText? {
            if (text.isBlank()) return Empty
            return runCatching { split(text) }.getOrNull()
        }

        private fun split(text: String): DrawingText {
            val scan = Scan(text)
            val strokes = ArrayList<String>()
            var opened = -1
            var closed = -1
            scan.members { name ->
                if (name != "strokes") scan.skip() else {
                    opened = scan.expect('[')
                    if (!scan.take(']')) {
                        do {
                            val from = scan.at()
                            require(text[from] == '{')
                            scan.skip()
                            strokes.add(text.substring(from, scan.position))
                        } while (scan.take(','))
                        scan.expect(']')
                    }
                    closed = scan.position - 1
                }
            }
            require(scan.atEnd())
            if (opened >= 0) return DrawingText(text.substring(0, opened), text.substring(closed), strokes)
            // A page without strokes says so by leaving the field out.
            val end = text.lastIndexOf('}')
            val head = text.substring(0, end).trimEnd()
            return DrawingText(head + (if (head.endsWith('{')) "" else ",") + "\"strokes\":[", "]" + text.substring(end), strokes)
        }
    }

    /** The same page around other strokes. A page that holds nothing at all is stored as no text. */
    fun with(strokes: List<String>): String {
        if (strokes.isEmpty() && before == Empty.before && after == Empty.after) return ""
        return buildString(before.length + after.length + strokes.sumOf { it.length + 1 }) {
            append(before)
            for (i in strokes.indices) {
                if (i > 0) append(',')
                append(strokes[i])
            }
            append(after)
        }
    }
}

/** The members of one stored stroke, in their order, each value still in its own words. */
internal class StrokeText private constructor(private val names: List<String>, private val values: List<String>) {
    fun string(name: String): String? = values.getOrNull(names.indexOf(name))?.takeIf { it.startsWith('"') }?.let {
        if ('\\' in it) Json.parseToJsonElement(it).jsonPrimitive.content else it.substring(1, it.length - 1)
    }
    fun int(name: String): Int? = values.getOrNull(names.indexOf(name))?.toLongOrNull()?.toInt()
    fun float(name: String): Float? = values.getOrNull(names.indexOf(name))?.toFloatOrNull()

    /** This stroke with some values changed and everything else as it was. */
    fun changed(vararg changes: Pair<String, String>): String = buildString {
        val all = names + changes.map { it.first }.filter { it !in names }
        append('{')
        all.forEachIndexed { i, name ->
            if (i > 0) append(',')
            append(quote(name)).append(':').append(changes.firstOrNull { it.first == name }?.second ?: values[i])
        }
        append('}')
    }

    companion object {
        fun parse(text: String): StrokeText {
            val names = ArrayList<String>(6)
            val values = ArrayList<String>(6)
            val scan = Scan(text)
            scan.members { name ->
                val from = scan.at()
                scan.skip()
                names.add(name)
                values.add(text.substring(from, scan.position))
            }
            require(scan.atEnd())
            return StrokeText(names, values)
        }

        /** A new stroke in the words InkCodec uses on the tablet. */
        fun write(inputs: String, tool: String, colorArgb: Int, size: Float, epsilon: Float, shape: String?): String =
            """{"inputs":"$inputs","tool":"$tool","colorArgb":$colorArgb,"size":$size,"epsilon":$epsilon""" +
                (if (shape != null) ""","shape":"$shape"}""" else "}")

        fun quote(text: String) = JsonPrimitive(text).toString()
    }
}

/** Finds where JSON values end. Long strings are jumped over, which is what makes opening a large note quick. */
private class Scan(private val text: String) {
    var position = 0
        private set

    fun at(): Int {
        while (position < text.length && text[position] <= ' ') position++
        return position
    }

    fun atEnd() = at() == text.length
    fun take(c: Char): Boolean {
        if (at() < text.length && text[position] == c) { position++; return true }
        return false
    }

    fun expect(c: Char): Int {
        require(take(c)) { "Expected $c at $position" }
        return position
    }

    /** Calls [value] at the value of every member of the object here; it must move past it. */
    inline fun members(value: (String) -> Unit) {
        expect('{')
        if (take('}')) return
        do {
            val from = at()
            string()
            val quoted = text.substring(from, position)
            expect(':')
            value(if ('\\' in quoted) Json.parseToJsonElement(quoted).jsonPrimitive.content else quoted.substring(1, quoted.length - 1))
        } while (take(','))
        expect('}')
    }

    private fun string() {
        expect('"')
        while (true) {
            val quote = text.indexOf('"', position)
            require(quote >= 0) { "Unfinished string" }
            var slashes = 0
            while (text[quote - 1 - slashes] == '\\') slashes++
            position = quote + 1
            if (slashes % 2 == 0) return
        }
    }

    /** Past one value of any kind. */
    fun skip() {
        when (text[at()]) {
            '"' -> string()
            '{' -> members { skip() }
            '[' -> {
                position++
                if (take(']')) return
                do skip() while (take(','))
                expect(']')
            }
            else -> {
                val from = position
                while (position < text.length && text[position].let { it.isLetterOrDigit() || it == '-' || it == '+' || it == '.' }) position++
                require(position > from) { "Not a value at $position" }
            }
        }
    }
}
