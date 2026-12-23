package com.example.fucknotes.document.formats.docx

import com.example.fucknotes.document.Align
import com.example.fucknotes.document.BuiltInStyles
import com.example.fucknotes.document.Caps
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.NamedStyle
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.Script
import com.example.fucknotes.document.Underline
import com.example.fucknotes.document.formats.FontNames
import com.example.fucknotes.document.formats.XmlNode

/** What a style and everything it is based on state, the document's defaults and Normal left out. */
internal class StatedStyle(
    /** The name it has in the document. */
    val name: String,
    val char: CharFormat,
    val paragraph: ParagraphFormat,
    val numId: String?,
    val listLevel: Int?,
    val contextual: Boolean,
    val outline: Int,
    /** One of Word's helper styles: its look goes onto the paragraph, which is then plain Normal. */
    val inlined: Boolean,
)

internal class DocxStyles(root: XmlNode?, private val formats: DocxFormats) {
    private val nodes = LinkedHashMap<String, XmlNode>()
    private val defaultParagraph: String?
    val defaultTable: String?
    /** The document's defaults alone: what table styles are laid over. */
    val defaultsChar: CharFormat
    val defaultsParagraph: ParagraphFormat
    val normal: NamedStyle
    /** What Normal says itself, which goes over the look of a table. */
    val normalStatedChar: CharFormat
    val normalStatedParagraph: ParagraphFormat
    private val paragraphs = HashMap<String, StatedStyle>()
    private val characters = HashMap<String, CharFormat>()
    private val used = LinkedHashSet<String>()

    init {
        var paragraph: String? = null
        var table: String? = null
        root?.each("w:style") { node ->
            val id = node.attr("w:styleId") ?: return@each
            nodes[id] = node
            if (node.attr("w:default").let { it == "1" || it == "true" || it == "on" }) {
                when (node.attr("w:type")) { "paragraph" -> paragraph = id; "table" -> table = id }
            }
        }
        defaultParagraph = paragraph
        defaultTable = table
        val defaults = root?.child("w:docDefaults")
        val run = defaults?.path("w:rPrDefault", "w:rPr")
        defaultsChar = WORD_CHAR.with(formats.char(run))
        defaultsParagraph = WORD_PARAGRAPH.with(formats.paragraph(defaults?.path("w:pPrDefault", "w:pPr")) { defaultsChar.size!! })
        val chain = chain(defaultParagraph)
        normalStatedChar = chain.fold(CharFormat.Plain) { all, node -> all.with(formats.char(node.child("w:rPr"))) }
        val char = defaultsChar.with(normalStatedChar)
        normalStatedParagraph = chain.fold(ParagraphFormat()) { all, node -> all.with(formats.paragraph(node.child("w:pPr")) { char.size!! }) }
        val format = defaultsParagraph.with(normalStatedParagraph)
        normal = NamedStyle(BuiltInStyles.NORMAL, 0, char.withoutOff(), format.withoutOff().copy(style = BuiltInStyles.NORMAL))
    }

    fun node(id: String?): XmlNode? = nodes[id]

    /** The style and its ancestors, the most general first. */
    fun chain(id: String?): List<XmlNode> {
        val out = ArrayList<XmlNode>()
        var next = id
        while (next != null && out.size < MAX_CHAIN) {
            val node = nodes[next] ?: break
            out += node
            next = node.child("w:basedOn")?.attr("w:val")
        }
        out.reverse()
        return out
    }

    fun paragraph(id: String?): StatedStyle {
        val known = id?.takeIf { nodes[it]?.attr("w:type").let { type -> type == "paragraph" || type == null && it in nodes } } ?: defaultParagraph.orEmpty()
        return paragraphs.getOrPut(known) { state(known) }.also { if (!it.inlined) used += known }
    }

