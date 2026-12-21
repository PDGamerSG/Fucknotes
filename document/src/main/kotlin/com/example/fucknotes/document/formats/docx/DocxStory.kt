package com.example.fucknotes.document.formats.docx

import com.example.fucknotes.document.Align
import com.example.fucknotes.document.Block
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ContentsBlock
import com.example.fucknotes.document.DividerBlock
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.ListItem
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.PageBreakBlock
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.Script
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.formats.HtmlDocument
import com.example.fucknotes.document.formats.TextBuilder
import com.example.fucknotes.document.formats.XmlNode
import com.example.fucknotes.document.formats.latex.Omml

/** Formatting a table lays under the text of one of its cells. */
internal class CellLayer(val char: CharFormat, val paragraph: ParagraphFormat)

/**
 * Reads a run of paragraphs and tables: the body, a cell, a note or a header. Word puts pictures,
 * breaks and boxes inside paragraphs; here they are blocks, so a paragraph may come out in parts.
 */
internal class DocxStory(private val context: DocxContext, private val part: DocxPart, private val cell: CellLayer? = null) {
    private val out = ArrayList<Block>()
    private val text = TextBuilder()
    private val fields = OpenFields()
    private val drawings = DocxDrawings(context, part)
    private val openComments = ArrayList<String>()
    private val bookmarks = ArrayList<String>()

    /** Sections met so far: their properties, and how many blocks came before their end. */
    val sections = ArrayList<Pair<XmlNode, Int>>()

    private var sectionBreak: PageBreakBlock? = null

    // The paragraph being read.
    private var style: StatedStyle = context.styles.paragraph(null)
    private var format = ParagraphFormat()
    private var under = CharFormat.Plain
    private var list: ListItem? = null
    private var checklist: DocxNumbering.Item? = null
    private var first = true
    private var split = false
    private var inContents = false
    private var loneEquation = false
    /** An empty paragraph with a hidden mark: Word needs one between two tables, and shows nothing of it. */
    private var spacer = false
    private var before = ArrayList<Block>()
    private var after = ArrayList<Block>()
    private var joined = false

    // For Word's "no space between paragraphs of the same style".
    private var lastContextual: String? = null

    fun read(container: XmlNode): List<Block> {
        for (node in container.children) block(node)
        if (joined) finishParagraph()
        // Bookmarks after everything point at the last block.
        out.lastOrNull()?.let { last -> bookmarks.forEach { context.bookmarks.getOrPut(it) { last.id } } }
        return out
    }

    private fun block(node: XmlNode) {
        when (node.name) {
            "w:p" -> paragraph(node)
            "w:tbl" -> { if (joined) finishParagraph(); add(DocxTable(context, part, ::story).read(node)) }
            "w:sdt" -> if (isContents(node)) contents(node) else node.child("w:sdtContent")?.children?.forEach(::block)
            "w:ins", "w:moveTo", "w:customXml", "w:smartTag" -> { if (node.name[2] != 'c' && node.name[2] != 's') tracked(); node.children.forEach(::block) }
            "w:del", "w:moveFrom" -> tracked()
            "mc:AlternateContent" -> alternate(node).forEach(::block)
            "w:bookmarkStart" -> node.attr("w:name")?.let { bookmarks += it }
            "w:commentRangeStart" -> node.attr("w:id")?.let { openComments += it }
            "w:commentRangeEnd" -> openComments.remove(node.attr("w:id"))
            "w:sectPr" -> section(node)
            "w:altChunk" -> chunk(node)
            "m:oMathPara", "m:oMath" -> { begin(null); inline(node, CharFormat.Plain); finishParagraph() }
        }
    }

    private fun story(container: XmlNode, layer: CellLayer): List<Block> = DocxStory(context, part, layer).read(container)

    private fun tracked() = context.notes.warn("Tracked changes were taken as accepted.")

    private fun add(blocks: List<Block>) {
        for (block in blocks) {
            if (bookmarks.isNotEmpty()) bookmarks.forEach { context.bookmarks.getOrPut(it) { block.id } }
            bookmarks.clear()
            out += block
        }
    }

    // Paragraphs

    private fun paragraph(node: XmlNode) {
        val pPr = node.child("w:pPr")
        // The mark of the paragraph before was deleted: this text goes on in it.
        if (!joined) begin(pPr)
        joined = false
        for (child in node.children) if (child.name != "w:pPr") inline(child, CharFormat.Plain)
        if (pPr?.path("w:rPr", "w:del") != null || pPr?.path("w:rPr", "w:moveFrom") != null) {
            tracked()
            joined = true
        } else {
            finishParagraph()
        }
        pPr?.child("w:sectPr")?.let { section ->
            section(section)
            out += PageBreakBlock().also { sectionBreak = it }
        }
    }

