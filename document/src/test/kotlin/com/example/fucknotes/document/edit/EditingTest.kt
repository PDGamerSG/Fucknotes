package com.example.fucknotes.document.edit

import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.DividerBlock
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.Span
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.TableCell
import com.example.fucknotes.document.TableRow
import org.junit.Assert.*
import org.junit.Test

class EditingTest {
    private val bold = CharFormat(bold = true)

    @Test fun typingKeepsTheFormattingBeforeIt() {
        val s = state("one two").select(0, 0, 0, 3).toggleBold().caretTo(0, 3).insertText("!")
        assertEquals(listOf(Span(0, 4, bold)), s.paragraph(0).spans)
    }

    @Test fun untouchedBlocksStayTheSameObjects() {
        val before = state("a", "b", "c")
        val after = before.caretTo(1, 1).insertText("x")
        assertSame(before.document.blocks[0], after.document.blocks[0])
        assertSame(before.document.blocks[2], after.document.blocks[2])
        assertNotSame(before.document.blocks[1], after.document.blocks[1])
    }

    @Test fun deletingAcrossParagraphsJoinsThem() {
        val s = state("first line", "middle", "last line").select(0, 5, 2, 4).deleteSelection()
        assertEquals(listOf("first line"), s.texts())
        assertEquals(5, s.caret.offset)
    }

    @Test fun aSelectionMadeBackwardsIsTheSame() {
        val s = state("first line", "middle", "last line").select(2, 4, 0, 5).insertText("X")
        assertEquals(listOf("firstX line"), s.texts())
    }

    @Test fun pastedLinesBecomeParagraphs() {
        val s = state("ab").caretTo(0, 1).insertText("1\n2\r\n3")
        assertEquals(listOf("a1", "2", "3b"), s.texts())
        assertEquals(DocPosition(s.document.blocks[2].id, 1), s.caret)
    }

    @Test fun enterAfterAHeadingStartsNormalText() {
        val s = state("Title").applyStyle("Heading 1").caretTo(0, 5).splitParagraph()
        assertEquals("Heading 1", s.paragraph(0).format.style)
        assertEquals("Normal", s.paragraph(1).format.style)
    }

    @Test fun enterInsideAHeadingKeepsBothHeadings() {
        val s = state("Title").applyStyle("Heading 1").caretTo(0, 2).splitParagraph()
        assertEquals(listOf("Heading 1", "Heading 1"), s.document.blocks.map { (it as Paragraph).format.style })
    }

    @Test fun enterCarriesBoldOn() {
        val s = state("").toggleBold().insertText("a").splitParagraph().insertText("b")
        assertEquals(true, s.paragraph(1).formatAt(0).bold)
    }

    @Test fun enterOnAnEmptyItemLeavesTheList() {
        var s = state("one").toggleList(ListKind.BULLET).caretTo(0, 3).splitParagraph()
        assertNotNull(s.paragraph(1).format.list)
        s = s.splitParagraph()
        assertNull(s.paragraph(1).format.list)
        assertEquals(2, s.document.blocks.size)
    }

    @Test fun backspaceAtTheStartTakesTheListThenJoins() {
        var s = state("one", "two").select(0, 0, 1, 0).toggleList(ListKind.NUMBER).caretTo(1, 0).deleteBackward()
        assertNull(s.paragraph(1).format.list)
        s = s.deleteBackward()
        assertEquals(listOf("onetwo"), s.texts())
        assertEquals(3, s.caret.offset)
    }

    @Test fun backspaceTakesAWholeEmoji() {
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
        assertEquals("a", state("a$family").caretTo(0, 1 + family.length).deleteBackward().paragraph(0).text)
        assertEquals("ab", state("abc").caretTo(0, 3).deleteBackward().paragraph(0).text)
    }

    @Test fun numbersAreCountedByLevel() {
        val s = state("a", "b", "c", "d", "e").select(0, 0, 4, 0).toggleList(ListKind.NUMBER).select(1, 0, 2, 0).indent(1)
        val labels = s.document.listNumbers()
        assertEquals(listOf("1.", "a.", "b.", "2.", "3."), s.document.blocks.map { labels[it.id] })
    }

