package com.example.fucknotes.desktop.document.toolbar

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.ImageBitmap
import com.example.fucknotes.document.Align
import com.example.fucknotes.document.Block
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.Comment
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.ListItem
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.Span
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.TableCell
import com.example.fucknotes.document.TableRow
import com.example.fucknotes.document.Underline
import com.example.fucknotes.document.baseChar
import com.example.fucknotes.document.plainText
import com.example.fucknotes.document.resolved
import com.example.fucknotes.document.ui.ClipboardContent
import com.example.fucknotes.document.ui.DocumentCommand
import com.example.fucknotes.document.ui.PageRequest
import com.example.fucknotes.document.ui.DocumentController
import com.example.fucknotes.document.ui.DocumentHost
import com.example.fucknotes.document.ui.DocumentStats
import com.example.fucknotes.document.ui.FindState
import com.example.fucknotes.document.ui.OutlineItem
import com.example.fucknotes.document.ui.SelectionInfo
import com.example.fucknotes.document.ui.TableEdit
import com.example.fucknotes.document.ui.TablePosition

/**
 * A document that formats one selected stretch of one paragraph, one picture or one table cell.
 * It holds just enough of a model for the toolbar to be driven and to show what it did.
 */
internal class FakeController(start: RichDocument, override val readOnly: Boolean = false) : DocumentController {
    override var document by mutableStateOf(start)
        private set
    private var block by mutableStateOf(start.blocks.first().id)
    private var from by mutableIntStateOf(0)
    private var to by mutableIntStateOf(0)
    private var painting by mutableStateOf(false)
    private var area by mutableStateOf(SelectionInfo.Area.BODY)
    private val past = ArrayDeque<RichDocument>()
    private val future = ArrayDeque<RichDocument>()
    private var steps by mutableIntStateOf(0)

    val log = mutableListOf<DocumentCommand>()
    var focused = 0
        private set
    var went: String? = null
        private set

    fun select(id: String, from: Int = 0, to: Int = from) { block = id; this.from = from; this.to = to }

    private val paragraph get() = document.blocks.firstOrNull { it.id == block } as? Paragraph

    override val selection: SelectionInfo
        get() = when (val at = document.blocks.firstOrNull { it.id == block }) {
            is ImageBlock -> SelectionInfo(image = at, collapsed = false)
            is TableBlock -> SelectionInfo(document.baseChar(at.rows[0].cells[0].blocks[0]), document.resolved(at.rows[0].cells[0].blocks[0]), table = TablePosition(at, 0, 0))
            is Paragraph -> SelectionInfo(
                at.spans.filter { it.start <= from && it.end >= to.coerceAtLeast(from + 1) }.fold(document.baseChar(at)) { all, span -> all.with(span.format) },
                document.resolved(at), from == to, at.text.substring(from, to), painting = painting, area = area)
            else -> SelectionInfo()
        }
    override val canUndo get() = steps >= 0 && past.isNotEmpty()
    override val canRedo get() = steps >= 0 && future.isNotEmpty()
    override val stats get() = DocumentStats(1284, 7410, 6, 2, if (from == to) 0 else selection.text.split(' ').size)
    private var scale by mutableStateOf(1f)
    override val zoom get() = scale
    override var find by mutableStateOf(FindState())
        private set
    override val outline
        get() = document.blocks.filterIsInstance<Paragraph>().mapIndexedNotNull { index, p ->
            document.style(p.format.style).outline.takeIf { it > 0 }?.let { OutlineItem(p.id, it, p.text, 1 + index / 5) }
        }