    /** Each section says how it began itself, so the break before it stands or falls only now. */
    private fun section(node: XmlNode) {
        val type = node.child("w:type")?.attr("w:val")
        if (type == "continuous" || type == "nextColumn") sectionBreak?.let(out::remove)
        sectionBreak = null
        sections += node to out.size
    }

    private fun begin(pPr: XmlNode?) {
        val styleId = pPr?.child("w:pStyle")?.attr("w:val")
        style = context.styles.paragraph(styleId)
        under = if (style.inlined) style.char else CharFormat.Plain
        cell?.let { layer ->
            // Word lays a table's look over the document's defaults, but under what the style says.
            under = layer.char.without(context.styles.normalStatedChar.with(style.char)).with(under)
        }
        val direct = context.formats.paragraph(pPr) { style.char.size ?: context.styles.normal.char.size!! }.copy(style = style.name)
        val numPr = pPr?.child("w:numPr")
        val numId = numPr?.child("w:numId")?.attr("w:val") ?: style.numId
        val item = context.numbering.item(numId, numPr?.child("w:ilvl")?.int("w:val") ?: style.listLevel, styleId)

        var look = if (style.inlined) style.paragraph.copy(style = style.name) else ParagraphFormat(style.name)
        if (item != null) look = look.copy(indentStart = null, firstLine = null)
        cell?.let { look = it.paragraph.without(context.styles.normalStatedParagraph.with(style.paragraph)).with(look) }
        format = look.with(direct)
        // "Automatic" shading says something only over a style that has one.
        if (format.shading == 0 && (style.paragraph.shading ?: context.styles.normal.paragraph.shading ?: 0) == 0) format = format.copy(shading = null)
        if (format.border == DocxFormats.NO_BORDER && style.paragraph.border == null && context.styles.normal.paragraph.border == null) format = format.copy(border = null)

        list = null
        checklist = null
        if (item != null) {
            if (format.indentStart == null) format = format.copy(indentStart = item.indentStart)
            if (format.firstLine == null) format = format.copy(firstLine = item.firstLine)
            if (item.literal == null) list = item.list else checklist = item
        }
        contextual(pPr, item != null)
        first = true
        skipSpace = false
        split = false
        inContents = fields.inContents
        loneEquation = false
        spacer = pPr?.path("w:rPr", "w:vanish")?.on() == true
        // The word a level puts before the text without counting, such as "Note:".
        checklist?.literal?.takeIf { it.isNotBlank() }?.let { text.append("$it\t", CharFormat.Plain) }
    }

    private fun contextual(pPr: XmlNode?, inList: Boolean) {
        val contextual = pPr?.child("w:contextualSpacing")?.on() ?: style.contextual
        // The page itself keeps the items of a list together.
        val key = if (contextual && !inList) style.name else null
        if (key != null && key == lastContextual) {
            (out.lastOrNull() as? Paragraph)?.let { out[out.lastIndex] = it.copy(format = it.format.copy(spaceAfter = 0f)) }
            format = format.copy(spaceBefore = 0f)
        }
        lastContextual = key
    }

    /** Ends the text gathered so far as a paragraph of its own and puts [block] behind it. */
    private fun breakWith(block: Block) {
        flushText()
        add(listOf(block))
        split = true
    }

    private fun flushText() {
        if (text.isEmpty) return
        emitParagraph()
    }

    private fun emitParagraph() {
        if (loneEquation && text.length == 1 && format.align == null) format = format.copy(align = Align.CENTER)
        if (before.isNotEmpty()) { out += before; before = ArrayList() }
        add(listOf(text.build(format.copy(list = list))))
        text.clear()
        // Only the first part is the item, starts a page, or stands off from what is above.
        if (list != null) list = null
        format = format.copy(pageBreakBefore = null)
        first = false
    }

    private fun finishParagraph() {
        joined = false
        if (!text.isEmpty) {
            emitParagraph()
        } else {
            val alone = before.isNotEmpty() || after.isNotEmpty()
            // Its bookmarks wait for the text: a picture that floats beside a paragraph is not their place.
            if (before.isNotEmpty()) { out += before; before = ArrayList() }
            val hidden = split || alone || spacer || inContents || fields.inContents
            if (!hidden) add(listOf(emptyParagraph()))
        }
        if (after.isNotEmpty()) { val boxes = after; after = ArrayList(); add(boxes) }
        text.clear()
    }

