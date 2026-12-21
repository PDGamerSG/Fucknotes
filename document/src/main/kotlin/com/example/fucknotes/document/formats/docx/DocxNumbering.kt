package com.example.fucknotes.document.formats.docx

import com.example.fucknotes.document.ListItem
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.formats.ListCounter
import com.example.fucknotes.document.formats.XmlNode
import com.example.fucknotes.document.formats.defaultMarker

/** Indents of a list level that is not told otherwise: text half an inch in, half an inch more each level. */
internal const val LIST_STEP = 36f
internal const val LIST_HANGING = 18f

/** Turns Word's two-storey numbering (definitions, and lists that use them) into list items. */
internal class DocxNumbering(root: XmlNode?, private val styles: DocxStyles) {
    private class Level(val format: String, val text: String, val start: Int, val indent: Float?, val hanging: Float?, val symbolFont: String?, val style: String?)

    private class Definition(val levels: Map<Int, Level>, val linked: String?)

    private class Instance(val definition: String, val overrides: Map<Int, Level>, val starts: Map<Int, Int>)

    /** One item: what it is, and the indent its level asks for where that is not the usual one. */
    class Item(val list: ListItem, val indentStart: Float?, val firstLine: Float?, val literal: String?)

    private val definitions = HashMap<String, Definition>()
    private val instances = HashMap<String, Instance>()
    private val counted = HashSet<String>()
    private val restarted = HashSet<String>()
    /** Whether any number had words or a form the document cannot show. */
    var simplified = false
        private set

    init {
        root?.each("w:abstractNum") { node ->
            definitions[node.attr("w:abstractNumId") ?: return@each] = Definition(levels(node), node.child("w:numStyleLink")?.attr("w:val"))
        }
        root?.each("w:num") { node ->
            val id = node.attr("w:numId") ?: return@each
            val definition = node.child("w:abstractNumId")?.attr("w:val") ?: return@each
            val overrides = HashMap<Int, Level>()
            val starts = HashMap<Int, Int>()
            node.each("w:lvlOverride") { over ->
                val level = over.int("w:ilvl") ?: return@each
                levels(over)[level]?.let { overrides[level] = it }
                over.child("w:startOverride")?.int("w:val")?.let { starts[level] = it }
            }
            instances[id] = Instance(definition, overrides, starts)
        }
    }

    private fun levels(node: XmlNode): Map<Int, Level> = buildMap {
        node.each("w:lvl") { lvl ->
            val indent = lvl.path("w:pPr", "w:ind")
            put(lvl.int("w:ilvl") ?: 0, Level(
                format = lvl.child("w:numFmt")?.attr("w:val") ?: "decimal",
                text = lvl.child("w:lvlText")?.attr("w:val").orEmpty(),
                start = lvl.child("w:start")?.int("w:val") ?: 1,
                indent = twips(indent?.attr("w:start") ?: indent?.attr("w:left")),
                hanging = twips(indent?.attr("w:hanging")),
                symbolFont = lvl.path("w:rPr", "w:rFonts")?.let { it.attr("w:ascii") ?: it.attr("w:hAnsi") },
                style = lvl.child("w:pStyle")?.attr("w:val"),
            ))
        }
    }

    /** Definitions may point to a list style, which points back to the one with the levels. */
    private fun definition(id: String): Pair<String, Definition>? {
        val own = definitions[id] ?: return null
        val linked = own.linked?.let { styles.node(it) }?.path("w:pPr", "w:numPr", "w:numId")?.attr("w:val")
        val target = instances[linked]?.definition ?: return id to own
        return definitions[target]?.takeIf { it.levels.isNotEmpty() }?.let { target to it } ?: (id to own)
    }

