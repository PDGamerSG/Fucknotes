package com.example.fucknotes.desktop.ink

import com.example.fucknotes.sync.MediaRef
import com.example.fucknotes.sync.NoteDoc
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

/** The tablet's rules for pages, held against a plain list of what is on them. */
class PagesTest {
    private fun state(pages: Int, format: String = "A5"): InkState {
        val spec = PageSpec.decode(format)
        val strokes = (0 until pages).flatMap { page -> List(2) { Samples.line(InkTool.PEN, 0xFF000000 + page * 10L + it, 2f, 40f, spec.topOf(page) + 50 + 40 * it, 200f) } }
        val media = (0 until pages).map { MediaRef("$it".repeat(64).take(64), "png", "IMAGE", createdAt = it.toLong(), pageIndex = it, x = 10f, y = 90f, width = 50f, height = 40f) }
        val doc = NoteDoc("a", type = "NOTEBOOK", drawingJson = DrawingText.Empty.with(strokes.map { it.text }), pageFormat = format, pageCount = pages, media = media)
        return InkState.of(doc, DrawingText.parse(doc.drawingJson)!!)
    }

    /** What is on each page, named by the page it was on at first. */
    private fun InkState.contents() = List(pageCount) { page ->
        strokes.filter { pageOf(it) == page }.map { it.colorArgb and 0xffff } to pictures.filter { it.pageIndex == page }.map { it.sha256 }
    }

    @Test
    fun pagesMoveWithEverythingOnThem() {
        val random = Random(3)
        repeat(60) {
            var state = state(6, listOf("A4", "A5_L", "PDF_300.5_400.25").random(random))
            var plain = state.contents()
            repeat(12) {
                val n = state.pageCount
                val edit = when (random.nextInt(3)) {
                    0 -> PageEdit.Insert(random.nextInt(n + 1))
                    1 -> PageEdit.Delete(random.nextInt(n))
                    else -> PageEdit.Move(random.nextInt(n), random.nextInt(n))
                }
                val next = state.edited(edit)
                plain = when (edit) {
                    is PageEdit.Insert -> plain.toMutableList().apply { add(edit.index, emptyList<Int>() to emptyList()) }
                    is PageEdit.Delete -> if (n == 1) plain.also { assertNull(next) } else plain.toMutableList().apply { removeAt(edit.index) }
                    is PageEdit.Move -> if (edit.from == edit.to) plain.also { assertNull(next) } else plain.toMutableList().apply { add(edit.to, removeAt(edit.from)) }
                }
                state = next ?: state
                assertEquals(plain, state.contents())
                if (next != null) assertTrue(state.paper.pagesExplicitlyCreated)
            }
        }
    }

    @Test
    fun aDoubledPageFollowsItsOriginal() {
        val state = state(3)
        val doubled = state.withPageDoubled(1, 100)!!
        val (ink, pictures) = state.contents()[1]
        assertEquals(listOf(state.contents()[0], ink to pictures, ink to pictures, state.contents()[2]), doubled.contents())
        assertEquals(state.strokes[2].bounds!!.top + 595f, doubled.strokes.last { it.colorArgb == state.strokes[2].colorArgb }.bounds!!.top, 0.01f)
        assertEquals(100L, doubled.pictures.last().createdAt)
    }

    @Test
    fun limitsAndFormatsAreTheTablets() {
        assertNull(PageEdit.Insert(0).newCount(500))
        assertEquals(500, PageEdit.Insert(499).newCount(499))
        assertNull(PageEdit.Delete(0).newCount(1))
        assertNull(state(1).copy(notebook = false).edited(PageEdit.Insert(0)))
        for (text in listOf("A4", "A5_L", "B5", "LETTER_L", "PDF_300.5_400.25")) assertEquals(text, PageSpec.decode(text).encode())
        assertEquals(PageSpec(), PageSpec.decode("PDF_9_9"))
        assertEquals(PageSpec(), PageSpec.decode("nonsense"))
        assertEquals(842f, PageSpec.decode("A4_L").width, 0f)
        // Letting a page go right before or after itself leaves it where it is.
        assertEquals(2, landing(2, 2)); assertEquals(2, landing(2, 3)); assertEquals(0, landing(2, 0)); assertEquals(4, landing(2, 5))
    }
}
