package com.example.fucknotes.document.formats.docx

import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.Comment
import com.example.fucknotes.document.Field
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.formats.escape
import com.example.fucknotes.document.formats.escaped
import com.example.fucknotes.document.formats.isObject
import com.example.fucknotes.document.formats.latex.Omml
import com.example.fucknotes.document.formats.runs

/** What the parts of one file share while they are written. */
internal class DocxWriting(val document: RichDocument, val title: String) {
    val styles = DocxStyleSheet(document)
    val lists = DocxListWriter()
    val comments = DocxCommentMarks(document)
    val footnotes = ArrayList<List<Paragraph>>()
    /** Bookmarks that carry the languages of code, by the paragraph each block begins with. */
    val languages: Map<String, String> = DocxCodeMarks.of(document)
    /** Blocks that links lead to. */
    val places: Set<String> = collectPlaces()
    private var ids = 0

    /** Numbers for bookmarks, controls and pictures: each kind only needs its own to differ. */
    fun nextId(): Int = ++ids

    private fun collectPlaces(): Set<String> {
        val out = HashSet<String>()
        fun add(paragraphs: List<Paragraph>) {
            for (p in paragraphs) for (span in p.spans) span.format.link?.takeIf { it.startsWith("#") }?.let { out += it.substring(1) }
        }
        document.eachParagraph { add(listOf(it)) }
        add(document.header); add(document.footer)
        document.footnotes.values.forEach(::add)
        return out
    }

