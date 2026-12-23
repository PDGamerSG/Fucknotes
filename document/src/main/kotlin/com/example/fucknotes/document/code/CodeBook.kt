package com.example.fucknotes.document.code

import com.example.fucknotes.document.Block
import com.example.fucknotes.document.BuiltInStyles
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.TableBlock

/** How one line of a block of code is read: [state] is what the lines before it left open. */
data class CodeLine(val language: CodeLanguage, val state: Int)

/**
 * Reads the blocks of code of a document, again after every change. A block none of whose lines
 * changed is not read twice, so typing elsewhere costs nothing.
 */
class CodeBook {
    private class Run(val lines: List<Paragraph>, val language: CodeLanguage, val read: List<CodeLine>)

    private var runs = HashMap<String, Run>()

    /** By paragraph id. Lines nothing can be said about are left out. */
    fun read(document: RichDocument): Map<String, CodeLine> {
        val next = HashMap<String, Run>()
        val out = HashMap<String, CodeLine>()
        fun add(blocks: List<Block>) = blocks.forEachCodeBlock { from, until ->
            @Suppress("UNCHECKED_CAST")
            val lines = blocks.subList(from, until) as List<Paragraph>
            val before = runs[lines[0].id]?.takeIf { it.lines.size == lines.size && lines.indices.all { i -> it.lines[i] === lines[i] } }
            val run = before ?: read(ArrayList(lines))
            next[lines[0].id] = run
            if (run.language !== CodeLanguages.plain) lines.forEachIndexed { i, line -> out[line.id] = run.read[i] }
        }
        add(document.blocks)
        for (block in document.blocks) if (block is TableBlock) for (row in block.rows) for (cell in row.cells) add(cell.blocks)
        runs = next
        return if (out.isEmpty()) emptyMap() else out
    }

    /** The language the block beginning with [first] was read in, as of the last [read]. */
    fun language(first: String): CodeLanguage? = runs[first]?.language

    private fun read(lines: List<Paragraph>): Run {
        val language = languageOf(lines)
        var state = 0
        val read = lines.map { line -> CodeLine(language, state).also { state = language.scan(line.text, state) { _, _, _ -> } } }
        return Run(lines, language, read)
    }
}

/** The language of the lines of one block: the one they name, or else the one they look like. */
fun languageOf(lines: List<Paragraph>): CodeLanguage {
    val named = lines.firstOrNull()?.format?.code
    if (named != null) return CodeLanguages.of(named) ?: CodeLanguages.plain
    val text = StringBuilder()
    for (line in lines) { text.append(line.text).append('\n'); if (text.length > 5000) break }
    return CodeLanguages.guess(text.toString().trimEnd('\n')) ?: CodeLanguages.plain
}

/** Calls [action] with the ends of every run of lines that make one block of code. */
inline fun List<Block>.forEachCodeBlock(action: (from: Int, until: Int) -> Unit) {
    var i = 0
    while (i < size) {
        val first = this[i]
        if (first !is Paragraph || first.format.style != BuiltInStyles.CODE) { i++; continue }
        var until = i + 1
        while (until < size && sameCode(first, this[until])) until++
        action(i, until)
        i = until
    }
}

/** Whether [b] carries on the block of code [a] is in, when it stands right below. */
fun sameCode(a: Block, b: Block): Boolean = a is Paragraph && b is Paragraph &&
    a.format.style == BuiltInStyles.CODE && b.format.style == BuiltInStyles.CODE && a.format.code == b.format.code

/** The colours of code on a light page. A dark page turns their lightness around, so none may be pale. */
object CodeColors {
    fun of(token: CodeToken): Int = when (token) {
        CodeToken.KEYWORD -> 0xFF0B6E99.toInt()
        CodeToken.STRING -> 0xFF3F7D20.toInt()
        CodeToken.COMMENT -> 0xFF6A737D.toInt()
        CodeToken.NUMBER -> 0xFF90135D.toInt()
        CodeToken.FUNCTION -> 0xFFA11D3F.toInt()
        CodeToken.OPERATOR -> 0xFFA3530C.toInt()
        CodeToken.NAME -> 0xFF5A2D91.toInt()
    }

    private val all = CodeToken.entries.mapTo(HashSet()) { of(it) }

    /** Files carry the colours of code as if someone had picked them; this tells them apart again. */
    fun isOne(color: Int?): Boolean = color != null && color in all
}
