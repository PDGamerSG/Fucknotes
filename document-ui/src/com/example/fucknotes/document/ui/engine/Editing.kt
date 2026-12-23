package com.example.fucknotes.document.ui.engine

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontFamily
import com.example.fucknotes.document.Align
import com.example.fucknotes.document.Block
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ContentsBlock
import com.example.fucknotes.document.DividerBlock
import com.example.fucknotes.document.DocumentCodec
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.PageBreakBlock
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.edit.Cases
import com.example.fucknotes.document.edit.CellRange
import com.example.fucknotes.document.edit.Container
import com.example.fucknotes.document.edit.DocPosition
import com.example.fucknotes.document.edit.DocSelection
import com.example.fucknotes.document.edit.EditKind
import com.example.fucknotes.document.edit.EditState
import com.example.fucknotes.document.edit.Finder
import com.example.fucknotes.document.edit.History
import com.example.fucknotes.document.edit.Match
import com.example.fucknotes.document.edit.PaintedFormat
import com.example.fucknotes.document.edit.Part
import com.example.fucknotes.document.edit.PasteStyle
import com.example.fucknotes.document.edit.TableGrid
import com.example.fucknotes.document.edit.addComment
import com.example.fucknotes.document.edit.align
import com.example.fucknotes.document.edit.applyStyle
import com.example.fucknotes.document.edit.autoformatted
import com.example.fucknotes.document.edit.autoformattedBeforeEnter
import com.example.fucknotes.document.edit.changeCase
import com.example.fucknotes.document.edit.clearColor
import com.example.fucknotes.document.edit.clearFormatting
import com.example.fucknotes.document.edit.commonChar
import com.example.fucknotes.document.edit.commonParagraph
import com.example.fucknotes.document.edit.contents
import com.example.fucknotes.document.edit.copySelection
import com.example.fucknotes.document.edit.dashesToRule
import com.example.fucknotes.document.edit.defineStyle
import com.example.fucknotes.document.edit.deleteBackward
import com.example.fucknotes.document.edit.deleteColumns
import com.example.fucknotes.document.edit.deleteForward
import com.example.fucknotes.document.edit.deleteRange
import com.example.fucknotes.document.edit.deleteRows
import com.example.fucknotes.document.edit.deleteSelection
import com.example.fucknotes.document.edit.deleteTable
import com.example.fucknotes.document.edit.evenColumns
import com.example.fucknotes.document.edit.firstPosition
import com.example.fucknotes.document.edit.fitTableToPage
import com.example.fucknotes.document.edit.footnoteNumbers
import com.example.fucknotes.document.edit.forEachParagraph
import com.example.fucknotes.document.edit.format
import com.example.fucknotes.document.edit.codeBlock
import com.example.fucknotes.document.edit.enterInCode
import com.example.fucknotes.document.edit.inCode
import com.example.fucknotes.document.edit.indentCode
import com.example.fucknotes.document.edit.leaveCodeBlock
import com.example.fucknotes.document.edit.selectCodeBlock
import com.example.fucknotes.document.edit.setCodeLanguage
import com.example.fucknotes.document.edit.toggleCodeBlock
import com.example.fucknotes.document.edit.formatAt
import com.example.fucknotes.document.edit.formatParagraph
import com.example.fucknotes.document.edit.indent
import com.example.fucknotes.document.edit.insertBlock
import com.example.fucknotes.document.edit.insertColumn
import com.example.fucknotes.document.edit.insertFootnote
import com.example.fucknotes.document.edit.insertImage
import com.example.fucknotes.document.edit.insertObject
import com.example.fucknotes.document.edit.insertRow
import com.example.fucknotes.document.edit.insertTable
import com.example.fucknotes.document.edit.insertText
import com.example.fucknotes.document.edit.length
import com.example.fucknotes.document.edit.linkRange
import com.example.fucknotes.document.edit.locate
import com.example.fucknotes.document.edit.matches
import com.example.fucknotes.document.edit.mergeCells
import com.example.fucknotes.document.edit.moved
import com.example.fucknotes.document.edit.ordered
import com.example.fucknotes.document.edit.paint
import com.example.fucknotes.document.edit.paste
import com.example.fucknotes.document.edit.pickUpFormat
import com.example.fucknotes.document.edit.replaceAll
import com.example.fucknotes.document.edit.resolveComment
import com.example.fucknotes.document.edit.selectAll
import com.example.fucknotes.document.edit.selectBlock
import com.example.fucknotes.document.edit.selected
import com.example.fucknotes.document.edit.selectedText
import com.example.fucknotes.document.edit.setBorder
import com.example.fucknotes.document.edit.setLink
import com.example.fucknotes.document.edit.setList
import com.example.fucknotes.document.edit.setShading
import com.example.fucknotes.document.edit.setTableBorders
import com.example.fucknotes.document.edit.shadeCells
import com.example.fucknotes.document.edit.sort
import com.example.fucknotes.document.edit.splitCell
import com.example.fucknotes.document.edit.splitParagraph
import com.example.fucknotes.document.edit.stepSize
import com.example.fucknotes.document.edit.toggleBold
import com.example.fucknotes.document.edit.toggleCheck
import com.example.fucknotes.document.edit.toggleHeaderRow
import com.example.fucknotes.document.edit.toggleItalic
import com.example.fucknotes.document.edit.toggleList
import com.example.fucknotes.document.edit.toggleStrike
import com.example.fucknotes.document.edit.toggleUnderline
import com.example.fucknotes.document.edit.updateImage
import com.example.fucknotes.document.edit.withFocus
import com.example.fucknotes.document.formats.HtmlDocument
import com.example.fucknotes.document.newBlockId
import com.example.fucknotes.document.plainText
import com.example.fucknotes.document.ui.ClipboardContent
import com.example.fucknotes.document.ui.DocumentCommand
import com.example.fucknotes.document.ui.DocumentController
import com.example.fucknotes.document.ui.DocumentHost
import com.example.fucknotes.document.ui.DocumentStats
import com.example.fucknotes.document.ui.FindState
import com.example.fucknotes.document.ui.OutlineItem
import com.example.fucknotes.document.ui.PageRequest
import com.example.fucknotes.document.ui.SelectionInfo
import com.example.fucknotes.document.ui.TableEdit
import com.example.fucknotes.document.ui.TablePosition
import com.example.fucknotes.document.ui.TextCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Words and letters of the body, kept up to date from the blocks an edit touched. */
internal class Tally {
    private var blocks: List<Block> = emptyList()
    var words = 0
        private set
    var characters = 0
        private set