    companion object {
        /** Bookmark names: letters, digits and underscores, 40 at most. The underscore hides them in Word's list. */
        fun bookmark(blockId: String): String = "_b" + blockId.map { if (it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9') it else '_' }.joinToString("").take(38)
    }
}

/** Every paragraph of the body in reading order, those in table cells included. */
internal inline fun RichDocument.eachParagraph(action: (Paragraph) -> Unit) {
    for (block in blocks) when (block) {
        is Paragraph -> action(block)
        is com.example.fucknotes.document.TableBlock -> for (row in block.rows) for (cell in row.cells) for (p in cell.blocks) action(p)
        else -> Unit
    }
}

/**
 * Word marks where a comment begins and ends, once each. A comment whose text was split by an edit
 * reaches from its first piece to its last.
 */
internal class DocxCommentMarks(document: RichDocument) {
    private val left = HashMap<String, Int>()
    private val numbers = LinkedHashMap<String, Int>()
    private val comments = document.comments

    init {
        document.eachParagraph { p -> p.runs { _, format -> known(format)?.let { left[it] = (left[it] ?: 0) + 1 } } }
    }

    private fun known(format: CharFormat): String? = format.comment?.takeIf { it in comments }

    val used: List<Pair<Int, Comment>> get() = numbers.map { (id, number) -> number to comments.getValue(id) }

    fun before(format: CharFormat): String {
        val id = known(format) ?: return ""
        if (id in numbers) return ""
        numbers[id] = numbers.size
        return "<w:commentRangeStart w:id=\"${numbers[id]}\"/>"
    }

    fun after(format: CharFormat): String {
        val id = known(format) ?: return ""
        val rest = left.getValue(id) - 1
        left[id] = rest
        if (rest > 0) return ""
        val number = numbers.getValue(id)
        return "<w:commentRangeEnd w:id=\"$number\"/><w:r><w:rPr><w:rStyle w:val=\"CommentReference\"/></w:rPr><w:commentReference w:id=\"$number\"/></w:r>"
    }
}

/** Writes paragraphs into one part: the body, a header or footer, or the notes. */
internal class DocxTextWriter(private val writing: DocxWriting, private val relations: DocxRelations, private val place: Place) {
    enum class Place { BODY, MARGIN, NOTE }

    /**
     * [before] is finished XML for the start of the paragraph: pictures that hang on it, the mark of a
     * note. [bookmarks] are names that lead here.
     */
    fun paragraph(out: StringBuilder, paragraph: Paragraph, before: String = "", bookmarks: List<String> = emptyList()) {
        val format = paragraph.format
        // Word has no lists in styles the way a document may, so the item says it itself.
        val item = format.list ?: writing.document.style(format.style).paragraph.list
        out.append("<w:p><w:pPr>")
        val style = writing.styles.id(format.style) ?: when {
            item != null -> "ListParagraph"
            place == Place.NOTE -> "FootnoteText"
            else -> null
        }
        out.paragraphProperties(format.copy(list = null), style, item?.let(writing.lists::next).orEmpty())
        out.append("</w:pPr>")

        val names = bookmarks + listOfNotNull(DocxWriting.bookmark(paragraph.id).takeIf { paragraph.id in writing.places }, writing.languages[paragraph.id])
        val ids = names.map { name -> writing.nextId().also { out.append("<w:bookmarkStart w:id=\"$it\" w:name=\"$name\"/>") } }
        out.append(before)
        if (item?.kind == ListKind.CHECK) checkbox(out, item.checked)
        runs(out, paragraph)
        ids.forEach { out.append("<w:bookmarkEnd w:id=\"$it\"/>") }
        out.append("</w:p>")
    }

    /** Word's own checkbox: a click ticks it. */
    private fun checkbox(out: StringBuilder, checked: Boolean) {
        out.append("<w:sdt><w:sdtPr><w:id w:val=\"${100_000 + writing.nextId()}\"/><w14:checkbox><w14:checked w14:val=\"${if (checked) 1 else 0}\"/>")
        out.append("<w14:checkedState w14:val=\"2612\" w14:font=\"MS Gothic\"/><w14:uncheckedState w14:val=\"2610\" w14:font=\"MS Gothic\"/></w14:checkbox></w:sdtPr>")
        out.append("<w:sdtContent><w:r><w:rPr><w:rFonts w:ascii=\"MS Gothic\" w:eastAsia=\"MS Gothic\" w:hAnsi=\"MS Gothic\" w:hint=\"eastAsia\"/></w:rPr><w:t>")
        out.append(if (checked) '\u2612' else '\u2610').append("</w:t></w:r></w:sdtContent></w:sdt><w:r><w:tab/></w:r>")
    }

    private fun runs(out: StringBuilder, paragraph: Paragraph) {
        var link: String? = null
        paragraph.runs { text, format ->
            val address = format.link?.takeIf { it.isNotBlank() }
            if (address != link) {
                if (link != null) out.append("</w:hyperlink>")
                if (address != null) open(out, address)
                link = address
            }
            if (place == Place.BODY) out.append(writing.comments.before(format))
            run(out, text, format)
            if (place == Place.BODY) out.append(writing.comments.after(format))
        }
        if (link != null) out.append("</w:hyperlink>")
    }

    private fun open(out: StringBuilder, address: String) {
        if (address.startsWith("#")) {
            out.append("<w:hyperlink w:anchor=\"${DocxWriting.bookmark(address.substring(1))}\" w:history=\"1\">")
        } else {
            out.append("<w:hyperlink r:id=\"${relations.add("hyperlink", DocxRelations.address(address), external = true)}\" w:history=\"1\">")
        }
    }

    private fun run(out: StringBuilder, text: String, format: CharFormat) {
        val look = format.copy(link = null, footnote = null, comment = null, equation = null, field = null)
        val linked = if (format.link.isNullOrBlank()) null else "Hyperlink"
        val equation = format.equation
        when {
            equation != null -> {
                val math = Omml.write(equation)
                // What Word's equations cannot show stays readable as its source.
                if (math != null) out.append(math) else plain(out, equation, look, linked)
            }
            format.field != null -> field(out, format.field, look, linked)
            else -> {
                plain(out, text, look, linked)
                format.footnote?.let { footnote(out, it, look) }
            }
        }
    }

    private fun footnote(out: StringBuilder, id: String, look: CharFormat) {
        // Notes live on pages: one cannot have another, and headers cannot have any.
        if (place != Place.BODY) return
        writing.footnotes += writing.document.footnotes[id] ?: listOf(Paragraph())
        out.append("<w:r><w:rPr>").runProperties(look, "FootnoteReference").append("</w:rPr><w:footnoteReference w:id=\"${writing.footnotes.size}\"/></w:r>")
    }

    private fun field(out: StringBuilder, field: Field, look: CharFormat, style: String?) {
        val (code, result) = when (field) {
            Field.PAGE -> "PAGE" to "1"
            Field.PAGES -> "NUMPAGES" to "1"
            Field.DATE -> "DATE \\@ &quot;d MMMM yyyy&quot;" to java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy"))
            Field.TITLE -> "TITLE" to writing.title
        }
        fun part(content: String) { properties(out.append("<w:r>"), look, style).append(content).append("</w:r>") }
        part("<w:fldChar w:fldCharType=\"begin\"/>")
        part("<w:instrText xml:space=\"preserve\"> $code </w:instrText>")
        part("<w:fldChar w:fldCharType=\"separate\"/>")
        part("<w:t xml:space=\"preserve\">${escape(result)}</w:t>")
        part("<w:fldChar w:fldCharType=\"end\"/>")
    }

    private fun properties(out: StringBuilder, look: CharFormat, style: String?): StringBuilder {
        if (look.isPlain && style == null) return out
        return out.append("<w:rPr>").runProperties(look, style).append("</w:rPr>")
    }

    /** Text, with the characters Word has elements for. */
    fun plain(out: StringBuilder, text: String, look: CharFormat = CharFormat.Plain, style: String? = null) {
        val visible = if (text.indexOf(CharFormat.OBJECT) >= 0) text.replace(CharFormat.OBJECT.toString(), "") else text
        if (visible.isEmpty()) return
        properties(out.append("<w:r>"), look, style)
        var from = 0
        fun flush(to: Int) {
            if (to > from) out.append("<w:t xml:space=\"preserve\">").escaped(visible.substring(from, to)).append("</w:t>")
        }
        for (i in visible.indices) {
            val element = when (visible[i]) { '\n' -> "<w:br/>"; '\t' -> "<w:tab/>"; else -> continue }
            flush(i)
            out.append(element)
            from = i + 1
        }
        flush(visible.length)
        out.append("</w:r>")
    }

    companion object {
        /** What a cell holds that another one covers: Word asks for a paragraph in every cell. */
        const val COVERED = "<w:p><w:pPr><w:spacing w:before=\"0\" w:after=\"0\" w:line=\"20\" w:lineRule=\"exact\"/><w:rPr><w:sz w:val=\"2\"/></w:rPr></w:pPr></w:p>"
        /** Closes a table: Word needs a paragraph after each, or it joins it to the next. */
        const val SPACER = "<w:p><w:pPr><w:spacing w:before=\"0\" w:after=\"0\" w:line=\"20\" w:lineRule=\"exact\"/><w:rPr><w:vanish/><w:sz w:val=\"2\"/></w:rPr></w:pPr></w:p>"
        val CAPTION = ParagraphFormat("Caption")
    }
}