    /** A line of its own under or over nothing is how Word draws a divider. */
    private fun emptyParagraph(): Block {
        val border = format.border
        if (list == null && border != null && !border.start && !border.end && border.top != border.bottom && style.name == "Normal") {
            return DividerBlock(color = border.color, thickness = border.width)
        }
        return text.build(format.copy(list = list))
    }

    // Runs

    private fun inline(node: XmlNode, link: CharFormat) {
        when (node.name) {
            "w:r" -> run(node, link)
            "w:hyperlink" -> {
                val target = part.rel(node.attr("r:id"))?.target
                val anchor = node.attr("w:anchor")
                val address = when {
                    target != null -> DocxContext.safeLink(if (anchor.isNullOrEmpty()) target else "$target#$anchor")
                    !anchor.isNullOrEmpty() -> DocxContext.place(anchor)
                    else -> null
                }
                val inside = DocxContext.linkOnly(address ?: link.link)
                node.children.forEach { inline(it, inside) }
            }
            "w:fldSimple" -> {
                fields.begin(null)
                fields.code(node.attr("w:instr").orEmpty())
                meaning(fields.separate(), CharFormat.Plain)
                node.children.forEach { inline(it, link) }
                fields.end()
            }
            "w:sdt" -> {
                val box = node.path("w:sdtPr", "w14:checkbox")
                val content = node.child("w:sdtContent")
                val ticked = box?.child("w14:checked")?.attr("w14:val").let { it == "1" || it == "true" || it == "on" }
                if (box != null && first && text.isEmpty && !split) check(ticked)
                else if (isContents(node)) contents(node)
                else content?.children?.forEach { inline(it, link) }
            }
            "w:ins", "w:moveTo" -> { tracked(); node.children.forEach { inline(it, link) } }
            "w:del", "w:moveFrom" -> tracked()
            "w:smartTag", "w:customXml", "w:dir", "w:bdo" -> node.children.forEach { inline(it, link) }
            "mc:AlternateContent" -> alternate(node).forEach { inline(it, link) }
            "w:bookmarkStart" -> node.attr("w:name")?.let { name ->
                // Bookmarks between paragraphs belong to the block after them.
                bookmarks += name
            }
            "w:commentRangeStart" -> node.attr("w:id")?.let { openComments += it }
            "w:commentRangeEnd" -> openComments.remove(node.attr("w:id"))
            "m:oMathPara" -> {
                loneEquation = true
                node.each("m:oMath") { inline(it, link) }
            }
            "m:oMath" -> if (!fields.hidesText) {
                val latex = Omml.read(node)
                if (latex.isNotEmpty()) text.appendObject(marked(CharFormat(equation = latex)))
            }
            "w:p" -> node.children.forEach { inline(it, link) }
        }
    }

    /** The box at the start of the paragraph makes it an item of a checklist. */
    private fun check(ticked: Boolean) {
        val item = checklist?.list
        val indent = format.indentStart ?: 0f
        list = ListItem(ListKind.CHECK, item?.level ?: list?.level ?: ((indent / LIST_STEP).toInt() - 1).coerceIn(0, 8), item?.listId ?: list?.listId ?: "check", checked = ticked)
        // In other programs' files the indent makes room for the box; here the list does that.
        if (item == null) format = format.copy(indentStart = null, firstLine = null)
        text.clear()
        skipSpace = true
    }

    /** Set after a checkbox: the gap that follows it is not part of the text. */
    private var skipSpace = false

