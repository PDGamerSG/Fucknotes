package com.example.fucknotes.desktop.document

import com.example.fucknotes.document.Align
import com.example.fucknotes.document.Block
import com.example.fucknotes.document.Caps
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.Comment
import com.example.fucknotes.document.ContentsBlock
import com.example.fucknotes.document.DividerBlock
import com.example.fucknotes.document.Field
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.ImageWrap
import com.example.fucknotes.document.ListItem
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.PageBreakBlock
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphBorder
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.Script
import com.example.fucknotes.document.Span
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.TableCell
import com.example.fucknotes.document.TableRow
import com.example.fucknotes.document.Underline
import com.example.fucknotes.document.VerticalAlign
import com.example.fucknotes.document.edit.length
import kotlin.random.Random

/** Puts a paragraph together from pieces with formatting. */
internal fun rich(vararg pieces: Pair<String, CharFormat>, format: ParagraphFormat = ParagraphFormat()): Paragraph {
    val text = StringBuilder()
    val spans = ArrayList<Span>()
    for ((words, look) in pieces) { if (!look.isPlain) spans += Span(text.length, text.length + words.length, look); text.append(words) }
    return Paragraph(text = text.toString(), spans = spans, format = format)
}
private infix fun String.with(format: CharFormat) = this to format
private val plain = CharFormat.Plain
private const val OBJECT = "\uFFFC"

internal const val PROSE = "The harbour gate opens at half past six, before the morning tide has turned. Start at the painted gauge and record the water level, then photograph the same reach from both banks and keep the tide line in the frame. Repeat each reading after ten minutes. If the surf reaches the second marker, move to the observation deck and finish the survey from there."