    fun update(next: List<Block>) {
        if (next === blocks) return
        var same = 0
        while (same < next.size && same < blocks.size && next[same] === blocks[same]) same++
        var tail = 0
        while (tail < next.size - same && tail < blocks.size - same && next[next.size - 1 - tail] === blocks[blocks.size - 1 - tail]) tail++
        for (i in same until blocks.size - tail) count(blocks[i], -1)
        for (i in same until next.size - tail) count(next[i], 1)
        blocks = next
    }

    private fun count(block: Block, by: Int) {
        when (block) {
            is Paragraph -> { words += by * countWords(block.text); characters += by * block.text.count { it != CharFormat.OBJECT && it != '\n' } }
            is TableBlock -> for (row in block.rows) for (cell in row.cells) for (p in cell.blocks) count(p, by)
            else -> Unit
        }
    }
}

internal fun countWords(text: CharSequence): Int {
    var words = 0
    var inside = false
    for (c in text) {
        val part = !c.isWhitespace() && c != CharFormat.OBJECT
        if (part && !inside) words++
        inside = part
    }
    return words
}

/** Paste again in another way: what the small chip after a paste offers. */
internal class PasteOffer(val before: EditState, val source: RichDocument, val style: PasteStyle, val after: EditState)

/**
 * The open document. Every change goes through [commit], which keeps the history, lays the page out
 * again and tells the app; the toolbar, the keyboard and the mouse all end up there.
 */