    private fun state(id: String): StatedStyle {
        val chain = chain(id)
        val name = documentName(nodes[id])
        // The page sets the text of notes in its own size, whatever name a file gives that size.
        if (nodes[id]?.child("w:name")?.attr("w:val")?.lowercase() in NOTE_TEXT) {
            return StatedStyle(BuiltInStyles.NORMAL, CharFormat.Plain, ParagraphFormat(), null, null, false, 0, inlined = true)
        }
        val outline = chain.lastOrNull { it.path("w:pPr", "w:outlineLvl") != null }?.path("w:pPr", "w:outlineLvl")?.int("w:val")?.plus(1) ?: 0
        val numbering = chain.lastOrNull { it.path("w:pPr", "w:numPr") != null }?.path("w:pPr", "w:numPr")
        val numId = numbering?.child("w:numId")?.attr("w:val")
        val level = numbering?.child("w:ilvl")?.int("w:val")
        val contextual = chain.lastOrNull { it.path("w:pPr", "w:contextualSpacing") != null }?.path("w:pPr", "w:contextualSpacing")?.on() == true
        if (id == defaultParagraph || nodes[id] == null) {
            return StatedStyle(BuiltInStyles.NORMAL, CharFormat.Plain, ParagraphFormat(), numId, level, contextual, 0, inlined = false)
        }
        // Normal itself is under every style of the document, so it is not repeated in them.
        val own = chain.filter { it.attr("w:styleId") != defaultParagraph }
        val char = own.fold(CharFormat.Plain) { all, node -> all.with(formats.char(node.child("w:rPr"))) }
        val paragraph = own.fold(ParagraphFormat()) { all, node ->
            all.with(formats.paragraph(node.child("w:pPr")) { char.size ?: normal.char.size!! })
        }
        if (name == BuiltInStyles.CODE && contextual && paragraph.isCodeBox()) {
            return StatedStyle(name, char, paragraph.copy(style = name, border = null, spaceAfter = 0f), numId, level, false, 0, inlined = false)
        }
        val apart = own.size == chain.size && defaultParagraph != null
        return StatedStyle(
            name,
            if (apart) defaultsChar.where(normal.char).with(char) else char,
            (if (apart) defaultsParagraph.where(normal.paragraph).with(paragraph) else paragraph).copy(style = name),
            numId, level, contextual,
            if (name.startsWith("Heading ")) (name.last() - '0').coerceIn(0, 6) else outline.takeIf { it in 1..6 } ?: 0,
            inlined = name == BuiltInStyles.NORMAL,
        )
    }

    /** The border [DocxStyleSheet] puts around code to give it padding: all sides, in the colour of the box. */
    private fun ParagraphFormat.isCodeBox() = border?.let { it.top && it.bottom && it.start && it.end && it.color == shading } == true

    fun character(id: String?): CharFormat {
        if (id == null) return CharFormat.Plain
        return characters.getOrPut(id) {
            // The marks of notes, comments and links are drawn by the page itself.
            if (nodes[id]?.child("w:name")?.attr("w:val")?.lowercase() in DRAWN_BY_THE_PAGE) return@getOrPut CharFormat.Plain
            chain(id).fold(CharFormat.Plain) { all, node -> all.with(formats.char(node.child("w:rPr"))) }
        }
    }

    /** Styles the document needs of its own: changed built-in ones, and others it uses or its author made. */
    fun collect(): Map<String, NamedStyle> = buildMap {
        if (!normal.sameAs(BuiltInStyles.normal)) put(BuiltInStyles.NORMAL, normal)
        for ((id, node) in nodes) {
            if (id == defaultParagraph || node.attr("w:type") != "paragraph" || size >= MAX_STYLES) continue
            val name = documentName(node)
            if (name == BuiltInStyles.NORMAL || name in this) continue
            val builtIn = BuiltInStyles.byName[name]
            val custom = node.attr("w:customStyle").let { it == "1" || it == "true" }
            if (builtIn == null && !custom && id !in used) continue
            val stated = paragraphs.getOrPut(id) { state(id) }
            val next = node.child("w:next")?.attr("w:val")?.let { nodes[it] }?.let(::documentName) ?: name
            val style = NamedStyle(name, stated.outline, stated.char, stated.paragraph, next)
            if (builtIn == null || !style.sameAs(builtIn)) put(name, style)
        }
    }

    private fun NamedStyle.sameAs(other: NamedStyle): Boolean =
        FontNames.same(char.font, other.char.font) && copy(char = char.copy(font = other.char.font)) == other