/** One of everything a document can hold. */
internal fun richSample(): RichDocument {
    val numbers = "steps"
    fun item(text: String, kind: ListKind, level: Int = 0, checked: Boolean = false, id: String = "l$kind", marker: String? = null) =
        Paragraph(text = text, format = ParagraphFormat(list = ListItem(kind, level, id, marker, checked = checked)))
    fun cell(text: String, bold: Boolean = false, align: Align? = null, shading: Int? = null, columns: Int = 1, rows: Int = 1) =
        TableCell(blocks = listOf(Paragraph(text = text, spans = if (bold) listOf(Span(0, text.length, CharFormat(bold = true))) else emptyList(), format = ParagraphFormat(align = align))),
            shading = shading, columnSpan = columns, rowSpan = rows, vertical = VerticalAlign.MIDDLE)
    val head = 0xFFDCE8F4.toInt()
    return RichDocument(
        header = listOf(rich("West Cove survey\t\t\t\t\t\t\t\t" with CharFormat(size = 9f, color = 0xFF595959.toInt()), OBJECT with CharFormat(field = Field.TITLE, size = 9f, color = 0xFF595959.toInt()), format = ParagraphFormat("No Spacing"))),
        footer = listOf(rich("Page " with plain, OBJECT with CharFormat(field = Field.PAGE), " of " with plain, OBJECT with CharFormat(field = Field.PAGES), format = ParagraphFormat("No Spacing", align = Align.CENTER))),
        footnotes = mapOf("n1" to listOf(Paragraph(text = "Heights are above chart datum, which here is 2.14 m below the harbour's own zero. Older notes use the harbour's zero.")), "n2" to listOf(Paragraph(text = "Second reading by M. Okafor."))),
        comments = mapOf("c1" to Comment("Alex", "Check this against the gauge", 1)),
        blocks = listOf(
            Paragraph(text = "Tide study", format = ParagraphFormat("Title")),
            Paragraph(text = "West Cove and the estuary, spring readings", format = ParagraphFormat("Subtitle")),
            ContentsBlock(),
            Paragraph("h1", "What we measured", format = ParagraphFormat("Heading 1")),
            rich("Every reading has a " with plain, "time" with CharFormat(bold = true), ", a " with plain, "height" with CharFormat(italic = true), " and a " with plain, "place" with CharFormat(underline = Underline.SINGLE),
                ". Some were " with plain, "marked" with CharFormat(highlight = 0xFFFFF200.toInt()), " in the field, some " with plain, "struck out" with CharFormat(strike = true), " later, and one is " with plain,
                "still open to doubt" with CharFormat(underline = Underline.WAVY, color = 0xFFC0392B.toInt()), ". Water is H" with plain, "2" with CharFormat(script = Script.SUB), "O and the gauge covers 4 m" with plain, "2" with CharFormat(script = Script.SUPER),
                ". See " with plain, "the harbour's own tables" with CharFormat(link = "https://example.com/tides"), " for comparison" with plain, OBJECT with CharFormat(footnote = "n1"), "." with plain),
            rich(PROSE with plain, format = ParagraphFormat(align = Align.JUSTIFY)),
            Paragraph(text = "Before you go", format = ParagraphFormat("Heading 2")),
            item("Charge the camera and the receiver", ListKind.CHECK, checked = true), item("Print the harbour chart", ListKind.CHECK, checked = true), item("Pack the tape, the gauge and two pencils", ListKind.CHECK),
            Paragraph(text = "In what order", format = ParagraphFormat("Heading 2")),
            item("Set the gauge to zero and wait for the needle to settle, which takes longer in the cold than the manual says it does", ListKind.NUMBER, id = numbers),
            item("Take the readings", ListKind.NUMBER, id = numbers), item("left bank", ListKind.NUMBER, 1, id = numbers), item("right bank", ListKind.NUMBER, 1, id = numbers), item("Pack up", ListKind.NUMBER, id = numbers),
            item("Bullets", ListKind.BULLET), item("of a second level", ListKind.BULLET, 1), item("and a third", ListKind.BULLET, 2),
            Paragraph(text = "Readings", format = ParagraphFormat("Heading 1")),
            TableBlock(columns = listOf(130f, 90f, 90f, 141f), rows = listOf(
                TableRow(listOf(cell("Place", true, shading = head), cell("Low", true, Align.CENTER, head), cell("High", true, Align.CENTER, head), cell("Remarks", true, shading = head)), header = true),
                TableRow(listOf(cell("Left bank", rows = 2), cell("0.42", align = Align.END), cell("3.18", align = Align.END), cell("Calm, light wind from the west"))),
                TableRow(listOf(cell("0.47", align = Align.END), cell("3.21", align = Align.END), cell("Ten minutes later"))),
                TableRow(listOf(cell("Right bank"), cell("not taken, the ladder was under water", align = Align.CENTER, columns = 2), cell("Repeat on the next spring tide"))))),
            rich("The height at a time follows from " with plain, OBJECT with CharFormat(equation = "h(t) = h_0 + \\sum_{i=1}^{n} A_i \\cos\\left(\\frac{2\\pi t}{T_i} + \\varphi_i\\right)"),
                ", and the mean error is " with plain, OBJECT with CharFormat(equation = "\\sqrt{\\frac{1}{n}\\sum_{k} (x_k - \\bar{x})^2}"), "." with plain, format = ParagraphFormat(spaceBefore = 10f)),
            Paragraph(text = "The tide does not wait for the survey, and neither should you.", format = ParagraphFormat("Quote")),
            Paragraph(text = "Do not go down the ladder alone, and never at the turn of the tide.", format = ParagraphFormat("Callout")),
            Paragraph(text = "fun height(t: Double) =\n    base + waves.sumOf { it.at(t) }", format = ParagraphFormat("Code")),
            Paragraph(text = "From the west", format = ParagraphFormat("Heading 2")),
            ImageBlock(sha256 = "coast", extension = "png", width = 170f, height = 113f, wrap = ImageWrap.SQUARE_START, caption = "The cove at six", cornerRadius = 6f),
            Paragraph(text = PROSE), Paragraph(text = PROSE.take(180), spans = listOf(Span(4, 16, CharFormat(comment = "c1")))),
            ImageBlock(sha256 = "deck", extension = "png", width = 300f, height = 200f, caption = "The observation deck", borderColor = 0xFF333333.toInt(), borderWidth = 1f),
            rich("Large" with CharFormat(size = 28f), " and small in one line, " with plain, "with Times" with CharFormat(font = "Times New Roman", size = 14f), ", " with plain, "small caps" with CharFormat(caps = Caps.SMALL), " and " with plain, "wide" with CharFormat(letterSpacing = 3f), OBJECT with CharFormat(footnote = "n2")),
            rich("Bordered on all sides" with plain, format = ParagraphFormat(align = Align.CENTER, border = ParagraphBorder(0xFF2F6FBF.toInt(), 1f, true, true, true, true))),
            DividerBlock(), Paragraph(text = "Before the break."), PageBreakBlock(), Paragraph(text = "Night readings", format = ParagraphFormat("Heading 1")), Paragraph(text = PROSE),
            ImageBlock(sha256 = "tilt", extension = "png", width = 160f, height = 107f, rotation = 12f), Paragraph(text = "The end."),
        ))
}