@Stable
internal class Editing(initial: RichDocument, val host: DocumentHost, resolver: FontFamily.Resolver, override val readOnly: Boolean, private val scope: CoroutineScope,
                       private val onChange: (RichDocument) -> Unit) : DocumentController {
    private val history = History(EditState.open(initial))
    var state by mutableStateOf(history.now)
        private set
    override val document: RichDocument get() = state.document
    override var canUndo by mutableStateOf(false)
        private set
    override var canRedo by mutableStateOf(false)
        private set

    val typesetter = Typesetter(Shaper(resolver, host.fonts) { host.title })
    val painter = PagePainter(typesetter)
    private val engine = LayoutEngine(typesetter)
    /** What the page shows. It can be a moment behind [document] in a long one. */
    var layout by mutableStateOf<DocumentLayout?>(null)
        private set
    private var layingOut: Job? = null
    val geometry: Geometry? by derivedStateOf { layout?.let { Geometry(typesetter, painter, it) } }
    val view = Viewport()
    val pictures = Pictures(host, scope)

    private val tally = Tally()
    private var words by mutableIntStateOf(0)
    private var characters by mutableIntStateOf(0)

    /** The page whose header or footer is being written; any page shows the same. */
    var marginPage by mutableIntStateOf(0)
    /** The place Up and Down keep to through shorter lines, in points. */
    private var column: Float? = null
    /** Changes with everything the user does, so the caret starts its blink anew. */
    var beat by mutableIntStateOf(0)
        private set
    private var revealing = false
    var offer by mutableStateOf<PasteOffer?>(null)

    var painted by mutableStateOf<PaintedFormat?>(null)
        private set
    private var paintedFor = 0
    /** What Ctrl+Alt+C picked up. */
    private var copiedFormat: PaintedFormat? = null

    /** Fingers get handles and a floating bar, and no keyboard unasked; a mouse is the other way round. */
    var touch by mutableStateOf(false)

    override var request by mutableStateOf<PageRequest?>(null)
        private set
    override fun requestHandled() { request = null }
    /** Counts the times something wants the page to have the keyboard. */
    var focusWanted by mutableIntStateOf(0)
        private set

    init {
        tally.update(state.document.blocks)
        countUp()
        view.pages(1, state.document.setup)
    }

    /**
     * Begins the layout, once the composition that made this is over. The first text ever measured on
     * Android makes a piece of Compose state shared by all text; made on the layout's thread, it would
     * be unreadable to a composition under way, and the other way round.
     */
    fun open() {
        typesetter.shaper.warmUp()
        if (layingOut == null) startLayout()
    }

    // ---- what the toolbar reads --------------------------------------------

    val area: SelectionInfo.Area by derivedStateOf {
        when (state.document.locate(state.caret.block)?.container) {
            Container.Header -> SelectionInfo.Area.HEADER
            Container.Footer -> SelectionInfo.Area.FOOTER
            is Container.Footnote -> SelectionInfo.Area.FOOTNOTE
            else -> SelectionInfo.Area.BODY
        }
    }

    override val selection: SelectionInfo by derivedStateOf {
        val s = state
        val at = s.document.locate(s.caret.block)
        val cell = at?.container as? Container.Cell
        SelectionInfo(
            s.commonChar().let { if (it.link == null && s.selection.collapsed) it.copy(link = s.linkRange()?.let { r -> linkAt(r) }) else it },
            s.commonParagraph(), s.selection.collapsed, s.selectedText(),
            cell?.let { c ->
                val table = s.document.blocks[c.table] as TableBlock
                TableGrid(table).entry(c.row, c.cell).let { TablePosition(table, it.row, it.column) }
            },
            (at?.block as? ImageBlock)?.takeIf { !s.selection.collapsed && s.selection.anchor.block == it.id }, painted != null, area,
        )
    }
    private fun linkAt(range: DocSelection) = (state.document.locate(range.anchor.block)?.block as? Paragraph)?.formatAt(range.anchor.offset)?.link

    private val selectedWords: Int by derivedStateOf { if (state.selection.collapsed) 0 else countWords(state.selectedText()) }
    override val stats: DocumentStats get() = DocumentStats(words, characters, layout?.pages?.size ?: 1, view.current + 1, selectedWords)
    override val zoom: Float get() = view.zoom
    override fun setZoom(zoom: Float) = view.zoomTo(zoom)

    override val outline: List<OutlineItem> by derivedStateOf {
        val pages = layout
        state.document.headings().filter { it.text.isNotBlank() }.map { OutlineItem(it.block, it.level, it.text, (pages?.headingPages?.get(it.block) ?: 0).coerceAtLeast(0) + 1) }
    }

    /** Everything the selection covers, by block. */
    val covered: Pair<Map<String, Part>, CellRange?> by derivedStateOf {
        if (state.selection.collapsed) emptyMap<String, Part>() to null else state.document.selected(state.selection).let { if (it.cells != null) emptyMap<String, Part>() to it.cells else it.byBlock() to null }
    }
    val selectedImage: ImageBlock? get() = selection.image

    // ---- changing ----------------------------------------------------------

    fun commit(next: EditState, kind: EditKind = EditKind.OTHER, startsWord: Boolean = false) {
        if (readOnly && next.document !== state.document) return
        val changed = next.document !== state.document
        history.push(next, kind, System.currentTimeMillis(), startsWord)
        show(next, changed)
    }

    /** Only the selection moves. */
    fun select(next: EditState, keepColumn: Boolean = false, reveal: Boolean = true) {
        // The pages can be a moment behind the document, and a click on them then name a paragraph that is gone.
        if (document.locate(next.selection.anchor.block) == null || document.locate(next.caret.block) == null) return
        history.select(next)
        val kept = column
        show(next, changed = false, reveal)
        if (keepColumn) column = kept
    }

    fun select(selection: DocSelection, reveal: Boolean = true) {
        fun within(at: DocPosition) = at.copy(offset = at.offset.coerceAtMost(document.locate(at.block)?.block?.length ?: 0))
        select(EditState(state.document, DocSelection(within(selection.anchor), within(selection.focus))), reveal = reveal)
    }

    private fun show(next: EditState, changed: Boolean, reveal: Boolean = true) {
        state = next
        column = null
        beat++
        canUndo = history.canUndo
        canRedo = history.canRedo
        if (changed) {
            if (offer != null && next !== offer?.after) offer = null
            tally.update(next.document.blocks)
            countUp()
            startLayout()
            refind()
            onChange(next.document)
        } else if (offer != null && next !== offer?.after) offer = null
        if (reveal) revealCaret()
    }

    private fun countUp() { words = tally.words; characters = tally.characters }

    // ---- layout ------------------------------------------------------------

    /**
     * Lays out as much as fits in part of a frame, which is all of it for an ordinary edit. The rest
     * of a long document follows in the background; until then the old pages stay on the screen, unless
     * the new ones already reach as far as the window looks.
     */
    private fun startLayout() {
        layingOut?.cancel()
        val document = state.document
        val old = layout
        if (old == null) {
            // Loading fonts takes longer than a frame, so not even the first page is worth waiting for.
            layingOut = scope.launch { continueLayout(document, null) }
            return
        }
        val deadline = System.nanoTime() + SYNC_NANOS
        val first = engine.layOut(document, old, now = true) { System.nanoTime() > deadline }
        if (first.complete || first.pages.size > neededPages()) publish(first)
        if (!first.complete) layingOut = scope.launch { continueLayout(document, first) }
    }

    private fun neededPages(): Int = maxOf(view.visible.last, layout?.pageOfBlock(state.caret.block) ?: 0) + 1

    private suspend fun continueLayout(document: RichDocument, start: DocumentLayout?) {
        var made = start
        var slice = FIRST_SLICE
        while (made == null || !made.complete) {
            val from = made
            made = withContext(Dispatchers.Default) {
                val until = System.nanoTime() + slice
                engine.layOut(document, from) { System.nanoTime() > until }
            }
            if (state.document !== document) return
            if (layout == null || made.complete || made.pages.size > neededPages()) publish(made)
            slice = minOf(slice * 2, LAST_SLICE)
        }
    }

    private fun publish(made: DocumentLayout) {
        layout = made
        view.pages(made.pages.size, made.document.setup)
        if (revealing) revealCaret()
    }

    fun revealCaret() {
        val shown = geometry
        val selection = state.selection
        val box = shown?.caret(state.caret, marginPage)
        val at = if (box != null) box.page to box.rect else shown?.placedObject(state.caret.block)?.let { (page, item) -> page to shown.box(item) }
        // In a page that is still being made; it is looked for again as soon as there is more.
        revealing = at == null && layout?.complete != true
        if (at != null && (selection.collapsed || at.second.height < view.height / view.scale)) view.reveal(at.first, at.second)
    }

    override fun goTo(blockId: String) {
        val at = document.locate(blockId) ?: return
        val inner = at.block as? TableBlock
        select(if (inner != null) EditState(document, DocSelection(DocPosition(inner.rows.first().cells.first().blocks.first().id, 0)))
            else if (at.block is Paragraph) EditState(document, DocSelection(DocPosition(blockId, 0))) else state.selectBlock(at.block))
        val box = geometry?.caret(state.caret, marginPage) ?: return
        view.jump(box.page, box.top)
        if (!touch) focusPage()
    }

    override fun focusPage() { focusWanted++ }

    // ---- moving by lines ---------------------------------------------------

    fun moveVertically(down: Boolean, extend: Boolean, distance: Float? = null) {
        val shown = geometry ?: return
        val box = shown.caret(state.caret, marginPage)
        if (box == null) { select(state.moved(down, extend = extend)); return }
        val x = column ?: box.x
        val here = state.caret
        val inBody = area == SelectionInfo.Area.BODY
        var page = box.page
        var y = if (down) box.bottom else box.top
        var left = distance
        var target: DocPosition? = null
        val step = 3f
        // Feeling the way in small steps finds the next line in tables, beside pictures and on other pages alike.
        for (i in 0 until 4000) {
            y += if (down) step else -step
            if (inBody && (y > shown.layout.bodyBottom || y < shown.layout.bodyTop)) {
                if (page + (if (down) 1 else -1) !in shown.layout.pages.indices) break
                page += if (down) 1 else -1
                y = if (down) shown.layout.bodyTop else shown.layout.bodyBottom
            } else if (!inBody && (y < 0 || y > shown.layout.document.setup.height)) break
            if (left != null) { left -= step; if (left > 0) continue }
            val hit = shown.hit(page, x, y, area, reach = 0f)
            val position = when (hit) {
                is Target.Text -> hit.position
                is Target.Object -> DocPosition(hit.block.id, if (down) 1 else 0)
                else -> continue
            }
            if (position == here && target == null) continue
            val found = shown.caret(position, marginPage)
            if (found != null && left == null && found.page == box.page && (if (down) found.top <= box.top + 1f else found.bottom >= box.bottom - 1f)) continue
            target = position
            break
        }
        val to = target
        when {
            to == null -> select(EditState(document, if (extend) DocSelection(state.selection.anchor, edge(down)) else DocSelection(edge(down))), keepColumn = true)
            extend -> select(state.withFocus(to), keepColumn = true)
            document.locate(to.block)?.block is Paragraph -> select(EditState(document, DocSelection(to)), keepColumn = true)
            else -> select(state.selectBlock(document.locate(to.block)!!.block), keepColumn = true)
        }
        column = x
    }

    /** The start or end of the paragraph the caret is in, where there is no line further on. */
    private fun edge(end: Boolean): DocPosition = DocPosition(state.caret.block, if (end) document.locate(state.caret.block)?.block?.length ?: 0 else 0)

    fun moveToLineEdge(end: Boolean, extend: Boolean) {
        val piece = geometry?.pieces(state.caret.block, marginPage)?.firstOrNull()?.second ?: return
        val line = piece.layout.lineOf(state.caret.offset.coerceAtMost(piece.layout.text.length))
        val to = DocPosition(state.caret.block, if (end) piece.layout.visibleEnd(line) else piece.layout.lineStart(line))
        select(if (extend) state.withFocus(to) else EditState(document, DocSelection(to)))
    }

    fun moveToDocumentEdge(end: Boolean, extend: Boolean) {
        val block = document.blocks.let { if (end) it.last() else it.first() }
        val to = if (end) DocPosition(block.id, block.length) else document.firstPosition()
        select(if (extend) state.withFocus(to) else EditState(document, DocSelection(to)))
    }

    fun moveByParagraph(forward: Boolean, extend: Boolean) {
        val at = document.locate(state.caret.block) ?: return
        val offset = state.caret.offset
        val within = if (forward) null else DocPosition(at.block.id, 0).takeIf { offset > 0 }
        val next = document.contents(at.container).getOrNull(at.index + if (forward) 1 else -1)
        val to = within ?: when {
            next is Paragraph -> DocPosition(next.id, 0)
            next != null -> return select(EditState(document, DocSelection(DocPosition(at.block.id, if (forward) at.block.length else 0))).moved(forward, extend = extend).let { if (extend) state.withFocus(it.caret) else it })
            else -> DocPosition(at.block.id, if (forward) at.block.length else 0)
        }
        select(if (extend) state.withFocus(to) else EditState(document, DocSelection(to)))
    }

    // ---- typing ------------------------------------------------------------

    fun type(text: String) {
        if (readOnly || text.isEmpty()) return
        val before = (document.locate(state.caret.block)?.block as? Paragraph)?.text?.getOrNull(state.caret.offset - 1)
        commit(state.insertText(text), EditKind.TYPING, startsWord = !text[0].isWhitespace() && (before == null || before.isWhitespace()))
        state.autoformatted(text.last())?.let { commit(it) }
    }

    fun enter() {
        if (readOnly) return
        if (inCode) return commit(state.enterInCode())
        state.dashesToRule()?.let { commit(it); return }
        state.autoformattedBeforeEnter()?.let { commit(it) }
        commit(state.splitParagraph())
    }

    val inCode: Boolean by derivedStateOf { state.inCode() }

    /** Goes on writing below the block of code; false when the caret is in none. */
    fun leaveCode(): Boolean {
        if (readOnly || !inCode) return false
        val next = state.leaveCodeBlock()
        if (next.document === document) select(next) else commit(next)
        return true
    }

    fun erase(forward: Boolean, byWord: Boolean = false) {
        if (readOnly) return
        commit(if (forward) state.deleteForward(byWord) else state.deleteBackward(byWord), if (state.selection.collapsed && !byWord) EditKind.ERASING else EditKind.OTHER)
    }

    fun eraseToLineStart() {
        val piece = geometry?.pieces(state.caret.block, marginPage)?.firstOrNull()?.second
        if (!state.selection.collapsed || piece == null) return erase(forward = false)
        val start = piece.layout.lineStart(piece.layout.lineOf(state.caret.offset))
        if (start == state.caret.offset) erase(forward = false) else commit(state.deleteRange(DocPosition(state.caret.block, start), state.caret))
    }

    // ---- commands ----------------------------------------------------------

    override fun perform(command: DocumentCommand) {
        when (command) {
            // In code the block comes first; the same again takes the whole document.
            DocumentCommand.SelectAll -> return select(state.selectCodeBlock() ?: state.selectAll(), reveal = false)
            DocumentCommand.Copy -> return copy()
            is DocumentCommand.CopyCode -> return copyCode(command.line ?: state.caret.block)
            is DocumentCommand.Find -> return find(command)
            is DocumentCommand.FindNext -> return findNext(command.backwards)
            else -> if (readOnly) return
        }
        val s = state
        when (command) {
            DocumentCommand.Undo -> history.undo()?.let { step(it) }
            DocumentCommand.Redo -> history.redo()?.let { step(it) }
            DocumentCommand.Cut -> { copy(); if (!s.selection.collapsed) commit(s.deleteSelection()) }
            is DocumentCommand.Paste -> pasteClipboard(command.plain)
            is DocumentCommand.InsertText -> commit(s.insertText(command.text))
            DocumentCommand.Delete -> erase(forward = s.selection.collapsed)

            DocumentCommand.ToggleBold -> commit(s.toggleBold())
            DocumentCommand.ToggleItalic -> commit(s.toggleItalic())
            DocumentCommand.ToggleUnderline -> commit(s.toggleUnderline())
            DocumentCommand.ToggleStrike -> commit(s.toggleStrike())
            is DocumentCommand.Format -> commit(s.format(command.char))
            is DocumentCommand.ClearColor -> commit(s.clearColor(command.highlight))
            DocumentCommand.ClearFormatting -> commit(s.clearFormatting())
            is DocumentCommand.StepSize -> commit(s.stepSize(command.by))
            is DocumentCommand.ChangeCase -> commit(s.changeCase(when (command.to) {
                TextCase.SENTENCE -> Cases::sentence
                TextCase.LOWER -> Cases::lower
                TextCase.UPPER -> Cases::upper
                TextCase.TITLE -> Cases::title
                TextCase.TOGGLE -> Cases::toggle
            }))
            is DocumentCommand.PaintFormat -> {
                painted = if (painted != null) null else s.pickUpFormat()
                paintedFor = if (command.sticky) Int.MAX_VALUE else 1
            }

            is DocumentCommand.ApplyStyle -> commit(s.applyStyle(command.name))
            is DocumentCommand.DefineStyle -> commit(s.defineStyle(command.style))
            is DocumentCommand.SetAlign -> commit(s.align(command.align))
            is DocumentCommand.FormatParagraph -> commit(s.formatParagraph(command.format))
            is DocumentCommand.SetBorder -> commit(s.setBorder(command.border))
            is DocumentCommand.SetShading -> commit(s.setShading(command.color))
            is DocumentCommand.ToggleList -> commit(s.toggleList(command.kind, command.marker))
            is DocumentCommand.SetList -> commit(s.setList(command.item))
            is DocumentCommand.Indent -> commit(if (s.inCode()) s.indentCode(command.by) else s.indent(command.by))
            is DocumentCommand.SortParagraphs -> commit(s.sort(command.descending))

            is DocumentCommand.InsertTable -> commit(s.insertTable(command.rows, command.columns))
            is DocumentCommand.EditTable -> commit(editTable(s, command.edit))
            is DocumentCommand.ShadeCells -> commit(s.shadeCells(command.color))
            is DocumentCommand.InsertImage -> commit(s.insertImage(command.sha256, command.extension, command.pixelWidth, command.pixelHeight))
            is DocumentCommand.UpdateImage -> commit(s.updateImage(command.image))
            is DocumentCommand.SetLink -> commit(s.setLink(command.address, command.text))
            is DocumentCommand.InsertEquation -> commit(s.insertObject(CharFormat(equation = command.latex)))
            is DocumentCommand.InsertFootnote -> commit(s.insertFootnote(command.text))
            is DocumentCommand.AddComment -> commit(s.addComment(command.text, host.author, System.currentTimeMillis()))
            is DocumentCommand.ResolveComment -> commit(s.resolveComment(command.id, command.delete))
            DocumentCommand.InsertPageBreak -> commit(s.insertBlock(PageBreakBlock()))
            DocumentCommand.InsertDivider -> commit(s.insertBlock(DividerBlock()))
            DocumentCommand.ToggleCode -> commit(s.toggleCodeBlock())
            is DocumentCommand.SetCodeLanguage -> commit(s.setCodeLanguage(command.language, command.line ?: s.caret.block))
            DocumentCommand.InsertContents -> commit(s.insertBlock(ContentsBlock()))
            DocumentCommand.InsertDate -> commit(s.insertText(java.text.DateFormat.getDateInstance(java.text.DateFormat.LONG).format(java.util.Date())))
            is DocumentCommand.SetPage -> commit(s.copy(document = s.document.copy(setup = command.setup)))
            is DocumentCommand.SetHeaderFooter -> setMargins(command)
            is DocumentCommand.EditArea -> editArea(command.area)
            is DocumentCommand.Replace -> replace(command)
        }
    }

    private fun step(to: EditState) {
        // The selection of an old version may be in the header while that is not shown; it is still the truth.
        show(to, changed = true)
    }

    private fun editTable(s: EditState, edit: TableEdit): EditState = when (edit) {
        TableEdit.ROW_ABOVE -> s.insertRow(below = false)
        TableEdit.ROW_BELOW -> s.insertRow(below = true)
        TableEdit.COLUMN_BEFORE -> s.insertColumn(after = false)
        TableEdit.COLUMN_AFTER -> s.insertColumn(after = true)
        TableEdit.DELETE_ROW -> s.deleteRows()
        TableEdit.DELETE_COLUMN -> s.deleteColumns()
        TableEdit.DELETE_TABLE -> s.deleteTable()
        TableEdit.MERGE_CELLS -> s.mergeCells()
        TableEdit.SPLIT_CELL -> s.splitCell()
        TableEdit.TOGGLE_HEADER_ROW -> s.toggleHeaderRow()
        TableEdit.EVEN_COLUMNS -> s.evenColumns()
        TableEdit.BORDERS_ON -> s.setTableBorders(true)
        TableEdit.BORDERS_OFF -> s.setTableBorders(false)
        TableEdit.FIT_PAGE -> s.fitTableToPage()
    }

    private fun setMargins(command: DocumentCommand.SetHeaderFooter) {
        val s = state
        // Taken from a template or another place, the lines may bring ids that are already in use.
        fun own(lines: List<Paragraph>) = lines.map { if (s.document.locate(it.id)?.container.let { at -> at == null || at == Container.Header || at == Container.Footer }) it else it.copy(id = newBlockId()) }
        val document = s.document.copy(header = command.header?.let(::own) ?: s.document.header, footer = command.footer?.let(::own) ?: s.document.footer)
        val keeps = document.locate(s.selection.anchor.block) != null && document.locate(s.caret.block)?.let { s.caret.offset <= it.block.length } == true
        commit(EditState(document, if (keeps) s.selection else DocSelection(document.firstPosition())))
    }

    /** Goes to write in the header, the footer or back in the body. An empty header gets its first line. */
    fun editArea(to: SelectionInfo.Area, page: Int = view.current) {
        marginPage = page
        when (to) {
            SelectionInfo.Area.HEADER, SelectionInfo.Area.FOOTER -> {
                val header = to == SelectionInfo.Area.HEADER
                val lines = if (header) document.header else document.footer
                if (lines.isNotEmpty()) return select(DocSelection(DocPosition(lines.first().id, 0)))
                if (readOnly) return
                val line = Paragraph(format = ParagraphFormat("No Spacing", align = if (header) null else Align.CENTER))
                commit(EditState(if (header) document.copy(header = listOf(line)) else document.copy(footer = listOf(line)), DocSelection(DocPosition(line.id, 0))))
            }
            SelectionInfo.Area.FOOTNOTE -> document.footnotes[document.footnoteNumbers().keys.firstOrNull()]?.let { select(DocSelection(DocPosition(it.first().id, 0))) }
            SelectionInfo.Area.BODY -> if (area != SelectionInfo.Area.BODY) {
                val shown = layout?.pages?.getOrNull(page)?.items?.firstOrNull()?.block
                select(DocSelection(if (shown is Paragraph && document.locate(shown.id) != null) DocPosition(shown.id, 0) else document.firstPosition()), reveal = false)
            }
        }
    }

    fun check(block: String) = commit(state.toggleCheck(block))

    /** A click or a finished drag while the painter is loaded paints what it selected. */
    fun paintSelection() {
        val format = painted ?: return
        commit(state.paint(format))
        if (--paintedFor <= 0) painted = null
    }
    fun stopPainting() { painted = null }
    fun copyFormat() { copiedFormat = state.pickUpFormat() }
    fun pasteFormat() { copiedFormat?.let { commit(state.paint(it)) } }

    fun ask(what: PageRequest) { request = what }
    fun askForLink() = ask(PageRequest.Link(selection.char.link, state.linkRange()?.let { state.copy(selection = it).selectedText() }?.takeIf { state.selection.collapsed } ?: selection.text))

    /** Follows a link: a place in this document, or out through the app. */
    fun follow(address: String) { if (address.startsWith("#")) goTo(address.drop(1)) else host.openLink(address) }

    // ---- clipboard ---------------------------------------------------------

    private fun copy() {
        val fragment = state.copySelection() ?: return
        val content = ClipboardContent(state.selectedText(), HtmlDocument.write(fragment), DocumentCodec.encode(fragment))
        scope.launch { host.writeClipboard(content) }
    }

    private fun copyCode(line: String) {
        val text = document.codeBlock(line)?.text ?: return
        scope.launch { host.writeClipboard(ClipboardContent(text)) }
    }

    private fun pasteClipboard(plain: Boolean) {
        scope.launch {
            val content = host.readClipboard() ?: return@launch
            // Code is letters and nothing else, whatever they looked like where they come from.
            if (plain || inCode && content.text.isNotEmpty()) { if (content.text.isNotEmpty()) commit(state.insertText(content.text)); return@launch }
            val own = content.document?.let { runCatching { DocumentCodec.decode(it) }.getOrNull() }
            val html = if (own == null) content.html?.let { imported(it) } else null
            val source = own ?: html?.takeIf { it.plainText().isNotBlank() || it.blocks.any { b -> b !is Paragraph } }
            val image = content.image
            when {
                source != null -> pasteAs(state, source, if (own != null) PasteStyle.SOURCE else PasteStyle.MERGE)
                image != null -> perform(image)
                content.text.isNotEmpty() -> {
                    val address = content.text.trim()
                    // An address over selected words links them, as everywhere.
                    if (!state.selection.collapsed && Regex("https?://\\S+").matches(address)) commit(state.setLink(address, null)) else commit(state.insertText(content.text))
                }
            }
        }
    }

    /** Web content as a document. Its pictures come along as far as the app can keep them. */
    private suspend fun imported(html: String): RichDocument {
        val page = withContext(Dispatchers.Default) { HtmlDocument.read(html) }
        val kept = page.media.filterTo(HashMap()) { (sha, picture) -> host.storeImage(sha, picture.extension, picture.bytes) }
        return page.document.copy(blocks = page.document.blocks.filter { it !is ImageBlock || it.sha256 in kept })
    }

    private fun pasteAs(before: EditState, source: RichDocument, style: PasteStyle) {
        val after = before.paste(source, style)
        commit(after)
        if (after.document !== before.document) offer = PasteOffer(before, source, style, state)
    }

    /** The chip after a paste: the same again in another way, as the one step it is. */
    fun pasteInstead(style: PasteStyle) {
        val made = offer ?: return
        if (made.style == style || state !== made.after) return
        history.undo()
        pasteAs(made.before, made.source, style)
    }

    // ---- find --------------------------------------------------------------

    private val finder = Finder()
    override var find by mutableStateOf(FindState())
        private set
    var matches by mutableStateOf<List<Match>>(emptyList())
        private set
    val matchesByBlock: Map<String, List<Match>> by derivedStateOf { matches.groupBy { it.block } }
    val currentMatch: Match? get() = matches.getOrNull(find.current)

    private fun find(command: DocumentCommand.Find) {
        matches = finder.find(document, command.query, command.matchCase, command.wholeWord)
        // On from the caret, so that a longer query stays where the shorter one was.
        val (start, _) = document.ordered(state.selection)
        val from = positionIndex(start)
        val current = matches.indexOfFirst { from == null || !isBefore(it, from, start.offset) }.let { if (it < 0 && matches.isNotEmpty()) 0 else it }
        find = FindState(command.query, command.matchCase, command.wholeWord, matches.size, current)
        currentMatch?.let { select(it.selection) }
    }

    private fun positionIndex(position: DocPosition): Int? = order()[position.block]
    private fun isBefore(match: Match, index: Int, offset: Int): Boolean = (order()[match.block] ?: 0).let { it < index || it == index && match.start < offset }
    private var orderOf: RichDocument? = null
    private var orders: Map<String, Int> = emptyMap()
    private fun order(): Map<String, Int> {
        if (orderOf !== document) {
            val next = HashMap<String, Int>()
            document.forEachParagraph { _, _, p -> next[p.id] = next.size }
            orders = next
            orderOf = document
        }
        return orders
    }

    private fun refind() {
        if (find.query.isEmpty()) return
        val before = currentMatch
        matches = finder.find(document, find.query, find.matchCase, find.wholeWord)
        val current = before?.let { matches.indexOf(it) }?.takeIf { it >= 0 } ?: find.current.coerceAtMost(matches.size - 1)
        find = find.copy(matches = matches.size, current = current)
    }

    private fun findNext(backwards: Boolean) {
        if (matches.isEmpty()) return
        val next = (find.current + if (backwards) -1 else 1).mod(matches.size)
        find = find.copy(current = next)
        select(matches[next].selection)
    }

    private fun replace(command: DocumentCommand.Replace) {
        if (command.all) { commit(state.replaceAll(matches, command.with)); return }
        val match = currentMatch ?: return
        val done = EditState(document, match.selection).replaceAll(listOf(match), command.with)
        val end = DocPosition(match.block, match.start + command.with.length)
        commit(EditState(done.document, DocSelection(end)))
        val from = positionIndex(end) ?: return
        val next = matches.indexOfFirst { !isBefore(it, from, end.offset) }.let { if (it < 0) 0 else it }
        find = find.copy(current = if (matches.isEmpty()) -1 else next)
        currentMatch?.let { select(it.selection) }
    }

    private companion object {
        const val SYNC_NANOS = 12_000_000L
        const val FIRST_SLICE = 4_000_000L
        const val LAST_SLICE = 120_000_000L
    }
}
