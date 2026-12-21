package com.example.fucknotes.document.formats.docx

import com.example.fucknotes.document.ListItem
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.formats.ListCounter
import com.example.fucknotes.document.formats.shownMarker

/** Hands out Word's list numbers while the text is written, and then writes `numbering.xml`. */
internal class DocxListWriter {
    /** One list: what each level looks like, and the number its next item has. */
    private class Definition(val index: Int, var current: Int) {
        val levels = HashMap<Int, Pair<ListKind, String>>()
    }

    private class Instance(val definition: Definition, val level: Int, val startAt: Int?)

    private val definitions = ArrayList<Definition>()
    private val byList = HashMap<String, MutableList<Definition>>()
    private val instances = ArrayList<Instance>()

    val isEmpty: Boolean get() = definitions.isEmpty()

    /** The `w:numPr` of the next item. */
    fun next(item: ListItem): String {
        val level = item.level.coerceIn(0, ListCounter.LEVELS - 1)
        val look = item.kind to item.shownMarker
        // Items of one list may differ in look on the same level. Word cannot say that, so they part.
        val family = byList.getOrPut(item.listId) { ArrayList() }
        val definition = family.firstOrNull { it.levels[level].let { known -> known == null || known == look } }
            ?: Definition(definitions.size, 0).also { definitions += it; family += it; it.current = instance(it, 0, null) }
        definition.levels[level] = look
        if (item.startAt != null && item.kind == ListKind.NUMBER) definition.current = instance(definition, level, item.startAt)
        return "<w:numPr><w:ilvl w:val=\"$level\"/><w:numId w:val=\"${definition.current}\"/></w:numPr>"
    }

    private fun instance(definition: Definition, level: Int, startAt: Int?): Int {
        instances += Instance(definition, level, startAt)
        return instances.size
    }

    fun xml(): String = buildString {
        append(XML_HEAD).append("<w:numbering ").append(NAMESPACES).append('>')
        for (definition in definitions) {
            // Lists with the same nsid are one list to Word.
            val nsid = (0x10000000L + definition.index * 0x01003F3FL and 0x7FFFFFFFL).toString(16).uppercase().padStart(8, '0')
            append("<w:abstractNum w:abstractNumId=\"${definition.index}\"><w:nsid w:val=\"$nsid\"/><w:multiLevelType w:val=\"multilevel\"/>")
            for (level in 0 until ListCounter.LEVELS) level(level, look(definition, level))
            append("</w:abstractNum>")
        }
        instances.forEachIndexed { i, instance ->
            append("<w:num w:numId=\"${i + 1}\"><w:abstractNumId w:val=\"${instance.definition.index}\"/>")
            instance.startAt?.let { append("<w:lvlOverride w:ilvl=\"${instance.level}\"><w:startOverride w:val=\"${it.coerceAtLeast(0)}\"/></w:lvlOverride>") }
            append("</w:num>")
        }
        append("</w:numbering>")
    }

    /** Levels the document does not use still get a look, for whoever indents an item in Word. */
    private fun look(definition: Definition, level: Int): Pair<ListKind, String> {
        definition.levels[level]?.let { return it }
        val near = definition.levels.entries.minByOrNull { kotlin.math.abs(it.key - level) }!!.value
        if (near.second == "1.1.") return near
        return near.first to ListItem(near.first, level).shownMarker
    }

    private fun StringBuilder.level(level: Int, look: Pair<ListKind, String>) {
        val (kind, marker) = look
        var font: String? = null
        var suffix = ""
        val (format, text) = when (kind) {
            ListKind.CHECK -> { suffix = "<w:suff w:val=\"nothing\"/>"; "none" to "" }
            ListKind.BULLET -> {
                val (sign, face) = BULLETS[marker] ?: BULLETS.getValue("disc")
                font = face
                "bullet" to sign
            }
            ListKind.NUMBER -> {
                val own = "%${level + 1}"
                when (marker) {
                    "1)" -> "decimal" to "$own)"
                    "a." -> "lowerLetter" to "$own."
                    "A." -> "upperLetter" to "$own."
                    "i." -> "lowerRoman" to "$own."
                    "I." -> "upperRoman" to "$own."
                    "1.1." -> "decimal" to (1..level + 1).joinToString("") { "%$it." }
                    else -> "decimal" to "$own."
                }
            }
        }
        append("<w:lvl w:ilvl=\"$level\"><w:start w:val=\"1\"/><w:numFmt w:val=\"$format\"/>$suffix<w:lvlText w:val=\"$text\"/><w:lvlJc w:val=\"left\"/>")
        append("<w:pPr><w:ind w:left=\"${twips(LIST_STEP * (level + 1))}\" w:hanging=\"${twips(LIST_HANGING)}\"/></w:pPr>")
        font?.let { append("<w:rPr><w:rFonts w:ascii=\"$it\" w:hAnsi=\"$it\" w:cs=\"$it\" w:hint=\"default\"/></w:rPr>") }
        append("</w:lvl>")
    }

    private companion object {
        /** The characters and fonts Word itself uses, so every program knows them. */
        val BULLETS = mapOf(
            "disc" to ("\uF0B7" to "Symbol"), "circle" to ("o" to "Courier New"), "square" to ("\uF0A7" to "Wingdings"),
            "dash" to ("\u2013" to "Calibri"), "arrow" to ("\uF0D8" to "Wingdings"), "check" to ("\uF0FC" to "Wingdings"),
        )
    }
}
