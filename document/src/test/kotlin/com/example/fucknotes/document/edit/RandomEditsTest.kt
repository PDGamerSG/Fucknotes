package com.example.fucknotes.document.edit

import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ContentsBlock
import com.example.fucknotes.document.DividerBlock
import com.example.fucknotes.document.DocumentCodec
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.PageBreakBlock
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.Span
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.TableCell
import com.example.fucknotes.document.TableRow
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** Thousands of random edits: nothing throws, the document stays sound, and undo gives the start back. */
class RandomEditsTest {
    private val sample = EditState.open(RichDocument(blocks = listOf(
        Paragraph(text = "Heading", format = ParagraphFormat("Heading 1")),
        Paragraph(text = "Some bold words here", spans = listOf(Span(5, 9, CharFormat(bold = true)))),
        TableBlock(columns = listOf(100f, 100f, 80f), rows = List(3) { TableRow(List(3) { TableCell(blocks = listOf(Paragraph(text = "cell"))) }) }),
        ImageBlock(sha256 = "ab", extension = "png", width = 100f, height = 50f),
        Paragraph(text = "After the picture"), PageBreakBlock(), ContentsBlock(), DividerBlock(), Paragraph(text = "End"),
    ), header = listOf(Paragraph(text = "head")), footer = listOf(Paragraph(text = "foot"))))

    private fun EditState.randomPosition(random: Random): DocPosition {
        val places = ArrayList<DocPosition>()
        document.forEachParagraph { _, _, p -> places += DocPosition(p.id, random.nextInt(p.text.length + 1)) }
        for (block in document.blocks) if (block !is Paragraph) places += DocPosition(block.id, random.nextInt(2))
        return places.random(random)
    }

    private fun EditState.step(random: Random): EditState = when (random.nextInt(56)) {
        in 0..5 -> copy(selection = DocSelection(randomPosition(random)), pending = null)
        in 6..11 -> copy(selection = DocSelection(randomPosition(random), randomPosition(random)), pending = null)
        12, 13 -> insertText(listOf("word ", "x", "a\nb\nc", "\uD83D\uDE00", "\"").random(random))
        14 -> splitParagraph()
        15 -> deleteBackward(random.nextBoolean())
        16 -> deleteForward(random.nextBoolean())
        17 -> toggleBold()
        18 -> format(CharFormat(size = 20f, color = 7))
        19 -> toggleList(ListKind.entries.random(random), listOf(null, "dash", "1)").random(random))
        20 -> indent(random.nextInt(-1, 2))
        21 -> applyStyle(listOf("Heading 2", "Quote", "Code", "Normal").random(random))
        22 -> insertTable(random.nextInt(1, 4), random.nextInt(1, 4))
        23 -> insertRow(random.nextBoolean())
        24 -> insertColumn(random.nextBoolean())
        25 -> deleteRows()
        26 -> deleteColumns()
        27 -> mergeCells()
        28 -> splitCell()
        29 -> insertImage("cd", "jpg", 100, 900)
        30 -> insertBlock(listOf(PageBreakBlock(), DividerBlock(), ContentsBlock()).random(random))
        31 -> insertFootnote(listOf("", "note").random(random))
        32 -> addComment("c", "me", 1)
        33 -> document.comments.keys.randomOrNull(random)?.let { resolveComment(it, random.nextBoolean()) } ?: this
        34 -> copySelection()?.let { copy(selection = DocSelection(randomPosition(random)), pending = null).paste(it, PasteStyle.entries.random(random)) } ?: this
        35 -> setLink(listOf(null, "example.com").random(random), listOf(null, "site").random(random))
        36 -> clearFormatting()
        37 -> pickUpFormat()?.let { copy(selection = DocSelection(randomPosition(random), randomPosition(random)), pending = null).paint(it) } ?: this
        38 -> sort(random.nextBoolean())
        39 -> replaceAll(Finder().find(document, "e", matchCase = false, wholeWord = false), listOf("", "ee").random(random))
        40 -> moved(random.nextBoolean(), Step.entries.random(random), random.nextBoolean())
        41 -> nextCell(random.nextBoolean())
        42 -> selectAll()
        43 -> document.blocks.random(random).let { moveBlock(it.id, random.nextInt(document.blocks.size + 1)) }
        44 -> insertObject(CharFormat(equation = "x^2"))
        45 -> changeCase(Cases::title)
        46 -> toggleHeaderRow().evenColumns()
        47, 48 -> toggleCodeBlock()
        49 -> setCodeLanguage(listOf(null, "kotlin", "sh", "nonsense").random(random))
        50, 51 -> enterInCode()
        52 -> indentCode(if (random.nextBoolean()) 1 else -1)
        53 -> leaveCodeBlock()
        54 -> selectCodeBlock() ?: this
        else -> type(listOf("- ", "1. a", "# ", "it's--so ", "```").random(random))
    }

    @Test fun randomEditsKeepTheDocumentSound() {
        for (seed in 1..150) {
            val random = Random(seed)
            val history = History(sample, limit = Int.MAX_VALUE)
            val trail = ArrayList<Int>()
            repeat(150) { round ->
                val before = history.now
                val next = try { before.step(random) } catch (e: Throwable) { throw AssertionError("seed $seed round $round", e) }
                assertEquals("seed $seed round $round", emptyList<String>(), next.problems())
                history.push(next)
                trail += round
            }
            while (history.canUndo) history.undo()
            assertSame(sample.document, history.now.document)
            val last = generateSequence { history.redo() }.last()
            assertEquals(emptyList<String>(), last.problems())
        }
    }

    @Test fun everyVersionCanBeStored() {
        val random = Random(4)
        var s = sample
        repeat(200) { s = s.step(random) }
        assertEquals(s.document, DocumentCodec.decode(DocumentCodec.encode(s.document)))
    }
}
