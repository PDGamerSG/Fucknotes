package com.example.fucknotes.document

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * A Word-style document. All lengths are points (1/72 inch), all colours are ARGB ints.
 *
 * Everything here is immutable and shares structure: an edit replaces the blocks it touches and
 * keeps the rest by identity, so layout caches can compare blocks with `===`.
 *
 * A null property means "as the style says". Pictures are named by the SHA-256 of their bytes; the
 * bytes travel as the note's media, never inside the document.
 */
@Serializable
data class RichDocument(
    val version: Int = VERSION,
    val setup: PageSetup = PageSetup(),
    /** Only the built-in styles the user changed, and styles of the user's own. */
    val styles: Map<String, NamedStyle> = emptyMap(),
    val blocks: List<Block> = listOf(Paragraph()),
    val header: List<Paragraph> = emptyList(),
    val footer: List<Paragraph> = emptyList(),
    /** By the id a [CharFormat.footnote] names. */
    val footnotes: Map<String, List<Paragraph>> = emptyMap(),
    /** By the id a [CharFormat.comment] names. */
    val comments: Map<String, Comment> = emptyMap(),
) {
    fun style(name: String): NamedStyle = styles[name] ?: BuiltInStyles.byName[name] ?: BuiltInStyles.normal

    companion object {
        const val VERSION = 1
    }
}

@Serializable
data class Comment(val author: String = "", val text: String = "", val createdAt: Long = 0, val resolved: Boolean = false)

@Serializable
data class PageSetup(
    /** Of the sheet as it is held: landscape is wider than high. */
    val width: Float = A4_WIDTH,
    val height: Float = A4_HEIGHT,
    val marginTop: Float = 72f,
    val marginBottom: Float = 72f,
    val marginLeft: Float = 72f,
    val marginRight: Float = 72f,
    val headerDistance: Float = 36f,
    val footerDistance: Float = 36f,
    val differentFirstPage: Boolean = false,
    /** 0: no tint. */
    val pageColor: Int = 0,
) {
    val contentWidth: Float get() = width - marginLeft - marginRight
    val contentHeight: Float get() = height - marginTop - marginBottom

    companion object {
        const val A4_WIDTH = 595.3f
        const val A4_HEIGHT = 841.9f
    }
}

/** One item of the text column. [id] is unique in the document and survives edits. */
@Serializable
sealed interface Block {
    val id: String
}

@Serializable
@SerialName("p")
data class Paragraph(
    override val id: String = newBlockId(),
    val text: String = "",
    /** Sorted, not overlapping, none empty; stretches without one are plain. */
    val spans: List<Span> = emptyList(),
    val format: ParagraphFormat = ParagraphFormat(),
) : Block

/** Formatting of `text[start, end)`. An inline object sits on one [OBJECT] character. */
@Serializable
data class Span(val start: Int, val end: Int, val format: CharFormat)

@Serializable
data class CharFormat(
    val bold: Boolean? = null,
    val italic: Boolean? = null,
    val underline: Underline? = null,
    val strike: Boolean? = null,
    val font: String? = null,
    val size: Float? = null,
    val color: Int? = null,
    val highlight: Int? = null,
    val script: Script? = null,
    val letterSpacing: Float? = null,
    val caps: Caps? = null,
    /** An address, or "#<block id>" for a place in this document. */
    val link: String? = null,
    val footnote: String? = null,
    val comment: String? = null,
    /** LaTeX source; the character under it is [OBJECT]. */
    val equation: String? = null,
    /** Text the page fills in: the character under it is [OBJECT]. */
    val field: Field? = null,
) {
    /** This formatting with whatever [over] states on top. */
    fun with(over: CharFormat) = CharFormat(
        over.bold ?: bold, over.italic ?: italic, over.underline ?: underline, over.strike ?: strike,
        over.font ?: font, over.size ?: size, over.color ?: color, over.highlight ?: highlight,
        over.script ?: script, over.letterSpacing ?: letterSpacing, over.caps ?: caps, over.link ?: link,
        over.footnote ?: footnote, over.comment ?: comment, over.equation ?: equation, over.field ?: field,
    )

    val isPlain: Boolean get() = this == Plain

    companion object {
        val Plain = CharFormat()
        const val OBJECT = '\uFFFC'
    }
}

