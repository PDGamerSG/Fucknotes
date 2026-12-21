package com.example.fucknotes.document.edit

import com.example.fucknotes.document.ListItem
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.newBlockId

const val MAX_LEVEL = 8
private const val INDENT_STEP = 36f
private val bullets = listOf("disc", "circle", "square")
private val numbers = listOf("1.", "a.", "i.")

/** The marker an item shows: its own, or the usual one of its level. */
fun ListItem.shownMarker(): String = marker ?: when (kind) {
    ListKind.BULLET -> bullets[level.mod(3)]
    ListKind.NUMBER -> numbers[level.mod(3)]
    ListKind.CHECK -> ""
}

/**
 * The number of every counted paragraph by its id: "3.", "b)", "2.1.". Items with one list id count
 * on together; a deeper level starts anew after each item above it. Items without an id count on
 * only while nothing stands between them.
 */
fun RichDocument.listNumbers(): Map<String, String> {
    val labels = HashMap<String, String>()
    val counters = HashMap<String, IntArray>()
    var loose = 0
    var previous: Paragraph? = null
    var where: Container? = null
    forEachParagraph { container, _, paragraph ->
        val list = paragraph.format.list
        if (list != null && list.kind == ListKind.NUMBER) {
            val key = list.listId.ifEmpty {
                if (container != where || previous?.format?.list?.listId?.isEmpty() != true) loose++
                "\u0000$loose"
            }
            val level = list.level.coerceIn(0, MAX_LEVEL)
            val counter = counters.getOrPut(key) { IntArray(MAX_LEVEL + 1) }
            counter[level] = list.startAt ?: (counter[level] + 1)
            for (deeper in level + 1..MAX_LEVEL) counter[deeper] = 0
            labels[paragraph.id] = label(list.shownMarker(), counter, level)
        } else if (list != null && list.listId.isNotEmpty()) {
            // A bullet between two numbers is a level of the same list, not the end of it.
            counters[list.listId]?.let { for (deeper in list.level.coerceIn(0, MAX_LEVEL) + 1..MAX_LEVEL) it[deeper] = 0 }
        }
        previous = paragraph
        where = container
    }
    return labels
}

private fun label(marker: String, counter: IntArray, level: Int): String {
    if (marker == "1.1.") return (0..level).joinToString(".", postfix = ".") { maxOf(counter[it], 1).toString() }
    val end = marker.dropWhile { it.isLetterOrDigit() || it == '(' }
    val start = if (marker.startsWith("(")) "(" else ""
    return start + when (marker.firstOrNull { it.isLetterOrDigit() }) {
        'a' -> letters(counter[level]).lowercase()
        'A' -> letters(counter[level])
        'i' -> roman(counter[level]).lowercase()
        'I' -> roman(counter[level])
        else -> counter[level].toString()
    } + end
}

/** 1 is A, 26 is Z, 27 is AA, 28 is BB, as Word counts. */
private fun letters(number: Int): String =
    if (number < 1) number.toString() else ('A' + (number - 1) % 26).toString().repeat((number - 1) / 26 + 1)

