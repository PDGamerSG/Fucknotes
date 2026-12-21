package com.example.fucknotes.document.ui.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.fucknotes.document.Block
import com.example.fucknotes.document.Comment
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.ui.DocumentCommand
import com.example.fucknotes.document.ui.toolbar.EditorWidth
import com.example.fucknotes.document.ui.toolbar.Glyphs
import com.example.fucknotes.document.ui.toolbar.IconButton
import com.example.fucknotes.document.ui.toolbar.Label
import com.example.fucknotes.document.ui.toolbar.LocalEditorUi
import com.example.fucknotes.document.ui.toolbar.LocalSkin
import com.example.fucknotes.document.ui.toolbar.Skin
import com.example.fucknotes.document.ui.toolbar.TextButton
import com.example.fucknotes.document.ui.toolbar.pressable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
private fun PanelTitle(title: String, detail: String, onClose: () -> Unit) {
    val skin = LocalSkin.current
    Row(Modifier.fillMaxWidth().height(if (skin.touch) 52.dp else 40.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(title, style = skin.strong)
        Label(detail, Modifier.weight(1f).padding(start = 8.dp), skin.small, skin.muted)
        IconButton(Glyphs.close, "Close $title", onClose)
    }
}

@Composable
private fun Empty(title: String, hint: String) {
    val skin = LocalSkin.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Label(title, style = skin.strong)
        Label(hint, style = skin.small, color = skin.muted, maxLines = 4)
    }
}

/** The headings, as a way through a long document. */
@Composable
internal fun OutlinePanel(modifier: Modifier = Modifier) {
    val ui = LocalEditorUi.current
    val skin = LocalSkin.current
    val headings = ui.controller.outline
    val page = ui.controller.stats.currentPage
    // The heading the reader is under: the last one that starts on this page or before it.
    val here = headings.lastOrNull { it.page <= page }
    Column(modifier.fillMaxHeight().background(skin.bar)) {
        PanelTitle("Outline", if (headings.isEmpty()) "" else "${headings.size}") { ui.outline = false; ui.controller.focusPage() }
        if (headings.isEmpty()) return@Column Empty("No headings yet", "Give a line the style Heading 1, 2 or 3 and it is listed here.")
        val top = headings.minOf { it.level }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 12.dp)) {
            items(headings, key = { it.blockId }) { heading ->
                val depth = (heading.level - top).coerceIn(0, 5)
                Row(Modifier.fillMaxWidth().heightIn(min = if (skin.touch) 44.dp else 28.dp).pressable(null, heading == here, tip = null) {
                    ui.controller.goTo(heading.blockId)
                    if (ui.width != EditorWidth.WIDE) ui.outline = false
                    ui.controller.focusPage()
                }.padding(start = 8.dp + 14.dp * depth, end = 8.dp, top = 3.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label(heading.text.ifBlank { "Untitled heading" }, Modifier.weight(1f), if (depth == 0) skin.label.copy(fontWeight = FontWeight.Medium) else skin.label,
                        if (heading == here) skin.accent else if (depth == 0) skin.text else skin.muted, maxLines = 2)
                    Label("${heading.page}", Modifier.padding(start = 8.dp), skin.small, skin.muted)
                }
            }
        }
    }
}

/** A comment with the words it hangs on. */
internal class PlacedComment(val id: String, val comment: Comment, val blockId: String?, val words: String)

/** Comments in reading order. One whose words were deleted has no place left and comes last. */
internal fun RichDocument.placedComments(): List<PlacedComment> {
    if (comments.isEmpty()) return emptyList()
    val words = LinkedHashMap<String, StringBuilder>()
    val blocks = HashMap<String, String>()
    fun visit(block: Block, goTo: String) {
        when (block) {
            is Paragraph -> for (span in block.spans) {
                val id = span.format.comment ?: continue
                blocks.getOrPut(id) { goTo }
                words.getOrPut(id) { StringBuilder() }.append(block.text, span.start.coerceIn(0, block.text.length), span.end.coerceIn(0, block.text.length))
            }
            is TableBlock -> for (row in block.rows) for (cell in row.cells) for (paragraph in cell.blocks) visit(paragraph, paragraph.id)
            else -> Unit
        }
    }
    for (block in blocks()) visit(block, block.id)
    val placed = words.mapNotNull { (id, text) -> comments[id]?.let { PlacedComment(id, it, blocks[id], text.toString()) } }
    return placed + comments.filterKeys { it !in words }.map { (id, comment) -> PlacedComment(id, comment, null, "") }
}

private fun RichDocument.blocks() = header + blocks + footer + footnotes.values.flatten()

@Composable
internal fun CommentsPanel(modifier: Modifier = Modifier) {
    val ui = LocalEditorUi.current
    val skin = LocalSkin.current
    val document = ui.controller.document
    val all = remember(document) { document.placedComments() }
    var showResolved by remember { mutableStateOf(false) }
    val open = all.filter { !it.comment.resolved }
    val resolved = all.size - open.size
    Column(modifier.fillMaxHeight().background(skin.bar)) {
        PanelTitle("Comments", if (open.isEmpty()) "" else "${open.size} open") { ui.comments = false; ui.controller.focusPage() }
        if (open.isEmpty()) Empty(if (resolved == 0) "No comments yet" else "Everything is resolved",
            if (ui.controller.readOnly) "Comments made in the document are listed here." else "Select some words and choose Comment to leave a note beside them.")
        LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(if (showResolved) open + all.filter { it.comment.resolved } else open, key = { it.id }) { CommentCard(it) }
        }
        if (resolved > 0) Box(Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
            TextButton(if (showResolved) "Hide resolved" else "Show $resolved resolved", { showResolved = !showResolved })
        }
    }
}

@Composable
private fun CommentCard(placed: PlacedComment) {
    val ui = LocalEditorUi.current
    val skin = LocalSkin.current
    val comment = placed.comment
    Column(Modifier.fillMaxWidth().pressable(null, background = skin.field, shape = Skin.panel) {
        placed.blockId?.let { ui.controller.goTo(it) }
        if (ui.width != EditorWidth.WIDE) ui.comments = false
    }.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Label(comment.author.ifBlank { "You" }, style = skin.strong)
                if (comment.createdAt > 0) Label(written(comment.createdAt), style = skin.small, color = skin.muted)
            }
            if (!ui.controller.readOnly) {
                if (!comment.resolved) IconButton(Glyphs.check, "Resolve", { ui.run(DocumentCommand.ResolveComment(placed.id)) }, tint = skin.muted)
                IconButton(Glyphs.trash, "Delete comment", { ui.run(DocumentCommand.ResolveComment(placed.id, delete = true)) }, tint = skin.muted)
            }
        }
        if (placed.words.isNotBlank()) Row(Modifier.padding(top = 2.dp, bottom = 5.dp, end = 8.dp).height(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(2.dp).fillMaxHeight().clip(Skin.control).background(skin.accent.copy(alpha = 0.6f)))
            Label(placed.words.trim(), Modifier.padding(start = 7.dp), skin.small, skin.muted)
        }
        Label(comment.text, Modifier.padding(end = 8.dp), color = if (comment.resolved) skin.muted else skin.text, maxLines = 12)
    }
}

private fun written(millis: Long): String {
    val at = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
    return if (at.toLocalDate() == LocalDate.now()) at.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
    else at.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
}
