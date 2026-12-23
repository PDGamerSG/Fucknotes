package com.example.fucknotes.document.formats.docx

import com.example.fucknotes.document.Block
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.code.CodeLanguages
import com.example.fucknotes.document.code.forEachCodeBlock

/**
 * Word has no place for the language of a block of code. A hidden bookmark on its first line says it,
 * which Word keeps with the text and shows nowhere.
 */
internal object DocxCodeMarks {
    private const val START = "_code_"
    /** A block without a language right below one that has one. */
    private const val NONE = "auto"
    /** What Word allows for the name of a bookmark. */
    private const val LONGEST = 40
    private val mark = Regex("_code_(\\w+)_\\d+")
    private val coded = Regex("_([0-9a-f]{2})")

    /** The bookmark of each block that needs one, by the id of its first line. */
    fun of(document: RichDocument): Map<String, String> {
        val out = HashMap<String, String>()
        fun add(blocks: List<Block>) {
            var end = -1
            blocks.forEachCodeBlock { from, until ->
                val language = (blocks[from] as Paragraph).format.code
                val name = if (language != null) coded(language) else NONE.takeIf { from == end }
                if (name != null) "$START${name}_${out.size}".takeIf { it.length <= LONGEST }?.let { out[blocks[from].id] = it }
                end = until
            }
        }
        add(document.blocks)
        for (block in document.blocks) if (block is TableBlock) for (row in block.rows) for (cell in row.cells) add(cell.blocks)
        return out
    }

    /** The document with the languages its [bookmarks] name, by the block each is in. */
    fun read(document: RichDocument, bookmarks: Map<String, String>): RichDocument {
        val languages = HashMap<String, String>()
        for ((name, block) in bookmarks) mark.matchEntire(name)?.let { languages[block] = it.groupValues[1] }
        if (languages.isEmpty()) return document
        fun of(blocks: List<Block>): List<Block> {
            val out = ArrayList(blocks)
            blocks.forEachCodeBlock { from, until ->
                var language: String? = null
                for (i in from until until) {
                    val line = blocks[i] as Paragraph
                    languages[line.id]?.let { language = if (it == NONE) null else CodeLanguages.stored(plain(it)) }
                    if (language != null) out[i] = line.copy(format = line.format.copy(code = language))
                }
            }
            return out
        }
        return document.copy(blocks = of(document.blocks).map { block ->
            if (block !is TableBlock) block else block.copy(rows = block.rows.map { row ->
                row.copy(cells = row.cells.map { cell -> cell.copy(blocks = of(cell.blocks).map { it as Paragraph }) })
            })
        })
    }

    /** Names hold letters, digits and underscores only. */
    private fun coded(language: String) = language.map { if (it in 'a'..'z' || it in '0'..'9') it.toString() else "_%02x".format(it.code) }.joinToString("")
    private fun plain(name: String) = coded.replace(name) { it.groupValues[1].toInt(16).toChar().toString() }
}