private val romans = listOf(1000 to "M", 900 to "CM", 500 to "D", 400 to "CD", 100 to "C", 90 to "XC", 50 to "L", 40 to "XL",
    10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I")

private fun roman(number: Int): String {
    if (number !in 1..3999) return number.toString()
    var left = number
    return buildString { for ((value, sign) in romans) while (left >= value) { append(sign); left -= value } }
}

fun EditState.toggleList(kind: ListKind, marker: String? = null): EditState {
    val parts = document.selected(selection).paragraphs()
    val all = parts.all { part -> (part.block as Paragraph).format.list.let { it?.kind == kind && (marker == null || it.shownMarker() == marker) } }
    if (all) return changeParts(parts) { p -> (p.block as Paragraph).let { it.withFormat(it.format.copy(list = null)) } }
    return setList(ListItem(kind, marker = marker))
}

/**
 * The selected paragraphs become items like [item], each keeping its level. Without a list id they
 * join the list next to them, or start one.
 */
fun EditState.setList(item: ListItem?): EditState {
    val parts = document.selected(selection).paragraphs()
    val first = parts.firstOrNull() ?: return this
    if (item == null) return changeParts(parts) { p -> (p.block as Paragraph).let { it.withFormat(it.format.copy(list = null)) } }
    val current = (first.block as Paragraph).format.list
    if (selection.collapsed && current != null && current.listId.isNotEmpty() && item.listId.isEmpty() && item.startAt == null) {
        // With only the caret in it, the whole list changes its look, one level of it at a time.
        return changeEverywhere { p ->
            val list = p.format.list
            if (list?.listId != current.listId || list.level != current.level) p
            else p.withFormat(p.format.copy(list = list.copy(kind = item.kind, marker = item.marker, checked = false)))
        }
    }
    val siblings = document.contents(first.at.container)
    fun beside(index: Int) = (siblings.getOrNull(index) as? Paragraph)?.format?.list?.takeIf { it.kind == item.kind && (item.marker == null || it.shownMarker() == item.marker) }
    val before = beside(first.at.index - 1)
    val after = parts.last().let { if (it.at.container == first.at.container) beside(it.at.index + 1) else null }
    val near = before ?: after
    val id = item.listId.ifEmpty { near?.listId?.ifEmpty { null } ?: newBlockId() }
    return changeParts(parts) { part ->
        val paragraph = part.block as Paragraph
        val own = paragraph.format.list
        val level = own?.level ?: item.level.takeIf { it > 0 } ?: before?.level ?: 0
        val list = item.copy(level = level, listId = id, marker = item.marker?.takeIf { level == item.level || it == "1.1." } ?: near?.marker?.takeIf { item.marker == null && near.level == level },
            startAt = item.startAt.takeIf { part === first }, checked = own?.checked ?: item.checked)
        // The list brings its own indent.
        paragraph.withFormat(paragraph.format.copy(list = list, indentStart = null, firstLine = null))
    }
}

private fun EditState.changeEverywhere(change: (Paragraph) -> Paragraph): EditState {
    val parts = ArrayList<Part>()
    document.forEachParagraph { container, i, p -> parts += Part(Location(container, i, p), 0, p.text.length) }
    return changeParts(parts) { change(it.block as Paragraph) }
}

/** Tab and Shift+Tab: the level inside a list, else the indent. Out of the first level is out of the list. */
fun EditState.indent(by: Int): EditState = changeParagraphs { paragraph, container ->
    val list = paragraph.format.list
    if (list != null) {
        val level = list.level + by
        val moved = if (level < 0) null else list.copy(level = level.coerceAtMost(MAX_LEVEL), marker = list.marker?.takeIf { it == "1.1." || list.kind == ListKind.CHECK }, startAt = null)
        paragraph.withFormat(paragraph.format.copy(list = moved, indentStart = null, firstLine = null))
    } else {
        val now = document.shown(paragraph, container).indentStart ?: 0f
        val next = if (by > 0) (kotlin.math.floor(now / INDENT_STEP + 0.01f) + by) * INDENT_STEP else (kotlin.math.ceil(now / INDENT_STEP - 0.01f) + by) * INDENT_STEP
        paragraph.withFormat(paragraph.format.copy(indentStart = next.coerceIn(0f, 360f).takeIf { it != 0f || now != 0f && document.style(paragraph.format.style).paragraph.indentStart != null }))
    }
}

fun EditState.toggleCheck(blockId: String): EditState {
    val at = document.locate(blockId) ?: return this
    val paragraph = at.block as? Paragraph ?: return this
    val list = paragraph.format.list?.takeIf { it.kind == ListKind.CHECK } ?: return this
    return copy(document = document.withBlock(at, paragraph.copy(format = paragraph.format.copy(list = list.copy(checked = !list.checked)))))
}

/** Selected paragraphs by their words; in a table, its rows by the column of the caret. */
fun EditState.sort(descending: Boolean): EditState {
    val collator = java.text.Collator.getInstance()
    fun compareWords(a: String, b: String): Int {
        val left = a.trim().replace(",", "").toDoubleOrNull()
        val right = b.trim().replace(",", "").toDoubleOrNull()
        val order = if (left != null && right != null) left.compareTo(right) else collator.compare(a.trim(), b.trim())
        return if (descending) -order else order
    }
    val at = document.locate(selection.anchor.block) ?: return this
    (at.container as? Container.Cell)?.let { cell ->
        val table = document.blocks[cell.table] as TableBlock
        val grid = TableGrid(table)
        // Rows tied together by a merged cell cannot change places.
        if (grid.entries.any { it.rowSpan > 1 }) return this
        val column = grid.entry(cell.row, cell.cell).column
        val header = table.rows.takeWhile { it.header }.size
        val order = (header until table.rows.size).sortedWith { a, b ->
            compareWords(grid.at(a, column)?.cell?.blocks.orEmpty().joinToString(" ") { it.text }, grid.at(b, column)?.cell?.blocks.orEmpty().joinToString(" ") { it.text })
        }
        val rows = table.rows.take(header) + order.map { table.rows[it] }
        return copy(document = document.copy(blocks = document.blocks.replaced(cell.table, table.copy(rows = rows))))
    }
    val parts = document.selected(selection).parts
    if (parts.size < 2 || parts.any { it.block !is Paragraph || it.at.container != parts.first().at.container }) return this
    val sorted = parts.map { it.block as Paragraph }.sortedWith { a, b -> compareWords(a.text, b.text) }
    val document = replaceBlocks(parts.first().at.container, parts.first().at.index, parts.last().at.index + 1, sorted)
    return EditState(document, DocSelection(DocPosition(sorted.first().id, 0), DocPosition(sorted.last().id, sorted.last().text.length)))
}