    private fun run(node: XmlNode, link: CharFormat) {
        val rPr = node.child("w:rPr")
        if (rPr?.child("w:vanish")?.on() == true && !fields.hidesText && node.children.none { it.name == "w:fldChar" || it.name == "w:instrText" }) {
            if (node.children.any { it.name == "w:t" && it.text.isNotBlank() }) context.notes.warn("Hidden text was left out.")
            return
        }
        val look = look(rPr)
        val children = node.children
        for (i in children.indices) {
            val child = children[i]
            when (child.name) {
                "w:t" -> write(child.text, look, link)
                "w:tab", "w:ptab" -> write("\t", look, link)
                "w:br" -> when (child.attr("w:type")) {
                    "page" -> if (!fields.hidesText) breakWith(PageBreakBlock())
                    "column" -> write("\n", look, link)
                    else -> write("\n", look, link)
                }
                "w:cr" -> write("\n", look, link)
                "w:noBreakHyphen" -> write("\u2011", look, link)
                "w:softHyphen" -> write("\u00AD", look, link)
                "w:sym" -> child.attr("w:char")?.toIntOrNull(16)?.let { write(SymbolFonts.unicode(child.attr("w:font"), it.toChar()).toString(), look, link) }
                "w:fldChar" -> fieldChar(child, look)
                "w:instrText" -> fields.code(child.text)
                "w:footnoteReference" -> noteMark("fn", child, look)
                "w:endnoteReference" -> noteMark("en", child, look)
                "w:commentReference" -> child.attr("w:id")?.let { id ->
                    // A comment on no stretch of text hangs on the character before it.
                    if (id in context.comments && id !in context.comments.placed && text.formatLast(CharFormat(comment = id))) context.comments.placed += id
                }
                "w:drawing", "w:pict", "w:object" -> if (!fields.hidesText) drawing(child)
                "mc:AlternateContent" -> alternate(child).forEach { if (it.name == "w:r") run(it, link) else if (!fields.hidesText) drawing(it) }
                "w:ruby" -> {
                    child.child("w:rubyBase")?.each("w:r") { run(it, link) }
                    val reading = child.child("w:rt")?.descendants()?.filter { it.name == "w:t" }?.joinToString("") { it.text }.orEmpty()
                    if (reading.isNotBlank()) write("($reading)", look, link)
                }
                "w:delText" -> tracked()
            }
        }
    }

    private fun look(rPr: XmlNode?): CharFormat {
        if (rPr == null) return under
        val named = context.styles.character(rPr.child("w:rStyle")?.attr("w:val"))
        var direct = context.formats.char(rPr)
        val paragraphChar = style.char
        if (direct.highlight == 0 && named.highlight == null && under.highlight == null && paragraphChar.highlight == null) direct = direct.copy(highlight = null)
        if (named.isPlain && under.isPlain) return direct
        // Bold in a character style takes away the bold of the paragraph style, as in Word.
        val crossed = named.copy(
            bold = if (named.bold == true && paragraphChar.bold == true) false else named.bold,
            italic = if (named.italic == true && paragraphChar.italic == true) false else named.italic,
        )
        return under.with(crossed).with(direct)
    }

    /** With the link and comment the text is in. */
    private fun marked(format: CharFormat, link: CharFormat = CharFormat.Plain): CharFormat {
        val address = fields.link ?: link.link
        val comment = openComments.lastOrNull { it in context.comments }
        if (comment != null) context.comments.placed += openComments.filter { it in context.comments }
        return if (address == null && comment == null) format else format.copy(link = address, comment = comment)
    }

    private fun write(run: String, look: CharFormat, link: CharFormat) {
        if (fields.hidesText || run.isEmpty()) return
        var shown = run
        if (skipSpace) {
            shown = run.trimStart(' ', '\t', '\u00A0', '\u2002', '\u2003')
            if (shown.isEmpty()) return
            skipSpace = false
        }
        // This character stands for an object in the document's text and must not come from outside.
        if (shown.indexOf(CharFormat.OBJECT) >= 0) shown = shown.replace(CharFormat.OBJECT.toString(), "")
        text.append(shown, marked(look, link))
    }

    private fun fieldChar(node: XmlNode, look: CharFormat) {
        when (node.attr("w:fldCharType")) {
            "begin" -> fields.begin(node.path("w:ffData", "w:checkBox")?.let { box -> (box.child("w:checked") ?: box.child("w:default"))?.on() == true })
            "separate" -> meaning(fields.separate(), look)
            "end" -> {
                val contents = fields.inContents
                val (late, ticked) = fields.end()
                meaning(late, look)
                if (ticked != null) write(if (ticked) "\u2611" else "\u2610", look, CharFormat.Plain)
                if (contents) inContents = true
            }
        }
    }

    private fun meaning(meaning: FieldMeaning?, look: CharFormat) {
        when (meaning) {
            is FieldMeaning.Live -> text.appendObject(marked(look.copy(field = meaning.field)))
            is FieldMeaning.Contents -> { inContents = true; breakWith(ContentsBlock(title = "", maxLevel = meaning.maxLevel)) }
            else -> Unit
        }
    }

    private fun noteMark(kind: String, node: XmlNode, look: CharFormat) {
        if (fields.hidesText) return
        val id = kind + (node.attr("w:id") ?: return)
        context.mentioned += id
        text.appendObject(marked(look.copy(footnote = id, script = if (look.script == Script.SUPER) null else look.script)))
    }