    override fun perform(command: DocumentCommand) {
        log += command
        when (command) {
            DocumentCommand.Undo -> past.removeLastOrNull()?.let { future.addLast(document); document = it; steps++ }
            DocumentCommand.Redo -> future.removeLastOrNull()?.let { past.addLast(document); document = it; steps++ }
            DocumentCommand.ToggleBold -> format(CharFormat(bold = selection.char.bold != true))
            DocumentCommand.ToggleItalic -> format(CharFormat(italic = selection.char.italic != true))
            DocumentCommand.ToggleUnderline -> format(CharFormat(underline = if (selection.char.underline.let { it == null || it == Underline.NONE }) Underline.SINGLE else Underline.NONE))
            DocumentCommand.ToggleStrike -> format(CharFormat(strike = selection.char.strike != true))
            is DocumentCommand.Format -> format(command.char)
            is DocumentCommand.StepSize -> format(CharFormat(size = (selection.char.size ?: 11f) + command.by))
            is DocumentCommand.ClearColor -> paragraph?.let { p ->
                change(p.copy(spans = p.spans.map { it.copy(format = if (command.highlight) it.format.copy(highlight = null) else it.format.copy(color = null)) }.filter { !it.format.isPlain }))
            }
            DocumentCommand.ClearFormatting -> paragraph?.let { change(it.copy(spans = emptyList())) }
            is DocumentCommand.PaintFormat -> painting = !painting
            is DocumentCommand.ApplyStyle -> paragraph?.let { change(it.copy(format = it.format.copy(style = command.name))) }
            is DocumentCommand.DefineStyle -> edit(document.copy(styles = document.styles + (command.style.name to command.style)))
            is DocumentCommand.SetAlign -> paragraph?.let { change(it.copy(format = it.format.copy(align = command.align))) }
            is DocumentCommand.FormatParagraph -> paragraph?.let { change(it.copy(format = it.format.with(command.format.copy(style = it.format.style)))) }
            is DocumentCommand.SetBorder -> paragraph?.let { change(it.copy(format = it.format.copy(border = command.border))) }
            is DocumentCommand.SetShading -> paragraph?.let { change(it.copy(format = it.format.copy(shading = command.color))) }
            is DocumentCommand.ToggleList -> paragraph?.let { p ->
                val now = p.format.list
                val same = now?.kind == command.kind && (command.marker == null || command.marker == now.marker)
                change(p.copy(format = p.format.copy(list = if (same) null else ListItem(command.kind, marker = command.marker))))
            }
            is DocumentCommand.SetList -> paragraph?.let { change(it.copy(format = it.format.copy(list = command.item))) }
            is DocumentCommand.InsertTable -> insert(TableBlock(columns = List(command.columns) { 451f / command.columns }, rows = List(command.rows) { TableRow(List(command.columns) { TableCell() }) }))
            is DocumentCommand.EditTable -> (document.blocks.firstOrNull { it.id == block } as? TableBlock)?.let { table ->
                when (command.edit) {
                    TableEdit.ROW_BELOW -> change(table.copy(rows = table.rows + TableRow(table.columns.map { TableCell() })))
                    TableEdit.TOGGLE_HEADER_ROW -> change(table.copy(rows = listOf(table.rows[0].copy(header = !table.rows[0].header)) + table.rows.drop(1)))
                    TableEdit.BORDERS_OFF -> change(table.copy(borderWidth = 0f))
                    TableEdit.BORDERS_ON -> change(table.copy(borderWidth = 0.5f))
                    else -> Unit
                }
            }
            is DocumentCommand.ShadeCells -> (document.blocks.firstOrNull { it.id == block } as? TableBlock)?.let { table ->
                val row = table.rows[0]
                change(table.copy(rows = listOf(row.copy(cells = listOf(row.cells[0].copy(shading = command.color)) + row.cells.drop(1))) + table.rows.drop(1)))
            }
            is DocumentCommand.UpdateImage -> change(command.image)
            is DocumentCommand.SetLink -> format(CharFormat(link = command.address))
            is DocumentCommand.AddComment -> {
                val id = "c${document.comments.size + 1}"
                edit(document.copy(comments = document.comments + (id to Comment("Alex", command.text, 1_797_790_000_000))))
                format(CharFormat(comment = id))
            }
            is DocumentCommand.ResolveComment -> edit(document.copy(comments = if (command.delete) document.comments - command.id
                else document.comments + (command.id to document.comments.getValue(command.id).copy(resolved = true))))
            is DocumentCommand.SetPage -> edit(document.copy(setup = command.setup))
            is DocumentCommand.SetHeaderFooter -> edit(document.copy(header = command.header ?: document.header, footer = command.footer ?: document.footer))
            is DocumentCommand.EditArea -> area = command.area
            is DocumentCommand.Find -> {
                val found = if (command.query.isEmpty()) 0 else document.plainText().split(command.query, ignoreCase = !command.matchCase).size - 1
                find = FindState(command.query, command.matchCase, command.wholeWord, found, if (found > 0) 0 else -1)
            }
            is DocumentCommand.FindNext -> if (find.matches > 0) find = find.copy(current = (find.current + (if (command.backwards) -1 else 1)).mod(find.matches))
            else -> Unit
        }
    }

