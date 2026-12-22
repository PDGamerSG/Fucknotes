package com.example.fucknotes.document.templates

import com.example.fucknotes.document.Align
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.Field
import com.example.fucknotes.document.ListItem
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.PageSetup
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.Span
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.TableCell
import com.example.fucknotes.document.TableRow
import com.example.fucknotes.document.newBlockId

// The few shapes every template is put together from.

internal val Bold = CharFormat(bold = true)
internal val Quiet = CharFormat(color = 0xFF595959.toInt())
internal const val HEADER_FILL = 0xFFE8EEF5.toInt()

/** A paragraph of runs, each with its own formatting. */
internal fun runs(vararg runs: Pair<String, CharFormat>, format: ParagraphFormat = ParagraphFormat()): Paragraph {
    val spans = mutableListOf<Span>()
    val text = buildString {
        for ((words, look) in runs) {
            val start = length
            append(words)
            if (!look.isPlain && words.isNotEmpty()) spans += Span(start, length, look)
        }
    }
    return Paragraph(text = text, spans = spans, format = format)
}

internal fun text(words: String, format: ParagraphFormat = ParagraphFormat()) = Paragraph(text = words, format = format)

internal fun styled(style: String, words: String) = text(words, ParagraphFormat(style))

internal fun heading(level: Int, words: String) = styled("Heading $level", words)

/** One list: its paragraphs share an id, so numbers count on inside it and start again in the next. */
internal fun list(kind: ListKind, vararg items: String): List<Paragraph> {
    val id = newBlockId()
    return items.map { text(it, ParagraphFormat(spaceAfter = 3f, list = ListItem(kind, listId = id))) }
}

/** Columns share the page's width by [weights]; the first row is a header unless [labels] puts them down the side. */
internal fun table(weights: List<Float>, rows: List<List<String>>, setup: PageSetup = PageSetup(), labels: Boolean = false): TableBlock {
    val tight = ParagraphFormat(spaceBefore = 2f, spaceAfter = 2f, lineSpacing = 1f)
    return TableBlock(
        columns = weights.map { it / weights.sum() * setup.contentWidth },
        borderColor = 0xFFBFC5CE.toInt(),
        rows = rows.mapIndexed { r, row ->
            TableRow(header = r == 0 && !labels, cells = row.mapIndexed { c, words ->
                val head = if (labels) c == 0 else r == 0
                TableCell(
                    blocks = listOf(if (head) runs(words to Bold, format = tight) else text(words, tight)),
                    shading = if (head) HEADER_FILL else null,
                )
            })
        },
    )
}

/** "Page 2 of 7", filled in by the page it stands on. */
internal fun pageNumber(align: Align = Align.CENTER): Paragraph {
    fun field(field: Field) = CharFormat.OBJECT.toString() to Quiet.copy(size = 9f, field = field)
    val words = Quiet.copy(size = 9f)
    return runs("Page " to words, field(Field.PAGE), " of " to words, field(Field.PAGES),
        format = ParagraphFormat(align = align, spaceAfter = 0f))
}

/** Room under a block that has no spacing of its own, such as a table. */
internal fun gap() = text("", ParagraphFormat(spaceAfter = 0f))