    @Test fun legalNumbersNameEveryLevel() {
        val s = state("a", "b", "c").select(0, 0, 2, 0).toggleList(ListKind.NUMBER, "1.1.").caretTo(1, 0).indent(1)
        val labels = s.document.listNumbers()
        assertEquals(listOf("1.", "1.1.", "2."), s.document.blocks.map { labels[it.id] })
    }

    @Test fun lettersAndRomansCount() {
        val many = EditState.open(RichDocument(blocks = (1..28).map { Paragraph(text = "$it") })).selectAll()
        assertEquals("BB)", many.toggleList(ListKind.NUMBER, "A)").document.let { d -> d.listNumbers()[d.blocks[27].id] })
        assertEquals("xiv.", many.toggleList(ListKind.NUMBER, "i.").document.let { d -> d.listNumbers()[d.blocks[13].id] })
    }

    @Test fun theSameListAgainTakesItAway() {
        val s = state("a", "b").select(0, 0, 1, 1).toggleList(ListKind.CHECK)
        assertTrue(s.document.blocks.all { (it as Paragraph).format.list?.kind == ListKind.CHECK })
        assertTrue(s.toggleList(ListKind.CHECK).document.blocks.all { (it as Paragraph).format.list == null })
    }

    @Test fun markdownBecomesFormatting() {
        assertEquals(ListKind.BULLET, state("").type("* a").paragraph(0).format.list?.kind)
        assertEquals("dash", state("").type("- a").paragraph(0).format.list?.marker)
        assertEquals(ListKind.CHECK, state("").type("[] a").paragraph(0).format.list?.kind)
        assertEquals("Heading 2", state("").type("## Hi").paragraph(0).format.style)
        assertEquals(4, state("").type("4. x").paragraph(0).format.list?.startAt)
        assertEquals("x", state("").type("1. x").paragraph(0).text)
        assertEquals(listOf("<DividerBlock>", ""), state("---").caretTo(0, 3).dashesToRule()!!.texts())
    }

    @Test fun quotesAndDashesCurl() {
        assertEquals("\u201CIt\u2019s\u201D \u2018so\u2019", state("").type("\"It's\" 'so'").paragraph(0).text)
        assertEquals("a\u2014b", state("").type("a--b").paragraph(0).text)
        assertEquals("one \u2013 two ", state("").type("one - two ").paragraph(0).text)
        assertEquals("5 - 3 ", state("").type("5 - 3 ").paragraph(0).text)
    }

    @Test fun addressesBecomeLinks() {
        val s = state("").type("see www.example.com, ok")
        assertEquals("https://www.example.com", s.paragraph(0).formatAt(5).link)
        assertNull(s.paragraph(0).formatAt(19).link)
        assertNull(s.paragraph(0).formatAt(21).link)
    }

    @Test fun oneUndoTakesBackOnlyTheAutoformat() {
        val history = History(state(""))
        for (c in "1.") history.push(history.now.insertText(c.toString()), EditKind.TYPING)
        history.push(history.now.insertText(" "), EditKind.TYPING)
        history.push(history.now.autoformatted(' ')!!)
        assertEquals("", history.now.paragraph(0).text)
        assertEquals("1. ", history.undo()!!.paragraph(0).text)
        assertEquals("", history.undo()!!.paragraph(0).text)
        assertFalse(history.canUndo)
        history.redo()
        assertNotNull(history.redo()!!.paragraph(0).format.list)
    }

    @Test fun typingUndoesByTheWord() {
        val history = History(state(""))
        var previous = ' '
        for (c in "two words") {
            history.push(history.now.insertText(c.toString()), EditKind.TYPING, 10, startsWord = previous == ' ' && c != ' ')
            previous = c
        }
        assertEquals("two ", history.undo()!!.paragraph(0).text)
        assertEquals("", history.undo()!!.paragraph(0).text)
    }