private fun code(text: String, language: String? = null) = text.split('\n').map { Paragraph(text = it, format = ParagraphFormat("Code", code = language)) }

/** Notes on a program: blocks of code in several languages, one long enough for the next page, one in a table. */
internal fun codeSample() = RichDocument(blocks = listOf<Block>(Paragraph("title", "The proxy", format = ParagraphFormat("Heading 1")), Paragraph("start", "Install it and look at the version:")) +
    code("brew install cliproxyapi\ncliproxyapi --version") + Paragraph(text = "Then point the tools at it. A line that is too long for the page goes on below itself.") +
    code("export ANTHROPIC_BASE_URL=\"http://127.0.0.1:8317\"  # local only\nexport ANTHROPIC_AUTH_TOKEN='sk-dummy'\n\ncurl -s \"\$ANTHROPIC_BASE_URL/v1/models\" -H \"Authorization: Bearer \$ANTHROPIC_AUTH_TOKEN\" | jq '.data[].id' > models.txt") +
    Paragraph(text = "The settings", format = ParagraphFormat("Heading 2")) +
    code("{\n    \"port\": 8317,\n    \"debug\": false,\n    \"models\": [\"opus\", \"sonnet\"]\n}") + Paragraph(text = "And the program itself:") +
    code("import kotlinx.coroutines.delay\n\n/** Tries again, a little\n * later each time. */\nsuspend fun <T> retry(times: Int = 3, block: suspend () -> T): T {\n    var wait = 250L\n    repeat(times - 1) { round ->\n" +
        "        try {\n            return block()\n        } catch (e: IOException) {\n            println(\"Round \$round failed: \${e.message}\") // and once more\n        }\n        delay(wait)\n        wait = (wait * 1.5).toLong()\n    }\n    return block()\n}\n" +
        "\n@Serializable\ndata class Model(val id: String, val owner: String? = null)\n\nval names = listOf(Model(\"a\"), Model(\"b\")).map { it.id }\nval separator = '\\n'\nval mask = 0xFF_00 and names.size", "kotlin") +
    Paragraph("after", "Both of these are in a table:") +
    TableBlock(columns = listOf(225f, 226f), rows = listOf(TableRow(listOf(TableCell(blocks = code("SELECT id, owner\nFROM models\nWHERE id LIKE 'a%';")), TableCell(blocks = listOf(Paragraph(text = "Words above")) + code("for i in range(3):\n    print(f\"{i}\")")))))) +
    code("no language here\n\tjust\ttabs", "text") + Paragraph(text = "The end."))

/** A book: chapters of prose with headings, lists and now and then a table. */
internal fun longDocument(words: Int): RichDocument {
    val random = Random(7)
    val vocabulary = PROSE.split(' ')
    val blocks = ArrayList<Block>()
    var written = 0
    while (written < words) {
        if (blocks.size % 14 == 0) blocks += Paragraph("p${blocks.size}", "Chapter ${blocks.size / 14 + 1}", format = ParagraphFormat("Heading 1"))
        val count = random.nextInt(20, 110)
        val text = (0 until count).joinToString(" ") { vocabulary[random.nextInt(vocabulary.size)] }
        blocks += Paragraph("p${blocks.size}", text, if (random.nextInt(3) == 0) listOf(Span(3, 12, CharFormat(bold = true))) else emptyList())
        written += count
        if (blocks.size % 40 == 0) blocks += TableBlock("p${blocks.size}", listOf(150f, 150f, 150f), List(4) { TableRow(List(3) { TableCell(blocks = listOf(Paragraph(text = "cell $it"))) }) })
    }
    blocks += Paragraph("last", "The end.")
    return RichDocument(blocks = blocks)
}
