package com.example.fucknotes.desktop.document

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.text.font.createFontFamilyResolver
import com.example.fucknotes.desktop.document.toolbar.testFonts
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
 * How long a key takes in a book of 100,000 words. It prints its numbers; the limit is far above
 * them, as other work on the machine must not fail the build. Run with DOCUMENT_BENCHMARK=1.
 */
class EditorBenchmark {
    @Test fun typingInALongDocument() {
        assumeTrue(System.getenv("DOCUMENT_BENCHMARK") != null)
        ImageComposeScene(1, 1).close()
        val document = longDocument(100_000)
        val typesetter = Typesetter(Shaper(createFontFamilyResolver(), testFonts) { "" })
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
            val times = List(400) {
                timed {
                    state = state.insertText(if (it % 6 == 5) " " else "e")
                    layout = engine.layOut(state.document, layout, now = true)
                }
            }.drop(100)
            assertTrue(layout.complete)
            report("key at ${(place * 100).toInt()} %", times)
        }
    }

    /** The whole way of a key through the open editor: document, history, layout, counts. */
    @Test fun typingInTheOpenEditor() {
        assumeTrue(System.getenv("DOCUMENT_BENCHMARK") != null)
        for ((name, document) in listOf("one line" to words("Hello"), "100,000 words" to longDocument(100_000))) desk(document) {
            editing.select(DocSelection(DocPosition(document.blocks.let { it[it.size * 2 / 5 / 40 * 40 + 5.coerceAtMost(it.size - 1)] }.id, 0)))
            ui.waitForIdle()
            val times = List(150) {
                var spent = 0L to 0L
                ui.runOnIdle { spent = timed { editing.type(if (it % 6 == 5) " " else "e") } }
                ui.waitForIdle()
                spent
            }.drop(50)
            report("key in the editor, $name", times)
        }
    }

    private val clock = java.lang.management.ManagementFactory.getThreadMXBean()

    /** Time this thread really worked, and time that went by, which a busy machine makes much longer. */
    private inline fun timed(work: () -> Unit): Pair<Long, Long> {
        val worked = clock.currentThreadCpuTime
        val start = System.nanoTime()
        work()
        return clock.currentThreadCpuTime - worked to System.nanoTime() - start
    }

    private fun report(name: String, times: List<Pair<Long, Long>>) {
        val worked = times.map { it.first }.sorted()
        val passed = times.map { it.second }.sorted()
        fun List<Long>.show() = "median ${ms(this[size / 2])}, 95 % under ${ms(this[size * 95 / 100])}, worst ${ms(last())} ms"
        println("[$name] worked: ${worked.show()}; by the clock: ${passed.show()}")
        assertTrue(name, worked[worked.size / 2] < 20_000_000)
    }

    private fun ms(nanos: Long) = "%.2f".format(java.util.Locale.ROOT, nanos / 1e6)
}