    // Everything that is not text

    private fun drawing(node: XmlNode) {
        for (found in drawings.read(node)) {
            when (found) {
                is Drawn.Picture -> if (found.floating) {
                    before += found.image
                } else {
                    val align = format.align ?: style.paragraph.align ?: context.styles.normal.paragraph.align ?: Align.START
                    breakWith(found.image.copy(align = if (align == Align.JUSTIFY) Align.START else align))
                }
                is Drawn.Text -> after += DocxStory(context, part).read(found.content)
                is Drawn.Rule -> breakWith(DividerBlock(color = found.color))
                is Drawn.Lettering -> after += Paragraph(text = found.text)
            }
        }
    }

    private fun alternate(node: XmlNode): List<XmlNode> {
        val choice = node.child("mc:Choice")
        val fallback = node.child("mc:Fallback")
        // The newer form is read when it is one we know; otherwise the picture made for older programs.
        val readable = choice != null && choice.descendants().any { it.name in KNOWN }
        return (if (readable || fallback == null) choice else fallback)?.children.orEmpty()
    }

    private fun isContents(sdt: XmlNode): Boolean = sdt.path("w:sdtPr", "w:docPartObj", "w:docPartGallery")?.attr("w:val") == "Table of Contents"

    private fun contents(sdt: XmlNode) {
        flushText()
        val content = sdt.child("w:sdtContent") ?: return
        val code = content.descendants().filter { it.name == "w:instrText" }.joinToString("") { it.text }
        val meaning = FieldMeaning.of(code.substringAfter("TOC", "").let { "TOC$it" }) as? FieldMeaning.Contents
        val heading = content.children.firstOrNull { it.name == "w:p" }?.takeIf { p ->
            p.descendants().none { it.name == "w:fldChar" || it.name == "w:hyperlink" }
        }
        val title = heading?.descendants()?.filter { it.name == "w:t" }?.joinToString("") { it.text }?.trim().orEmpty()
        add(listOf(ContentsBlock(title = title, maxLevel = meaning?.maxLevel ?: ContentsBlock().maxLevel)))
        split = true
    }

    /** A piece of HTML or text inside the file, which some web services write instead of Word's own XML. */
    private fun chunk(node: XmlNode) {
        val path = part.rel(node.attr("r:id"))?.takeIf { !it.external }?.target
        val bytes = path?.let { context.zip.bytes(it) }
        val html = bytes?.toString(Charsets.UTF_8)?.takeIf { it.contains("<html", ignoreCase = true) || it.contains("<p", ignoreCase = true) }
        if (html == null || path.endsWith(".mht", ignoreCase = true)) {
            context.notes.warn("A part made by another program was left out.")
            return
        }
        val read = HtmlDocument.read(html)
        read.media.forEach { (sha, media) -> context.notes.media.putIfAbsent(sha, media) }
        read.warnings.forEach(context.notes::warn)
        add(read.document.blocks)
    }

    private companion object {
        val KNOWN = setOf("pic:pic", "a:blipFill", "wps:txbx", "w:t", "wpg:wgp", "m:oMath")
    }
}

/** The properties of this layer that [over] says nothing about. */
private fun CharFormat.without(over: CharFormat) = CharFormat(
    bold.takeIf { over.bold == null }, italic.takeIf { over.italic == null }, underline.takeIf { over.underline == null },
    strike.takeIf { over.strike == null }, font.takeIf { over.font == null }, size.takeIf { over.size == null },
    color.takeIf { over.color == null }, highlight.takeIf { over.highlight == null }, script.takeIf { over.script == null },
    letterSpacing.takeIf { over.letterSpacing == null }, caps.takeIf { over.caps == null },
)

private fun ParagraphFormat.without(over: ParagraphFormat) = copy(
    align = align.takeIf { over.align == null }, spaceBefore = spaceBefore.takeIf { over.spaceBefore == null },
    spaceAfter = spaceAfter.takeIf { over.spaceAfter == null }, lineSpacing = lineSpacing.takeIf { over.lineSpacing == null },
    indentStart = indentStart.takeIf { over.indentStart == null }, indentEnd = indentEnd.takeIf { over.indentEnd == null },
    firstLine = firstLine.takeIf { over.firstLine == null }, shading = shading.takeIf { over.shading == null },
    border = border.takeIf { over.border == null }, keepWithNext = keepWithNext.takeIf { over.keepWithNext == null },
)
