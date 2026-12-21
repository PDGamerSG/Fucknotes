package com.example.fucknotes.document.edit

import com.example.fucknotes.document.TableBlock
import org.junit.Assert.*
import org.junit.Test

class TableEditsTest {
    private fun table(rows: Int, columns: Int): EditState {
        var s = state("").insertTable(rows, columns)
        for (r in 0 until rows) for (c in 0 until columns) s = s.inCell(r, c).insertText("$r$c")
        return s
    }
    private fun EditState.words() = table().rows.map { row -> row.cells.map { cell -> cell.blocks.joinToString("|") { it.text } } }
    private fun EditState.sound() = also { assertEquals(emptyList<String>(), problems()) }

    @Test fun aNewTableFillsThePageAndHasALineBelow() {
        val s = state("").insertTable(2, 3).sound()
        assertEquals(s.document.setup.contentWidth, s.table().columns.sum(), 0.01f)
        assertEquals(s.table().rows[0].cells[0].start(), s.caret)
    }

    @Test fun rowsAndColumnsComeAndGo() {
        val s = table(2, 2).inCell(0, 0)
        assertEquals(listOf(listOf("00", "01"), listOf("", ""), listOf("10", "11")), s.insertRow(true).sound().words())
        assertEquals(listOf(listOf("00", "", "01"), listOf("10", "", "11")), s.insertColumn(true).sound().words())
        assertEquals(listOf(listOf("10", "11")), s.deleteRows().sound().words())
        assertEquals(listOf(listOf("01"), listOf("11")), s.deleteColumns().sound().words())
        assertTrue(s.deleteRows().deleteRows().document.blocks.none { it is TableBlock })
    }

    @Test fun mergedCellsKeepTheWordsAndSurviveEdits() {
        val s = table(3, 3).cells(0, 0, 1, 1).mergeCells().sound()
        assertEquals(listOf(listOf("00|01|10|11", "02"), listOf("12"), listOf("20", "21", "22")), s.words())
        assertEquals(3, s.inCell(2, 0).insertRow(false).sound().table().rows[2].cells.size)
        val grown = s.inCell(1, 0).insertRow(false).sound()
        assertEquals(3, grown.table().rows[0].cells[0].rowSpan)
        val shrunk = s.inCell(1, 0).deleteRows().sound()
        assertEquals(1, shrunk.table().rows[0].cells[0].rowSpan)
        val apart = s.inCell(0, 0).splitCell().sound()
        assertTrue(apart.table().rows.all { it.cells.size == 3 })
    }

    @Test fun aPlainCellSplitsInTwo() {
        val s = table(2, 2).inCell(0, 1).splitCell().sound()
        assertEquals(3, s.table().columns.size)
        assertEquals(2, s.table().rows[1].cells[1].columnSpan)
    }

    @Test fun deletingACellSelectionLeavesTheCells() {
        val s = table(2, 2).cells(0, 0, 1, 0).deleteSelection().sound()
        assertEquals(listOf(listOf("", "01"), listOf("", "11")), s.words())
    }

    @Test fun aSelectionFromTheTextIntoATableTakesAllOfIt() {
        val t = table(2, 2)
        val s = t.copy(selection = DocSelection(DocPosition(t.document.blocks.last().id, 0), t.table().rows[1].cells[0].start())).deleteSelection().sound()
        assertTrue(s.document.blocks.none { it is TableBlock })
    }

    @Test fun tabInTheLastCellAddsARow() {
        val s = table(1, 2).inCell(0, 1).nextCell(true).sound()
        assertEquals(2, s.table().rows.size)
        assertEquals(s.table().rows[1].cells[0].start(), s.caret)
    }

    @Test fun rowsSortByTheColumnUnderTheirHeader() {
        val s = table(3, 1).inCell(0, 0).toggleHeaderRow().sort(true)
        assertEquals(listOf(listOf("00"), listOf("20"), listOf("10")), s.words())
    }

    @Test fun cellsPasteIntoCells() {
        val s = table(2, 2)
        val copied = s.cells(0, 0, 1, 0).copySelection()!!
        assertEquals(listOf(listOf("00", "01"), listOf("10", "00"), listOf("", "10")), s.inCell(1, 1).paste(copied, PasteStyle.SOURCE).sound().words())
    }

    @Test fun bordersMoveWithinTheirNeighbours() {
        val s = table(1, 2)
        val total = s.table().columns.sum()
        val moved = s.resizeColumn(s.table().id, 0, 1000f).sound().table()
        assertEquals(total, moved.columns.sum(), 0.01f)
        assertEquals(18f, moved.columns[1], 0.01f)
    }

    @Test fun cellTextIsTight() {
        val s = table(1, 1)
        val container = Container.Cell(0, 0, 0)
        assertEquals(0f, s.document.shown(s.table().rows[0].cells[0].blocks[0], container).spaceAfter)
        assertEquals(1f, s.document.shown(s.table().rows[0].cells[0].blocks[0], container).lineSpacing)
    }
}
