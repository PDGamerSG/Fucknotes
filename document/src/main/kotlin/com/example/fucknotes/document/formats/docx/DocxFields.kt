package com.example.fucknotes.document.formats.docx

import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ContentsBlock
import com.example.fucknotes.document.Field
import com.example.fucknotes.document.formats.docx.DocxContext.Companion.place
import com.example.fucknotes.document.formats.docx.DocxContext.Companion.safeLink

/** What a Word field code comes to in a document. */
internal sealed interface FieldMeaning {
    /** Filled in by the page; the result in the file is dropped. */
    class Live(val field: Field) : FieldMeaning
    class Link(val address: String?) : FieldMeaning
    class Contents(val maxLevel: Int) : FieldMeaning
    /** The result as the file has it. */
    data object Result : FieldMeaning
    /** The instruction is the content: old equations and buttons have no result. */
    data object Nothing : FieldMeaning

    companion object {
        fun of(code: String): FieldMeaning {
            val words = words(code)
            fun after(switch: String) = words.indexOf(switch).takeIf { it >= 0 }?.let { words.getOrNull(it + 1) }
            return when (words.firstOrNull()?.uppercase()) {
                "PAGE" -> Live(Field.PAGE)
                "NUMPAGES", "SECTIONPAGES" -> Live(Field.PAGES)
                "DATE" -> Live(Field.DATE)
                "TITLE" -> Live(Field.TITLE)
                "HYPERLINK" -> {
                    val address = words.getOrNull(1)?.takeIf { !it.startsWith("\\") }
                    val anchor = after("\\l")
                    Link(if (address == null) anchor?.let(::place) else safeLink(if (anchor == null) address else "$address#$anchor"))
                }
                "REF", "PAGEREF", "NOTEREF" -> words.getOrNull(1)?.takeIf { "\\h" in words }?.let { Link(place(it)) } ?: Result
                "TOC" -> {
                    // A list of figures or tables is not one of headings: its lines stay as they are.
                    if ("\\c" in words || "\\f" in words || "\\a" in words) Result
                    else Contents(after("\\o")?.substringAfter('-')?.trim()?.toIntOrNull()?.coerceIn(1, 6) ?: ContentsBlock().maxLevel)
                }
                "XE", "TC", "TA", "RD" -> Nothing
                else -> Result
            }
        }

        /** Splits a field code at spaces, keeping quoted parts whole. */
        private fun words(code: String): List<String> {
            val out = ArrayList<String>()
            val word = StringBuilder()
            var quoted = false
            fun close() { if (word.length > 0) out += word.toString(); word.setLength(0) }
            for (i in code.indices) {
                val c = code[i]
                when {
                    c == '"' || c == '\u201C' || c == '\u201D' -> { if (quoted) { out += word.toString(); word.setLength(0) } else close(); quoted = !quoted }
                    c.isWhitespace() && !quoted -> close()
                    else -> word.append(c)
                }
            }
            close()
            return out
        }
    }
}

/** Fields that are open while text is read. They nest, and may run over many paragraphs. */
internal class OpenFields {
    private class Open {
        val code = StringBuilder()
        var meaning: FieldMeaning? = null
        var ticked: Boolean? = null
    }

    private val stack = ArrayList<Open>()

    /** Text now belongs to a code, or to a result the document fills in itself. */
    val hidesText: Boolean get() = stack.any { it.meaning != FieldMeaning.Result && it.meaning !is FieldMeaning.Link }
    val inContents: Boolean get() = stack.any { it.meaning is FieldMeaning.Contents }
    val link: String? get() = stack.lastOrNull { it.meaning is FieldMeaning.Link }?.let { (it.meaning as FieldMeaning.Link).address }

    fun begin(ticked: Boolean?) { stack += Open().also { it.ticked = ticked } }

    fun code(text: String) { stack.lastOrNull()?.takeIf { it.meaning == null }?.code?.append(text) }

    /** What to put into the text now that the code is complete, or null when something around hides it. */
    fun separate(): FieldMeaning? {
        val field = stack.lastOrNull()?.takeIf { it.meaning == null } ?: return null
        val hidden = stack.dropLast(1).any { it.meaning != FieldMeaning.Result && it.meaning !is FieldMeaning.Link }
        return FieldMeaning.of(field.code.toString()).also { field.meaning = it }.takeIf { !hidden }
    }

    /** Closes the field. The first value is as in [separate], for fields that never had a result. */
    fun end(): Pair<FieldMeaning?, Boolean?> {
        val field = stack.lastOrNull() ?: return null to null
        val late = if (field.meaning == null) separate() else null
        stack.removeAt(stack.lastIndex)
        return late to field.ticked
    }
}

internal fun fieldFormat(field: Field) = CharFormat(field = field)