    @Test fun formattingWithTheCaretInAWordTakesTheWord() {
        assertEquals(listOf(Span(4, 7, bold)), state("one two three").caretTo(0, 5).toggleBold().paragraph(0).spans)
        val pending = state("one ").caretTo(0, 4).toggleBold()
        assertTrue(pending.paragraph(0).spans.isEmpty())
        assertEquals(listOf(Span(4, 5, bold)), pending.insertText("x").paragraph(0).spans)
    }

    @Test fun takingAwayWhatTheStyleGivesIsStated() {
        val s = state("quote").applyStyle("Quote").select(0, 0, 0, 5)
        assertEquals(true, s.commonChar().italic)
        val upright = s.toggleItalic()
        assertEquals(false, upright.paragraph(0).formatAt(0).italic)
        assertTrue(upright.toggleItalic().paragraph(0).spans.isEmpty())
    }

    @Test fun mixedSelectionsSaySo() {
        val s = state("ab").select(0, 0, 0, 1).toggleBold().select(0, 0, 0, 2)
        assertNull(s.commonChar().bold)
        assertEquals(true, s.toggleBold().commonChar().bold)
    }

    @Test fun aStyleClearsMostlyDirectFormattingAndKeepsBoldWords() {
        val s = state("one two three").select(0, 0, 0, 13).format(CharFormat(size = 20f)).select(0, 0, 0, 3).toggleBold().applyStyle("Heading 1")
        assertEquals(CharFormat(bold = true), s.paragraph(0).formatAt(0))
        assertEquals(CharFormat.Plain, s.paragraph(0).formatAt(8))
    }

    @Test fun sizesClimbTheLadder() {
        assertEquals(listOf(12f, 80f, 14f, 90f, 72f), listOf(steppedSize(11f, 1), steppedSize(72f, 1), steppedSize(13f, 1), steppedSize(80f, 1), steppedSize(80f, -1)))
    }

    @Test fun casesChangeInPlace() {
        assertEquals("Hello there. How are you?", Cases.sentence("HELLO there. how ARE you?"))
        assertEquals("Hello-World Again", Cases.title("hello-wORLD again"))
        assertEquals("one TWO three", state("one two three").caretTo(0, 5).changeCase(Cases::upper).paragraph(0).text)
    }

    @Test fun paintingCarriesTheLook() {
        val s = state("big", "small").select(0, 0, 0, 3).format(CharFormat(size = 30f, bold = true))
        val painted = s.select(1, 0, 1, 2).paint(s.pickUpFormat()!!)
        assertEquals(listOf(Span(0, 2, CharFormat(bold = true, size = 30f))), painted.paragraph(1).spans)
    }

    @Test fun linksDoNotGrowAtTheirEnd() {
        val s = state("site").select(0, 0, 0, 4).setLink("example.com", null).caretTo(0, 4).insertText(" x")
        assertEquals("https://example.com", s.paragraph(0).formatAt(3).link)
        assertNull(s.paragraph(0).formatAt(5).link)
        assertNull(s.caretTo(0, 2).setLink(null, null).paragraph(0).formatAt(0).link)
    }

    @Test fun aNoteGoesWithItsMark() {
        val s = state("word").caretTo(0, 4).insertFootnote("why")
        assertEquals(1, s.document.footnotes.size)
        assertEquals(1, s.document.footnoteNumbers().values.single())
        val gone = s.deleteBackward()
        assertEquals("word", gone.paragraph(0).text)
        assertTrue(gone.document.footnotes.isEmpty())
    }

    @Test fun commentsMarkWordsAndGoAway() {
        val s = state("one two").caretTo(0, 5).addComment("hm", "me", 1)
        val id = s.document.comments.keys.single()
        assertEquals(id, s.paragraph(0).formatAt(4).comment)
        assertTrue(s.resolveComment(id, false).document.comments.getValue(id).resolved)
        assertTrue(s.resolveComment(id, true).paragraph(0).spans.isEmpty())
    }