    companion object {
        private const val MAX_CHAIN = 24
        private const val MAX_STYLES = 200

        /** What Word assumes where a file says nothing at all. */
        val WORD_CHAR = CharFormat(font = "Times New Roman", size = 10f, color = 0xFF000000.toInt())
        val WORD_PARAGRAPH = ParagraphFormat(align = Align.START, spaceBefore = 0f, spaceAfter = 0f, lineSpacing = 1f, indentStart = 0f, indentEnd = 0f, firstLine = 0f)

        private val DRAWN_BY_THE_PAGE = setOf("hyperlink", "followedhyperlink", "footnote reference", "endnote reference", "annotation reference", "internet link")

        private val NOTE_TEXT = setOf("footnote text", "endnote text")
        private val OURS = BuiltInStyles.all.associate { it.name.lowercase() to it.name }
        private val HELPERS = listOf("list", "toc ", "index", "header", "footer", "footnote text", "endnote text", "annotation text", "normal (web)")

        /** Word's names are the same in every language; only the ids are translated. */
        fun documentName(style: XmlNode?): String {
            val name = style?.child("w:name")?.attr("w:val")?.trim()?.ifEmpty { null } ?: style?.attr("w:styleId") ?: return BuiltInStyles.NORMAL
            val lower = name.lowercase()
            OURS[lower]?.let { return it }
            if (lower == "toc heading") return name
            if (style?.attr("w:customStyle").let { it != "1" && it != "true" } && HELPERS.any { lower.startsWith(it) }) return BuiltInStyles.NORMAL
            return name
        }
    }
}

/** The properties of this format that [other] states differently. */
internal fun CharFormat.where(other: CharFormat) = CharFormat(
    bold = if (other.bold == true && bold != true) false else null,
    italic = if (other.italic == true && italic != true) false else null,
    underline = (underline ?: Underline.NONE).takeIf { it != (other.underline ?: Underline.NONE) },
    strike = if (other.strike == true && strike != true) false else null,
    font = font.takeIf { it != other.font }, size = size.takeIf { it != other.size }, color = color.takeIf { it != other.color },
    highlight = (highlight ?: 0).takeIf { it != (other.highlight ?: 0) },
    script = (script ?: Script.NORMAL).takeIf { it != (other.script ?: Script.NORMAL) },
    letterSpacing = (letterSpacing ?: 0f).takeIf { it != (other.letterSpacing ?: 0f) },
    caps = (caps ?: Caps.NONE).takeIf { it != (other.caps ?: Caps.NONE) },
)

internal fun ParagraphFormat.where(other: ParagraphFormat) = ParagraphFormat(
    align = align.takeIf { it != other.align },
    spaceBefore = spaceBefore.takeIf { it != other.spaceBefore }, spaceAfter = spaceAfter.takeIf { it != other.spaceAfter },
    lineSpacing = lineSpacing.takeIf { it != other.lineSpacing },
    indentStart = indentStart.takeIf { it != other.indentStart }, indentEnd = indentEnd.takeIf { it != other.indentEnd },
    firstLine = firstLine.takeIf { it != other.firstLine },
    shading = (shading ?: 0).takeIf { it != (other.shading ?: 0) },
    border = (border ?: DocxFormats.NO_BORDER).takeIf { it != (other.border ?: DocxFormats.NO_BORDER) },
)

/** Without the properties that only say "not": at the root of all styles they say nothing. */
private fun CharFormat.withoutOff() = copy(
    bold = bold.takeIf { it == true }, italic = italic.takeIf { it == true }, strike = strike.takeIf { it == true },
    underline = underline.takeIf { it != Underline.NONE }, highlight = highlight.takeIf { it != 0 },
    script = script.takeIf { it != Script.NORMAL }, letterSpacing = letterSpacing.takeIf { it != 0f }, caps = caps.takeIf { it != Caps.NONE },
)

private fun ParagraphFormat.withoutOff() = copy(
    shading = shading.takeIf { it != 0 }, border = border.takeIf { it != DocxFormats.NO_BORDER },
    keepWithNext = keepWithNext.takeIf { it == true }, pageBreakBefore = pageBreakBefore.takeIf { it == true },
)