@Serializable enum class Underline { NONE, SINGLE, DOUBLE, DOTTED, DASHED, WAVY }
@Serializable enum class Script { NORMAL, SUPER, SUB }
@Serializable enum class Caps { NONE, ALL, SMALL }
@Serializable enum class Field { PAGE, PAGES, DATE, TITLE }
@Serializable enum class Align { START, CENTER, END, JUSTIFY }
@Serializable enum class ListKind { BULLET, NUMBER, CHECK }

@Serializable
data class ParagraphFormat(
    val style: String = BuiltInStyles.NORMAL,
    val align: Align? = null,
    val spaceBefore: Float? = null,
    val spaceAfter: Float? = null,
    /** A multiple of the font's own line height. */
    val lineSpacing: Float? = null,
    val indentStart: Float? = null,
    val indentEnd: Float? = null,
    /** Extra indent of the first line; negative hangs it. */
    val firstLine: Float? = null,
    val shading: Int? = null,
    val border: ParagraphBorder? = null,
    val list: ListItem? = null,
    val pageBreakBefore: Boolean? = null,
    val keepWithNext: Boolean? = null,
    /** The language of a line of code, as a fence in Markdown names it. Without one it is worked out from the code. */
    val code: String? = null,
) {
    fun with(over: ParagraphFormat) = ParagraphFormat(
        over.style, over.align ?: align, over.spaceBefore ?: spaceBefore, over.spaceAfter ?: spaceAfter,
        over.lineSpacing ?: lineSpacing, over.indentStart ?: indentStart, over.indentEnd ?: indentEnd,
        over.firstLine ?: firstLine, over.shading ?: shading, over.border ?: border, over.list ?: list,
        over.pageBreakBefore ?: pageBreakBefore, over.keepWithNext ?: keepWithNext, over.code ?: code,
    )
}

@Serializable
data class ParagraphBorder(
    val color: Int, val width: Float = 0.75f,
    val top: Boolean = false, val bottom: Boolean = false, val start: Boolean = false, val end: Boolean = false,
)

/** Numbers are never stored: they are counted from the paragraphs before, per [listId] and level. */
@Serializable
data class ListItem(
    val kind: ListKind,
    val level: Int = 0,
    /** Paragraphs with the same id count on together. */
    val listId: String = "",
    /** "disc", "circle", "square", "dash", "arrow", "check"; "1.", "1)", "a.", "A.", "i.", "I.", "1.1." */
    val marker: String? = null,
    /** Starts counting here instead of continuing. */
    val startAt: Int? = null,
    val checked: Boolean = false,
)

@Serializable
@SerialName("table")
data class TableBlock(
    override val id: String = newBlockId(),
    /** Widths in points, one for each grid column. */
    val columns: List<Float>,
    val rows: List<TableRow>,
    val borderColor: Int = 0xFF000000.toInt(),
    val borderWidth: Float = 0.5f,
    val align: Align = Align.START,
    val cellPadding: Float = 5.4f,
) : Block

@Serializable
data class TableRow(
    val cells: List<TableCell>,
    /** The least height; content makes a row taller. */
    val height: Float = 0f,
    /** Repeated at the top of every page the table runs onto. */
    val header: Boolean = false,
)

/** Every grid position a span covers other than its first has no cell in [TableRow.cells]. */
@Serializable
data class TableCell(
    val id: String = newBlockId(),
    val blocks: List<Paragraph> = listOf(Paragraph()),
    val columnSpan: Int = 1,
    val rowSpan: Int = 1,
    val shading: Int? = null,
    val vertical: VerticalAlign = VerticalAlign.TOP,
)

@Serializable enum class VerticalAlign { TOP, MIDDLE, BOTTOM }