    @Test fun objectsPartTheTextAndCanBeDeleted() {
        val s = state("before after").caretTo(0, 7).insertImage("ab", "png", 4000, 2000)
        assertEquals(listOf("before ", "<ImageBlock>", "after"), s.texts())
        val image = s.document.blocks[1] as ImageBlock
        assertEquals(s.document.setup.contentWidth, image.width, 0.01f)
        assertEquals(2f, image.width / image.height, 0.01f)
        val selected = s.deleteBackward()
        assertEquals(DocPosition(image.id, 0), selected.selection.anchor)
        assertEquals(listOf("before ", "after"), selected.deleteBackward().texts())
        assertEquals(listOf("before ", "X", "after"), selected.insertText("X").texts())
    }

    @Test fun picturesMoveBetweenParagraphs() {
        val s = state("a", "b", "c").caretTo(0, 1).insertImage("ab", "png", 10, 10)
        assertEquals(listOf("a", "b", "<ImageBlock>", "c"), s.moveBlock(s.document.blocks[1].id, 3).texts())
    }

    @Test fun replacingKeepsTheLook() {
        val s = state("cat Cat scatter").select(0, 4, 0, 7).toggleBold()
        val all = Finder().find(s.document, "cat", matchCase = false, wholeWord = false)
        assertEquals(3, all.size)
        val whole = Finder().find(s.document, "cat", matchCase = false, wholeWord = true)
        val done = s.replaceAll(whole, "horse")
        assertEquals("horse horse scatter", done.paragraph(0).text)
        assertEquals(listOf(Span(6, 11, bold)), done.paragraph(0).spans)
    }

    @Test fun sortingPutsNumbersInOrder() {
        assertEquals(listOf("2", "10", "apple", "Pear"), state("Pear", "10", "apple", "2").select(0, 0, 3, 1).sort(false).texts())
    }

    @Test fun aFragmentComesBackWithNewIds() {
        val s = state("one two", "three").caretTo(0, 3).insertFootnote("n").select(0, 1, 1, 3)
        val copied = s.copySelection()!!
        val pasted = s.caretTo(1, 5).paste(copied, PasteStyle.SOURCE)
        assertEquals(emptyList<String>(), pasted.problems())
        assertEquals(2, pasted.document.footnotes.size)
        assertEquals(listOf("one\uFFFC two", "threene\uFFFC two", "thr"), pasted.texts())
    }

    @Test fun mergingTakesTheFontOfThePlace() {
        val source = RichDocument(blocks = listOf(Paragraph(text = "web", spans = listOf(Span(0, 3, CharFormat(bold = true, font = "Arial", size = 30f, color = 5))))))
        assertEquals(listOf(Span(1, 4, bold)), state("ab").caretTo(0, 1).paste(source, PasteStyle.MERGE).paragraph(0).spans)
    }

    @Test fun movingGoesThroughCellsAndObjects() {
        var s = state("a", "z").caretTo(0, 1).insertTable(1, 2).caretTo(0, 1)
        s = s.moved(true); assertEquals(s.table().rows[0].cells[0].start(), s.caret)
        s = s.moved(true); assertEquals(s.table().rows[0].cells[1].start(), s.caret)
        s = s.moved(true); assertEquals(s.document.blocks[2].id, s.caret.block)
        assertEquals(DocSelection(DocPosition(s.document.blocks[0].id, 0)), state("one two").caretTo(0, 4).moved(false, Step.WORD).selection.let { sel -> DocSelection(DocPosition(s.document.blocks[0].id, sel.focus.offset)) })
    }

    @Test fun repairMakesABrokenDocumentSound() {
        val broken = RichDocument(blocks = listOf(
            Paragraph("x", "abc", listOf(Span(2, 9, bold), Span(0, 3, CharFormat(italic = true)), Span(1, 1, bold))), Paragraph("x", "d"),
            TableBlock(columns = listOf(10f), rows = emptyList()),
            TableBlock(columns = listOf(10f), rows = listOf(TableRow(listOf(TableCell(blocks = emptyList())))))))
        assertEquals(emptyList<String>(), EditState.open(broken).problems())
    }
}