    /** Null when [numId] means "no list". [styleId] finds the level of numbering that hangs on a style. */
    fun item(numId: String?, level: Int?, styleId: String?): Item? {
        if (numId == null || numId == "0") return null
        val instance = instances[numId] ?: return null
        val (listId, definition) = definition(instance.definition) ?: return null
        val at = (level ?: definition.levels.entries.firstOrNull { styleId != null && it.value.style == styleId }?.key ?: 0).coerceIn(0, ListCounter.LEVELS - 1)
        val lvl = instance.overrides[at] ?: definition.levels[at] ?: Level("decimal", "%${at + 1}.", 1, null, null, null, null)

        val kind = when {
            lvl.format == "bullet" -> if (checkbox(lvl) != null) ListKind.CHECK else ListKind.BULLET
            lvl.format == "none" || '%' !in lvl.text -> ListKind.CHECK
            else -> ListKind.NUMBER
        }
        val marker = when (kind) {
            ListKind.BULLET -> bullet(lvl)
            ListKind.NUMBER -> number(lvl)
            ListKind.CHECK -> null
        }
        val start = if (kind != ListKind.NUMBER) null else {
            // A list that restarts does so once, at the first item it has on that level.
            val override = instance.starts[at]?.takeIf { restarted.add("$numId/$at") }
            val first = lvl.start.takeIf { it != 1 && "$listId/$at" !in counted }
            counted += "$listId/$at"
            for (deeper in at + 1 until ListCounter.LEVELS) counted -= "$listId/$deeper"
            override ?: first
        }
        val item = ListItem(kind, at, listId, marker.takeIf { it != defaultMarker(kind, at) }, start, checkbox(lvl) == true)
        val usual = LIST_STEP * (at + 1)
        val moved = lvl.indent != null && kotlin.math.abs(lvl.indent - usual) > 0.5f
        // A level without a marker is no list to the reader: only our own checklists use one, see DocxBody.
        val plain = kind == ListKind.CHECK && checkbox(lvl) == null
        return Item(item, lvl.indent.takeIf { moved }, lvl.hanging?.takeIf { moved }?.let { -it }, if (plain) lvl.text.replace(PLACEHOLDER, "") else null)
    }

    /** Whether a bullet is an empty or a ticked box; null for other bullets. */
    private fun checkbox(level: Level): Boolean? {
        if (level.format != "bullet") return null
        val c = level.text.firstOrNull() ?: return null
        val wingdings = level.symbolFont.equals("Wingdings", ignoreCase = true)
        return when {
            c == '\u2610' || c == '\u2751' && !wingdings || c == '\u274F' || c == '\u25A2' -> false
            c == '\u2611' || c == '\u2612' || c == '\u2705' -> true
            wingdings && (c.code and 0xFF == 0xA8 || c.code and 0xFF == 0x6F) -> false
            wingdings && (c.code and 0xFF == 0xFE || c.code and 0xFF == 0xFD) -> true
            else -> null
        }
    }

    private fun bullet(level: Level): String {
        val c = level.text.firstOrNull() ?: return "disc"
        return when (val real = SymbolFonts.unicode(level.symbolFont, c)) {
            'o', '\u25CB', '\u25E6', '\u26AC' -> "circle"
            '\u25A0', '\u25AA', '\u25FE', '\u25FC' -> "square"
            '-', '\u2010', '\u2011', '\u2012', '\u2013', '\u2014', '\u2212' -> "dash"
            '\u27A2', '\u27A4', '\u2192', '\u25BA', '\u25B6', '\u21D2', '\u203A', '>', '\u2794' -> "arrow"
            '\u2713', '\u2714' -> "check"
            else -> { if (real !in DISCS) simplified = true; "disc" }
        }
    }

    private fun number(level: Level): String {
        val several = level.text.count { it == '%' } > 1
        val rest = level.text.replace(PLACEHOLDER, "")
        val words = rest.any { it.isLetterOrDigit() }
        if (words || !several && rest !in PLAIN_ENDS) simplified = true
        val bracket = rest.endsWith(')')
        return when (level.format) {
            "decimal", "decimalZero", "ordinal" -> if (several) "1.1." else if (bracket) "1)" else "1."
            "lowerLetter" -> "a."
            "upperLetter" -> "A."
            "lowerRoman" -> "i."
            "upperRoman" -> "I."
            else -> { simplified = true; "1." }
        }
    }

    companion object {
        private val PLACEHOLDER = Regex("%[0-9]")
        private val PLAIN_ENDS = setOf("", ".", ")", "()", ".)", " ")
        private val DISCS = setOf('\u2022', '\u00B7', '\u25CF', '\u2219', '\u26AB', '*')
    }
}
