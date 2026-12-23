package com.example.fucknotes.document.ui.engine

import com.example.fucknotes.document.ContentsBlock
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.code.CodeBook
import com.example.fucknotes.document.edit.footnoteNumbers
import com.example.fucknotes.document.edit.listNumbers
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Lays documents out, starting from an older layout where there is one: pages before the change are
 * kept, and pages after it are kept as soon as they start where they started before.
 */
internal class LayoutEngine(val set: Typesetter) {
    private val lock = ReentrantLock()
    private val code = CodeBook()
    /** Calls that must not wait. */
    private val urgent = AtomicInteger()

    /**
     * Goes on until [stop] says so, at least one page. Calling it again with the result goes on from
     * there. A [now] call makes one running for the background give way after its page.
     */
    fun layOut(document: RichDocument, old: DocumentLayout?, now: Boolean = false, stop: (pages: Int) -> Boolean = { false }): DocumentLayout {
        if (now) urgent.incrementAndGet()
        return lock.withLock {
            if (now) urgent.decrementAndGet()
            run(document, old) { stop(it) || !now && urgent.get() > 0 }
        }
    }

    private fun run(document: RichDocument, old: DocumentLayout?, stop: (Int) -> Boolean): DocumentLayout {
        set.prepare(document)
        val numbering = Numbering(document.listNumbers(), document.footnoteNumbers(), code.read(document)).let { fresh -> old?.numbering?.takeIf { it.sameAs(fresh) } ?: fresh }
        val headings = document.headings().let { fresh -> old?.headings?.takeIf { it == fresh } ?: fresh }
        val paginator = Paginator(set, document, numbering, headings)
        val pages = ArrayList<PageLayout>()
        val starts = ArrayList<Cursor>()
        var cursor: Cursor? = Cursor(0)
        fun result() = DocumentLayout(document, numbering, headings, pages, starts, cursor, paginator.top, paginator.bottom)

        val blocks = document.blocks
        val reusable = old != null && old.pages.isNotEmpty() && old.numbering === numbering && old.document.setup == document.setup &&
            old.document.styles == document.styles && old.document.footnotes === document.footnotes && old.bodyTop == paginator.top && old.bodyBottom == paginator.bottom &&
            (old.headings === headings || blocks.none { it is ContentsBlock })
        if (!reusable) {
            fill(paginator, cursor, pages, starts, stop) { false }.also { cursor = it }
            return result()
        }
        val before = old.document.blocks
        var same = 0
        while (same < blocks.size && same < before.size && blocks[same] === before[same]) same++
        if (same == blocks.size && same == before.size) {
            pages += old.pages
            starts += old.starts
            cursor = old.rest
            if (cursor != null) cursor = fill(paginator, cursor, pages, starts, stop) { false }
            return result()
        }
        var tail = 0
        while (tail < blocks.size - same && tail < before.size - same && blocks[blocks.size - 1 - tail] === before[before.size - 1 - tail]) tail++
        val shift = blocks.size - before.size

        // A page back, since how a page ends depends on what comes right after it.
        val changedOn = old.pageOf.getOrElse(maxOf(same - 1, 0)) { -1 }.let { if (it < 0) old.pages.size - 1 else it }
        val from = maxOf(changedOn - 1, 0)
        pages += old.pages.subList(0, from)
        starts += old.starts.subList(0, from)
        val settled = blocks.size - tail + 1
        var candidate = from
        cursor = fill(paginator, old.starts[from], pages, starts, stop) { next ->
            if (next.block <= settled) return@fill false
            while (candidate < old.starts.size && old.starts[candidate].block + shift < next.block) candidate++
            var at = candidate
            while (at < old.starts.size && old.starts[at].block + shift == next.block && !old.starts[at].isAt(next)) at++
            if (at >= old.starts.size || !old.starts[at].isAt(next, shift)) return@fill false
            pages += old.pages.subList(at, old.pages.size)
            for (i in at until old.starts.size) starts += if (shift == 0) old.starts[i] else old.starts[i].copy(block = old.starts[i].block + shift)
            cursor = old.rest?.let { it.copy(block = it.block + shift) }
            true
        }.let { if (it === JOINED) cursor else it }
        return result()
    }

    private fun Cursor.isAt(other: Cursor, shift: Int = other.block - block) =
        block + shift == other.block && line == other.line && offset == other.offset && notes == other.notes

    /** Fills pages until the end, [stop] or [join]; what is left, or [JOINED] when old pages took over. */
    private inline fun fill(paginator: Paginator, from: Cursor?, pages: MutableList<PageLayout>, starts: MutableList<Cursor>, stop: (Int) -> Boolean, join: (Cursor) -> Boolean): Cursor? {
        var cursor = from
        while (cursor != null) {
            val (page, next) = paginator.page(cursor)
            pages += page
            starts += cursor
            cursor = next
            if (cursor != null && join(cursor)) return JOINED
            if (cursor != null && stop(pages.size)) return cursor
        }
        return null
    }

    private companion object { val JOINED = Cursor(-1) }
}
