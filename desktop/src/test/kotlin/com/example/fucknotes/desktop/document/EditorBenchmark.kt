package com.example.fucknotes.desktop.document

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.text.font.createFontFamilyResolver
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.edit.DocPosition
import com.example.fucknotes.document.edit.DocSelection
import com.example.fucknotes.document.edit.EditState
import com.example.fucknotes.document.edit.format
import com.example.fucknotes.document.edit.insertText
import com.example.fucknotes.document.edit.length
import com.example.fucknotes.document.ui.engine.LayoutEngine
import com.example.fucknotes.document.ui.engine.Shaper
import com.example.fucknotes.document.ui.engine.Typesetter
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * How long a key takes in a book of 100,000 words. It prints its numbers; the limits are far above
 * them, as other work on the machine must not fail the build. Run with DOCUMENT_BENCHMARK=1.
 */
class EditorBenchmark {
    @Test fun typingInALongDocument() {
        assumeTrue(System.getenv("DOCUMENT_BENCHMARK") != null)
        ImageComposeScene(1, 1).close()
        val document = longDocument(100_000)
        val typesetter = Typesetter(Shaper(createFontFamilyResolver(), FolderFonts) { "" })
        val engine = LayoutEngine(typesetter)
        val begin = System.nanoTime()
        var firstPages = 0L
        var layout = engine.layOut(document, null) { (System.nanoTime() - begin > 30_000_000).also { if (it && firstPages == 0L) firstPages = System.nanoTime() - begin } }
        val early = layout.pages.size
        while (!layout.complete) layout = engine.layOut(document, layout)
        println("[first layout] ${layout.pages.size} pages, ${document.blocks.size} blocks: ${ms(System.nanoTime() - begin)} ms; $early pages after ${ms(firstPages)} ms")
        for (place in listOf(0.0, 0.5, 0.98)) {
            val block = document.blocks.drop((document.blocks.size * place).toInt()).first { it is Paragraph && it.text.length > 100 }
            var state = EditState.open(document).copy(selection = DocSelection(DocPosition(block.id, 40)))
            val times = LongArray(400) {
                val start = System.nanoTime()
                state = state.insertText(if (it % 6 == 5) " " else "e")
                layout = engine.layOut(state.document, layout, now = true)
                System.nanoTime() - start
            }.drop(100).sorted()
            assertTrue(layout.complete)
            println("[key at ${(place * 100).toInt()} %] median ${ms(times[times.size / 2])} ms, 95 % under ${ms(times[times.size * 95 / 100])} ms, worst ${ms(times.last())} ms")
            assertTrue(ms(times[times.size / 2]).toDouble() < 50)
        }
    }

    private fun ms(nanos: Long) = "%.2f".format(java.util.Locale.ROOT, nanos / 1e6)
}
