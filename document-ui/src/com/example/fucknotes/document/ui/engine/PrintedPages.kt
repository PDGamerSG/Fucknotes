package com.example.fucknotes.document.ui.engine

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.font.FontFamily
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.edit.EditState
import com.example.fucknotes.document.ui.DocumentHost
import com.example.fucknotes.document.ui.DocumentPages
import com.example.fucknotes.document.ui.PageLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Sharp in print at the size it is shown, 220 dots to the inch as Word saves them. */
private const val PRINT_SCALE = 220f / 72f

internal suspend fun printedPages(document: RichDocument, host: DocumentHost, resolver: FontFamily.Resolver): DocumentPages {
    val sound = EditState.open(document).document
    val pictures = HashMap<String, ImageBitmap>()
    for ((sha, uses) in sound.blocks.filterIsInstance<ImageBlock>().groupBy { it.sha256 }) {
        val pixels = uses.maxOf { maxOf(it.width / (it.cropRight - it.cropLeft).coerceAtLeast(0.05f), it.height / (it.cropBottom - it.cropTop).coerceAtLeast(0.05f)) } * PRINT_SCALE
        host.loadImage(sha, uses.first().extension, pixels.toInt().coerceIn(64, 4096))?.let { pictures[sha] = it }
    }
    return withContext(Dispatchers.Default) {
        val typesetter = Typesetter(Shaper(resolver, host.fonts) { host.title })
        PrintedPages(typesetter, LayoutEngine(typesetter).layOut(sound, null), pictures)
    }
}

private class PrintedPages(typesetter: Typesetter, private val layout: DocumentLayout, private val pictures: Map<String, ImageBitmap>) : DocumentPages {
    private val painter = PagePainter(typesetter)
    override val count: Int get() = layout.pages.size
    override val headingPages: Map<String, Int> get() = layout.headingPages.filterValues { it >= 0 }.mapValues { it.value + 1 }

    override fun DrawScope.drawPage(index: Int, night: Boolean) = with(painter) { page(layout, index, PageLook(night) { pictures[it.sha256] }) }

    override fun links(index: Int): List<PageLink> {
        val page = layout.pages.getOrNull(index) ?: return emptyList()
        val links = ArrayList<PageLink>()
        fun add(placed: PlacedText) {
            for (s in placed.layout.stretches) {
                val address = s.format.link ?: continue
                if (s.line in placed.from until placed.to) links += PageLink(placed.x + s.left, placed.origin + placed.layout.tops[s.line], placed.x + s.right, placed.origin + placed.layout.tops[s.line + 1], address)
            }
        }
        for (item in page.items) when (item) {
            is PlacedText -> add(item)
            is PlacedTable -> item.texts().forEach { add(it.second) }
            is PlacedContents -> for (line in maxOf(item.from, 1) until item.to) {
                val top = item.y + item.layout.tops[line] - item.layout.tops[item.from]
                links += PageLink(item.x, top, item.x + item.layout.width, top + item.layout.tops[line + 1] - item.layout.tops[line], "#" + item.layout.headings[line - 1].block)
            }
            else -> Unit
        }
        for (note in page.notes) add(note.text)
        for (header in listOf(true, false)) painter.marginTexts(layout, index, header).forEach(::add)
        return links
    }
}