    private fun edit(next: RichDocument) { past.addLast(document); future.clear(); document = next; steps++ }
    private fun change(next: Block) = edit(document.copy(blocks = document.blocks.map { if (it.id == next.id) next else it }))
    private fun insert(new: Block) {
        val at = document.blocks.indexOfFirst { it.id == block }
        edit(document.copy(blocks = document.blocks.take(at + 1) + new + document.blocks.drop(at + 1)))
        select(new.id)
    }
    private fun format(char: CharFormat) {
        val p = paragraph ?: return
        if (from < to) change(p.copy(spans = p.spans + Span(from, to, char)))
    }

    override fun goTo(blockId: String) { went = blockId }
    override fun setZoom(zoom: Float) { scale = zoom }
    val page = FocusRequester()
    override fun focusPage() { focused++; runCatching { page.requestFocus() } }

    override var request by mutableStateOf<PageRequest?>(null)
    override fun requestHandled() { request = null }
}

internal class FakeHost(override val isMac: Boolean = true, camera: Boolean = false) : DocumentHost {
    val opened = mutableListOf<String>()
    private val photo = DocumentCommand.InsertImage("ab", "jpg", 400, 300)
    override suspend fun loadImage(sha256: String, extension: String, maxPixels: Int): ImageBitmap? = null
    override fun pickImages(onPicked: (DocumentCommand.InsertImage) -> Unit) = onPicked(photo)
    override val takePhoto: ((onTaken: (DocumentCommand.InsertImage) -> Unit) -> Unit)? = if (camera) ({ it(photo) }) else null
    override fun openLink(address: String) { opened += address }
    override suspend fun readClipboard(): ClipboardContent? = null
    override suspend fun writeClipboard(content: ClipboardContent) = Unit
    override val fonts = testFonts
    override val title = "Tide study"
    override val author = "Alex"
}

internal const val INTRO = "intro"
internal const val PHOTO = "photo"
internal const val READINGS = "readings"

internal fun sampleDocument(): RichDocument {
    fun line(id: String, text: String, style: String = "Normal", vararg spans: Span) =
        Paragraph(id, text, spans.toList(), com.example.fucknotes.document.ParagraphFormat(style))
    fun row(vararg texts: String, header: Boolean = false) = TableRow(texts.map { TableCell(blocks = listOf(Paragraph(text = it))) }, header = header)
    return RichDocument(comments = mapOf("c0" to Comment("Mira", "Check this against the harbour tide table before we send it.", 1_797_700_000_000)), blocks = listOf(
        line("title", "Tide study, west shore", "Title"),
        line("sub", "Spring readings and what they mean for the jetty", "Subtitle"),
        line("h1", "What we measured", "Heading 1"),
        line(INTRO, "Water levels were read at the painted gauge every ten minutes, from both banks, over four mornings.", "Normal",
            Span(13, 28, CharFormat(comment = "c0", highlight = 0xFFFFF176.toInt()))),
        line("h2", "Equipment", "Heading 2"),
        line("p2", "A steel tape, two cameras and the harbour chart. The gauge was checked against the tape each day.", "Normal"),
        TableBlock(READINGS, listOf(150f, 150f, 150f), listOf(row("Morning", "High water", "Low water", header = true), row("Monday", "4.12 m", "0.86 m"), row("Tuesday", "4.31 m", "0.79 m"))),
        line("h1b", "Results", "Heading 1"),
        line("quote", "The jetty stands dry for five hours, not three.", "Quote"),
        ImageBlock(PHOTO, "aa", "jpg", 240f, 150f, align = Align.CENTER, caption = "The gauge at low water"),
        line("h2b", "What to change", "Heading 2"),
    ))
}