@Serializable
@SerialName("image")
data class ImageBlock(
    override val id: String = newBlockId(),
    val sha256: String,
    /** File extension without the dot. */
    val extension: String,
    /** As shown, after cropping. */
    val width: Float,
    val height: Float,
    val align: Align = Align.CENTER,
    val wrap: ImageWrap = ImageWrap.BLOCK,
    /** Clockwise, any angle. */
    val rotation: Float = 0f,
    /** The part of the picture that shows, as fractions of it. */
    val cropLeft: Float = 0f,
    val cropTop: Float = 0f,
    val cropRight: Float = 1f,
    val cropBottom: Float = 1f,
    val cornerRadius: Float = 0f,
    val borderColor: Int = 0,
    val borderWidth: Float = 0f,
    val alt: String = "",
    val caption: String = "",
) : Block

/** BLOCK: on a line of its own. SQUARE_*: the text after it flows beside it. */
@Serializable enum class ImageWrap { BLOCK, SQUARE_START, SQUARE_END }

@Serializable
@SerialName("rule")
data class DividerBlock(override val id: String = newBlockId(), val color: Int = 0xFFB8BDC7.toInt(), val thickness: Float = 0.75f) : Block

@Serializable
@SerialName("break")
data class PageBreakBlock(override val id: String = newBlockId()) : Block

/** A table of contents, filled from the headings when it is laid out. */
@Serializable
@SerialName("toc")
data class ContentsBlock(override val id: String = newBlockId(), val title: String = "Contents", val maxLevel: Int = 3) : Block

@Serializable
data class NamedStyle(
    val name: String,
    /** 1 to 6 for headings, else 0. */
    val outline: Int = 0,
    val char: CharFormat = CharFormat(),
    val paragraph: ParagraphFormat = ParagraphFormat(),
    /** The style of the paragraph Enter starts after one of this style. */
    val next: String = BuiltInStyles.NORMAL,
)

fun newBlockId(): String = UUID.randomUUID().toString().substring(0, 13)

/** The document was written by a newer build; opening it here would drop what it cannot read. */
class NewerDocument : IllegalStateException("This document was made with a newer version of the app. Update to open it.")

object DocumentCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; classDiscriminator = "t" }

    fun encode(document: RichDocument): String = json.encodeToString(RichDocument.serializer(), document)

    /** Blank text is a new document. Throws [NewerDocument] or SerializationException, never guesses. */
    fun decode(text: String): RichDocument {
        if (text.isBlank()) return RichDocument()
        // The version is read alone first: a newer block type must say "update", not "damaged".
        if (json.decodeFromString(Header.serializer(), text).version > RichDocument.VERSION) throw NewerDocument()
        val document = json.decodeFromString(RichDocument.serializer(), text)
        return if (document.blocks.isEmpty()) document.copy(blocks = listOf(Paragraph())) else document
    }

    @Serializable
    private data class Header(val version: Int = RichDocument.VERSION)
}

/** What search, the shelf and older screens read: the words, one line for each paragraph. */
fun RichDocument.plainText(): String = buildString {
    fun add(paragraphs: List<Paragraph>, separator: String) = paragraphs.forEachIndexed { i, p ->
        if (i > 0) append(separator)
        append(p.text.replace(CharFormat.OBJECT.toString(), ""))
    }
    for (block in blocks) {
        when (block) {
            is Paragraph -> add(listOf(block), "")
            is TableBlock -> block.rows.forEachIndexed { r, row ->
                if (r > 0) append('\n')
                row.cells.forEachIndexed { c, cell -> if (c > 0) append('\t'); add(cell.blocks, " ") }
            }
            is ImageBlock -> append(block.caption)
            is DividerBlock, is PageBreakBlock, is ContentsBlock -> continue
        }
        append('\n')
    }
}.trimEnd()

/** Every picture the document shows, each once, in reading order. */
fun RichDocument.pictures(): List<ImageBlock> = blocks.filterIsInstance<ImageBlock>().distinctBy { it.sha256 }
