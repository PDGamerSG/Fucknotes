package com.example.fucknotes.desktop.ink

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import com.example.fucknotes.desktop.CodedInk
import com.example.fucknotes.desktop.ReaderZoom
import com.example.fucknotes.sync.MediaRef
import com.example.fucknotes.sync.NoteDoc
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class InkControllerTest {
    private var millis = 0L

    private fun open(session: InkSession, choice: ToolChoice = ToolChoice(tool = InkTool.LASSO)): InkController {
        val note = session.note.value
        return InkController(session, note, DrawingText.parse(note.drawingJson)!!, ToolSettings(null).apply { change { choice } }, ReaderZoom(), { 5_000L })
            .apply { camera.resize(IntSize(1200, 900), 1f) }
    }

    private fun InkController.save() { if (keeper.unsaved) keeper.commit(keeper.prepare(state)) }

    /** A drag from page point to page point. */
    private fun InkController.drag(vararg points: Pair<Float, Float>, shift: Boolean = false, steps: Int = 8) {
        fun pointer(at: Offset) = InkPointer(camera.toScreen(at), millis.also { millis += 8 }, shift = shift)
        val stops = points.map { Offset(it.first, it.second) }
        press(pointer(stops.first()), pan = false)
        for ((a, b) in stops.zipWithNext()) for (i in 1..steps) move(pointer(a + (b - a) * (i / steps.toFloat())))
        release(pointer(stops.last()))
    }

    private fun picture(page: Int, x: Float, y: Float, w: Float = 100f, h: Float = 80f, at: Long = 1) =
        MediaRef("%064d".format(at), "png", "IMAGE", createdAt = at, pageIndex = page, x = x, y = y, width = w, height = h)

    @Test
    fun aWrittenStrokeReachesTheNoteAndNothingElseChanges() {
        val session = MemorySession(Samples.notebook(2, 4))
        val before = session.note.value
        val ink = open(session, ToolChoice())
        ink.drag(100f to 500f, 300f to 520f)
        ink.save()
        val after = session.note.value
        val old = DrawingText.parse(before.drawingJson)!!.strokes
        val new = DrawingText.parse(after.drawingJson)!!.strokes
        assertEquals(old, new.dropLast(1))
        assertEquals(before, after.copy(drawingJson = before.drawingJson))
        val stroke = InkStroke.stored(new.last())
        assertEquals("PEN", stroke.tool)
        val batch = stroke.geometry!!.batch
        assertEquals(3, batch.tool)
        assertEquals(100f, batch.x.first(), 0.01f)
        assertEquals(300f, batch.x.last(), 0.01f)
        assertEquals(520f, batch.y.last(), 0.01f)
        assertTrue(batch.seconds.toList().zipWithNext().all { (a, b) -> b > a })
        // What was on screen while writing is what the note holds.
        val live = ink.state.strokes.last()
        assertArrayEquals(live.geometry!!.batch.x, batch.x, 0f)
        assertEquals(live.geometry!!.bounds, stroke.geometry!!.bounds)
        ink.undo(); ink.save()
        assertEquals(before, session.note.value)
        ink.redo(); ink.save()
        assertEquals(after, session.note.value)
    }

    @Test
    fun anEmptyNoteAndAnUntouchedOne() {
        val session = MemorySession(NoteDoc("a", type = "NOTEBOOK"))
        val ink = open(session, ToolChoice())
        ink.save()
        assertEquals(0, session.edits)
        ink.drag(100f to 100f, 200f to 100f)
        ink.save()
        assertTrue(session.note.value.drawingJson.startsWith("""{"strokes":[{"inputs":"""))
        ink.undo(); ink.save()
        assertEquals("", session.note.value.drawingJson)
    }

    @Test
    fun escapeDropsAStrokeAndNothingIsWrittenOutsideThePages() {
        val ink = open(MemorySession(Samples.notebook(1, 2)), ToolChoice())
        val count = ink.state.strokes.size
        ink.press(InkPointer(ink.camera.toScreen(Offset(100f, 400f)), 0), false)
        ink.move(InkPointer(ink.camera.toScreen(Offset(200f, 400f)), 20))
        assertTrue(ink.escape())
        ink.release(InkPointer(Offset(500f, 500f), 40))
        ink.drag(-20f to 400f, 100f to 400f)
        assertEquals(count, ink.state.strokes.size)
        assertEquals(0, ink.keeper.undoSteps)
    }

    @Test
    fun shiftDrawsAStraightLine() {
        val ink = open(MemorySession(NoteDoc("a", type = "NOTEBOOK")), ToolChoice())
        ink.drag(100f to 100f, 220f to 160f, 300f to 104f, shift = true)
        val batch = ink.state.strokes.single().geometry!!.batch
        assertTrue("Almost level becomes level", batch.y.all { kotlin.math.abs(it - 100f) < 0.01f })
        assertEquals(300f, batch.x.last(), 0.2f)
    }

    @Test
    fun theEraserTakesWholeStrokesInOneStep() {
        val session = MemorySession(NoteDoc("a", type = "NOTEBOOK", drawingJson = DrawingText.Empty.with(listOf(
            Samples.line(InkTool.PEN, 0xFF171B23, 2.5f, 50f, 100f, 300f), Samples.line(InkTool.PEN, 0xFF171B23, 2.5f, 50f, 140f, 300f),
            Samples.line(InkTool.PEN, 0xFF171B23, 2.5f, 50f, 300f, 300f)).map { it.text })))
        val ink = open(session, ToolChoice(tool = InkTool.ERASER, eraserRadius = 6))
        val all = ink.state.strokes
        // Between two reports the eraser may jump right over a line.
        ink.drag(150f to 80f, 150f to 200f, steps = 1)
        assertEquals(listOf(all[2]), ink.state.strokes)
        ink.undo()
        assertEquals(all, ink.state.strokes)
        ink.drag(150f to 308.5f, 151f to 308.5f)
        assertEquals("A line 8.5 away, less half its own width, is out of reach of 6 points", 3, ink.state.strokes.size)
        ink.drag(150f to 306f, 151f to 306f)
        assertEquals(2, ink.state.strokes.size)
    }

    @Test
    fun aLoopTakesWhatIsMostlyInsideAndMovesIt() {
        val session = MemorySession(NoteDoc("a", type = "NOTEBOOK", drawingJson = DrawingText.Empty.with(listOf(
            Samples.line(InkTool.PEN, 0xFF171B23, 2.5f, 50f, 100f, 200f), Samples.line(InkTool.PEN, 0xFF171B23, 2.5f, 150f, 120f, 500f)).map { it.text }),
            media = listOf(picture(0, 60f, 150f), picture(0, 400f, 500f, at = 2))))
        val ink = open(session)
        val (first, second) = ink.state.strokes
        ink.drag(30f to 80f, 260f to 80f, 260f to 260f, 30f to 260f, 30f to 90f)
        assertEquals(listOf(first), ink.selection!!.strokes)
        assertEquals(listOf(session.note.value.media[0]), ink.selection!!.pictures)
        ink.drag(100f to 100f, 130f to 160f)
        assertEquals(30f, ink.state.strokes[0].dx, 0.01f)
        assertEquals(60f, ink.state.strokes[0].dy, 0.01f)
        assertSame(second, ink.state.strokes[1])
        assertEquals(90f, ink.state.pictures[0].x, 0.01f)
        assertEquals(210f, ink.state.pictures[0].y, 0.01f)
        ink.recolor(0xFF2386DC.toInt())
        ink.duplicate()
        assertEquals(3, ink.state.strokes.size)
        assertEquals(3, ink.state.pictures.size)
        assertTrue("A copy lies on top", ink.state.pictures.last().createdAt > 2)
        ink.save()
        val stored = InkStroke.stored(DrawingText.parse(session.note.value.drawingJson)!!.strokes[2])
        assertEquals(0xFF2386DC.toInt(), stored.colorArgb)
        assertEquals(50f + 30 + 24, stored.geometry!!.batch.x[0], 0.01f)
        ink.delete()
        assertEquals(2, ink.state.strokes.size)
        repeat(4) { ink.undo() }
        ink.save()
        assertEquals(listOf(first, second), ink.state.strokes)
        // A click takes one thing, Shift another one more.
        ink.drag(100f to 100f)
        assertEquals(listOf(first), ink.selection!!.strokes)
        ink.drag(400f to 120.5f, shift = true)
        assertEquals(2, ink.selection!!.strokes.size)
        ink.drag(560f to 700f)
        assertNull(ink.selection)
    }

    @Test
    fun aPictureIsMovedResizedAndKeptOnItsPage() {
        val ink = open(MemorySession(NoteDoc("a", type = "NOTEBOOK", pageCount = 2, media = listOf(picture(0, 100f, 100f)))))
        ink.drag(150f to 140f)
        assertNotNull(ink.selection!!.picture)
        ink.drag(200f to 180f, 300f to 260f)
        ink.state.pictures.single().let { assertEquals(200f, it.width, 1f); assertEquals(160f, it.height, 1f); assertEquals(100f, it.x, 0.01f) }
        ink.drag(200f to 180f, 200f to 1100f)
        ink.state.pictures.single().let { assertEquals(1, it.pageIndex); assertEquals(1000f - 842f + 20f, it.y, 1f) }
        ink.startCrop()
        val box = ink.selection!!.bounds
        ink.drag(box.left to box.top, box.left + 50 to box.top + 40)
        assertEquals(Rect(0.25f, 0.25f, 1f, 1f).left, ink.crop!!.left, 0.01f)
        assertTrue(ink.escape())
        assertNull(ink.crop)
        assertNotNull(ink.selection)
    }

    @Test
    fun shapesStayOnTheirPageAndAreStoredAsTheTabletStoresThem() {
        val session = MemorySession(NoteDoc("a", type = "NOTEBOOK", pageCount = 2))
        val ink = open(session, ToolChoice(tool = InkTool.SHAPE, shape = InkShape.RECTANGLE, cleanShapes = true))
        ink.drag(100f to 700f, 300f to 900f)
        ink.save()
        val text = StrokeText.parse(DrawingText.parse(session.note.value.drawingJson)!!.strokes.single())
        assertEquals("MARKER", text.string("tool"))
        assertEquals("RECTANGLE", text.string("shape"))
        val batch = CodedInk.decode(text.string("inputs")!!)
        assertArrayEquals(floatArrayOf(100f, 300f, 300f, 100f, 100f), batch.x, 0.01f)
        assertArrayEquals(floatArrayOf(700f, 700f, 842f, 842f, 700f), batch.y, 0.01f)
        assertNull(batch.pressure)
        assertArrayEquals(floatArrayOf(0f, 0.016f, 0.032f, 0.048f, 0.064f), batch.seconds, 0.0001f)
        ink.drag(100f to 100f, 180f to 130f, shift = true)
        val square = ink.state.strokes.last().bounds!!
        assertEquals(square.width, square.height, 0.01f)
    }

    /** Both sides of a change made at the same time survive, and undo does not reach behind it. */
    @Test
    fun changesFromElsewhereAreJoined() {
        val session = MemorySession(Samples.notebook(1, 3).copy(media = listOf(picture(0, 50f, 600f))))
        val ink = open(session, ToolChoice())
        val theirs = ink.state.strokes
        ink.drag(100f to 500f, 300f to 520f)
        val mine = ink.state.strokes.last()
        // Meanwhile another device removed the first stroke, added one, renamed the note and changed the paper.
        val added = Samples.line(InkTool.MARKER, 0xFF299B62, 6f, 60f, 700f, 200f).text
        session.edit { doc ->
            val text = DrawingText.parse(doc.drawingJson)!!
            doc.copy(title = "Theirs", paperStyle = "GRID", media = doc.media + picture(0, 200f, 600f, at = 9), drawingJson = text.with(text.strokes.drop(1) + added))
        }
        ink.adopt(session.note.value)
        assertEquals(theirs.drop(1).map { it.text } + added + mine.text, ink.state.strokes.map { it.text })
        assertEquals("GRID", ink.state.paper.paperStyle)
        assertEquals(0, ink.keeper.undoSteps)
        ink.save()
        session.note.value.let { note ->
            assertEquals("Theirs", note.title)
            assertEquals(2, note.media.size)
            assertEquals(ink.state.strokes.map { it.text }, DrawingText.parse(note.drawingJson)!!.strokes)
        }
        // The same, but the other change arrives between working out a save and handing it over.
        ink.drag(100f to 540f, 300f to 540f)
        val late = ink.state.strokes.last().text
        val save = ink.keeper.prepare(ink.state)
        session.edit { doc -> DrawingText.parse(doc.drawingJson)!!.let { doc.copy(drawingJson = it.with(it.strokes.drop(1))) } }
        ink.keeper.commit(save)
        val both = DrawingText.parse(session.note.value.drawingJson)!!.strokes
        // One of the first strokes removed on each occasion, one added there, two written here.
        assertEquals(theirs.size - 2 + 1 + 2, both.size)
        assertEquals(late, both.last())
        assertEquals(both, ink.state.strokes.map { it.text })
        assertFalse(ink.keeper.unsaved)
    }

    /** Anything at all, undone all the way, is the note as it was, and done again the note as it became. */
    @Test
    fun randomEditsCanAllBeTakenBack() {
        for (seed in 1..12) {
            val random = Random(seed)
            val session = MemorySession(Samples.notebook(3, 5).copy(media = listOf(picture(0, 50f, 400f), picture(2, 90f, 300f, at = 2), MediaRef("f".repeat(64), "m4a", "AUDIO", createdAt = 3))))
            val start = session.note.value
            val ink = open(session)
            fun x() = 20f + random.nextInt(550)
            fun y() = random.nextInt((ink.state.pageCount * 842)).toFloat()
            val seen = ArrayList<NoteDoc>()
            seen.add(start)
            repeat(70) {
                val steps = ink.keeper.undoSteps
                when (random.nextInt(18)) {
                    0, 1, 2 -> { ink.usePen(random.nextInt(10)); ink.drag(x() to y(), x() to y(), x() to y()) }
                    3 -> { ink.use(InkTool.ERASER); ink.drag(x() to y(), x() to y()) }
                    4 -> { ink.choose { it.copy(tool = InkTool.SHAPE, shape = InkShape.entries.random(random), cleanShapes = random.nextBoolean()) }; ink.drag(x() to y(), x() to y()) }
                    5, 6 -> { ink.use(InkTool.LASSO); ink.drag(0f to 100f, 590f to 100f, 590f to y(), 0f to y(), 0f to 90f) }
                    7 -> ink.nudge(Offset(random.nextInt(-40, 40).toFloat(), random.nextInt(-900, 900).toFloat()))
                    8 -> ink.duplicate()
                    9 -> ink.recolor(InkColors.random(random))
                    10 -> if (random.nextBoolean()) ink.delete()
                    11 -> ink.editPages(PageEdit.Insert(random.nextInt(ink.state.pageCount + 1)))
                    12 -> ink.editPages(PageEdit.Delete(random.nextInt(ink.state.pageCount)))
                    13 -> ink.editPages(PageEdit.Move(random.nextInt(ink.state.pageCount), random.nextInt(ink.state.pageCount)))
                    14 -> ink.doublePage(random.nextInt(ink.state.pageCount))
                    15 -> ink.paper { it.copy(paperStyle = listOf("PLAIN", "GRID", "DOTTED").random(random), pageFormat = listOf("A4", "A5_L", "LETTER").random(random)) }
                    16 -> { ink.use(InkTool.LASSO); ink.selectAll(); ink.clip()?.let(ink::paste) }
                    17 -> { ink.fitPicture() }
                }
                assertTrue(ink.keeper.undoSteps - steps in 0..1)
                if (ink.keeper.undoSteps > steps) { ink.save(); seen.add(session.note.value) }
            }
            val end = session.note.value
            for (expected in seen.reversed().drop(1)) { ink.undo(); ink.save(); assertEquals("seed $seed", expected, session.note.value) }
            assertEquals(start, session.note.value)
            assertEquals(0, ink.keeper.undoSteps)
            repeat(seen.size - 1) { ink.redo() }
            ink.save()
            assertEquals(end, session.note.value)
            assertEquals("Recordings are none of the page's business", 1, end.media.count { it.type == "AUDIO" })
        }
    }

    @Test
    fun inkAndPicturesTravelBetweenNotes() {
        val board = java.awt.datatransfer.Clipboard("test")
        val from = open(MemorySession(Samples.notebook(2, 3).copy(media = listOf(picture(1, 50f, 400f)))))
        from.selectAll()
        assertTrue(InkClipboard(board).put(from.clip()!!) { null })
        val session = MemorySession(NoteDoc("b", type = "DRAWING"))
        val to = open(session)
        to.paste((InkClipboard(board).take() as Pasted.Ink).clip)
        assertEquals(from.state.strokes.size, to.state.strokes.size)
        val a = from.selection!!
        val b = to.selection!!
        assertEquals(a.bounds.width, b.bounds.width, 0.1f)
        assertEquals(a.bounds.height, b.bounds.height, 0.1f)
        val gap = { s: InkSelection, state: InkState -> PictureGeometry.rectOf(s.pictures[0], state.sheet).top - s.strokes[0].bounds!!.top }
        assertEquals(gap(a, from.state), gap(b, to.state), 0.1f)
    }
}
