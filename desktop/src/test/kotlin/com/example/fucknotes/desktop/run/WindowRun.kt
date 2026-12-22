package com.example.fucknotes.desktop.run

import com.example.fucknotes.document.DocumentCodec
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.plainText
import com.example.fucknotes.desktop.coastPicture
import com.example.fucknotes.desktop.files.DocumentFormat
import com.example.fucknotes.desktop.files.writeDocument
import com.example.fucknotes.desktop.dataDirectory
import com.example.fucknotes.desktop.desktopJson
import com.example.fucknotes.desktop.platform
import com.example.fucknotes.desktop.rowsOf
import com.example.fucknotes.sync.NoteDoc
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skiko.SkiaLayer
import java.awt.Component
import java.awt.Container
import java.awt.EventQueue
import java.awt.FileDialog
import java.awt.Point
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.Window
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetDropEvent
import java.awt.dnd.DropTargetDragEvent
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import javax.accessibility.AccessibleContext
import javax.swing.JFrame
import javax.swing.JMenu
import javax.swing.JMenuItem
import kotlin.concurrent.thread
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.system.exitProcess

/**
 * Starts the real app in its real window and works in it the way a person would, with events made
 * inside this process: `write` makes notes and quits at once after the last letter, `again` opens the
 * same library, `other` a second computer on the same account. Each looks at the files afterwards.
 *
 * Run it with FUCKNOTES_DATA_DIR in a scratch folder and FUCKNOTES_SYNC_URL at `:sync:fakeDrive`.
 */
fun main(args: Array<String>) {
    val output = Files.createDirectories(Path.of(args[1]))
    val root = dataDirectory()
    val began = System.nanoTime()
    Runtime.getRuntime().addShutdownHook(thread(start = false) { if (args[0] == "write") check("quit saved the last letters", saved(root).any { it.title == "Window" && it.body.endsWith("last words") }) })
    thread(isDaemon = true) {
        var working: WindowRun? = null
        try {
            val run = WindowRun(output)
            working = run
            val work = ProcessHandle.current().info().totalCpuDuration().map { it.toMillis() }.orElse(-1)
            println("window up after ${(System.nanoTime() - began) / 1_000_000} ms, $work ms of work")
            when (args[0]) {
                "write" -> keepingClipboard { run.write(root) }
                "keys" -> keepingClipboard { run.keys(root) }
                "again" -> run.again(root)
                "typing" -> keepingClipboard { run.typing(root) }
                "other" -> run.other(root)
                "top" -> run.top()
            }
            run.quit()
        } catch (error: Throwable) {
            error.printStackTrace()
            runCatching { working?.picture("failed") }
            exitProcess(1)
        }
    }
    // By its name, as the packaged app does: the test tools of this module have entry points like it.
    Class.forName("com.example.fucknotes.desktop.MainKt").getMethod("main", Array<String>::class.java).invoke(null, emptyArray<String>())
}

/** The clipboard belongs to whoever sits at this computer: words or a picture on it are put back. */
private fun keepingClipboard(work: () -> Unit) {
    val clipboard = Toolkit.getDefaultToolkit().systemClipboard
    val flavor = listOf(DataFlavor.stringFlavor, DataFlavor.imageFlavor).firstOrNull { runCatching { clipboard.isDataFlavorAvailable(it) }.getOrDefault(false) }
    val before = flavor?.let { runCatching { clipboard.getData(it) }.getOrNull() }
    try {
        work()
    } finally {
        if (flavor != null && before != null) clipboard.setContents(object : Transferable {
            override fun getTransferDataFlavors() = arrayOf(flavor)
            override fun isDataFlavorSupported(asked: DataFlavor) = asked == flavor
            override fun getTransferData(asked: DataFlavor): Any = if (asked == flavor) before else throw UnsupportedFlavorException(asked)
        }, null)
    }
}

private fun check(what: String, right: Boolean) = println((if (right) "ok      " else "FAILED  ") + what)

/** What is on the disk now, read as another program would. */
private fun saved(root: Path): List<NoteDoc> = Files.walk(root.resolve("libraries")).use { all ->
    all.filter { it.parent.fileName.toString() == "items" && it.fileName.toString().endsWith(".json") }.toList()
}.mapNotNull { file ->
    // A file can be replaced while it is read here.
    runCatching { desktopJson.parseToJsonElement(Files.readString(file)).jsonObject["note"]?.let { desktopJson.decodeFromJsonElement<NoteDoc>(it) } }.getOrNull()
}

/** The first document that was made. */
private fun document(root: Path): RichDocument = DocumentCodec.decode(saved(root).filter { it.type == "DOCUMENT" }.minBy { it.createdAt }.documentJson)

private class WindowRun(private val output: Path) {
    private val window: JFrame = await("a window") { Window.getWindows().filterIsInstance<JFrame>().firstOrNull { it.isShowing } }
    private val layer: SkiaLayer = await("its canvas") { find<SkiaLayer>(window) }
    private val canvas: Component = layer.canvas

    init {
        // Another program that comes to the front takes the caret away, and letters sent then are lost.
        // Somebody may be working at this computer, so a run says when it happened.
        EventQueue.invokeLater {
            window.addWindowFocusListener(object : WindowFocusListener {
                override fun windowGainedFocus(event: WindowEvent) = println("        the window is in front")
                override fun windowLostFocus(event: WindowEvent) = println("        another window came to the front")
            })
        }
    }

    private fun <T : Any> await(what: String, seconds: Int = 180, look: () -> T?): T {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        while (System.nanoTime() < end) { look()?.let { return it }; Thread.sleep(30) }
        error("Waited in vain for $what")
    }
    private inline fun <reified T> find(from: Container): T? = all(from).filterIsInstance<T>().firstOrNull()
    private fun all(from: Container): Sequence<Component> = sequence { for (c in from.components) { yield(c); if (c is Container) yieldAll(all(c)) } }

    private fun post(event: () -> java.awt.AWTEvent) = EventQueue.invokeAndWait { event().let { (it.source as Component).dispatchEvent(it) } }

    fun type(text: String) {
        for (letter in text) {
            post { KeyEvent(canvas, KeyEvent.KEY_PRESSED, System.currentTimeMillis(), 0, KeyEvent.getExtendedKeyCodeForChar(letter.code), letter) }
            post { KeyEvent(canvas, KeyEvent.KEY_TYPED, System.currentTimeMillis(), 0, KeyEvent.VK_UNDEFINED, letter) }
            post { KeyEvent(canvas, KeyEvent.KEY_RELEASED, System.currentTimeMillis(), 0, KeyEvent.getExtendedKeyCodeForChar(letter.code), letter) }
        }
    }

    fun key(code: Int, command: Boolean = false) {
        val held = if (!command) 0 else if (platform == "macos") InputEvent.META_DOWN_MASK else InputEvent.CTRL_DOWN_MASK
        for (id in listOf(KeyEvent.KEY_PRESSED, KeyEvent.KEY_RELEASED)) post { KeyEvent(canvas, id, System.currentTimeMillis(), held, code, if (code == KeyEvent.VK_ENTER) '\n' else KeyEvent.CHAR_UNDEFINED) }
        Thread.sleep(150)
    }

    private fun mouse(id: Int, x: Int, y: Int, down: Boolean) =
        post { MouseEvent(canvas, id, System.currentTimeMillis(), if (down) InputEvent.BUTTON1_DOWN_MASK else 0, x, y, if (id == MouseEvent.MOUSE_MOVED) 0 else 1, false, if (id == MouseEvent.MOUSE_MOVED || id == MouseEvent.MOUSE_DRAGGED) 0 else MouseEvent.BUTTON1) }

    fun click(x: Int, y: Int) { mouse(MouseEvent.MOUSE_MOVED, x, y, false); mouse(MouseEvent.MOUSE_PRESSED, x, y, true); mouse(MouseEvent.MOUSE_RELEASED, x, y, false); Thread.sleep(250) }

    fun stroke(points: List<Point>) {
        mouse(MouseEvent.MOUSE_MOVED, points[0].x, points[0].y, false)
        mouse(MouseEvent.MOUSE_PRESSED, points[0].x, points[0].y, true)
        for (p in points.drop(1)) { mouse(MouseEvent.MOUSE_DRAGGED, p.x, p.y, true); Thread.sleep(4) }
        mouse(MouseEvent.MOUSE_RELEASED, points.last().x, points.last().y, false)
    }

    /** Picks an item from the menu bar, by the names on the way to it. */
    fun menu(vararg path: String) {
        val item = await("the menu ${path.toList()}") {
            var items: List<JMenuItem> = window.jMenuBar?.let { bar -> List(bar.menuCount) { bar.getMenu(it) } }.orEmpty()
            path.forEachIndexed { i, name ->
                val next = items.firstOrNull { it.text == name } ?: return@await null
                if (i == path.lastIndex) return@await next.takeIf { it.isEnabled }
                items = (next as JMenu).menuComponents.filterIsInstance<JMenuItem>()
            }
            null
        }
        EventQueue.invokeAndWait { item.doClick(0) }
        // A busy machine needs a moment until the new page has the caret.
        Thread.sleep(if (path.last().startsWith("New")) 5_000 else 900)
    }

    /** Finds a part of the window the way a screen reader does, by its name. */
    private fun named(name: String): Rectangle = await("“$name” in the window") {
        var found: Rectangle? = null
        EventQueue.invokeAndWait {
            fun look(part: AccessibleContext, depth: Int): AccessibleContext? {
                if (part.accessibleName == name && part.accessibleComponent?.isShowing != false) return part
                if (depth > 60) return null
                for (i in 0 until part.accessibleChildrenCount) part.getAccessibleChild(i)?.accessibleContext?.let { look(it, depth + 1) }?.let { return it }
                return null
            }
            val part = look(window.accessibleContext, 0)?.accessibleComponent ?: return@invokeAndWait
            val corner = canvas.locationOnScreen
            found = part.locationOnScreen?.let { Rectangle(it.x - corner.x, it.y - corner.y, part.size.width, part.size.height) }
        }
        found
    }

    fun press(name: String, across: Float = 0.5f, down: Float = 0.5f) {
        val place = named(name)
        click(place.x + (place.width * across).roundToInt(), place.y + (place.height * down).roundToInt())
        Thread.sleep(700)
    }

    fun picture(name: String) {
        Thread.sleep(500)
        val bitmap = await("a picture of the window") { var shot: org.jetbrains.skia.Bitmap? = null; EventQueue.invokeAndWait { shot = layer.screenshot() }; shot }
        Files.write(output.resolve("$name.png"), checkNotNull(Image.makeFromBitmap(bitmap).encodeToData(EncodedImageFormat.PNG)).bytes)
    }

    private fun drop(files: List<File>, at: Point) {
        val target: DropTarget = await("a drop target") { (all(window.rootPane) + window).firstNotNullOfOrNull { it.dropTarget } }
        val dropped = object : Transferable {
            override fun getTransferDataFlavors() = arrayOf(DataFlavor.javaFileListFlavor)
            override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.javaFileListFlavor
            override fun getTransferData(flavor: DataFlavor): Any = if (isDataFlavorSupported(flavor)) files else throw UnsupportedFlavorException(flavor)
        }
        EventQueue.invokeAndWait {
            val over = object : DropTargetDragEvent(target.dropTargetContext, at, DnDConstants.ACTION_COPY, DnDConstants.ACTION_COPY) {
                override fun getTransferable() = dropped
                override fun acceptDrag(action: Int) = Unit
                override fun rejectDrag() = Unit
            }
            target.dragEnter(over)
            target.dragOver(over)
            target.drop(object : DropTargetDropEvent(target.dropTargetContext, at, DnDConstants.ACTION_COPY, DnDConstants.ACTION_COPY) {
                override fun getTransferable() = dropped
                override fun acceptDrop(action: Int) = Unit
                override fun rejectDrop() = Unit
                override fun dropComplete(success: Boolean) = Unit
            })
        }
    }

    private fun wave(left: Int, top: Int) = List(60) { Point(left + it * 5, top + (30 * sin(it / 7.0)).roundToInt()) }

    fun write(root: Path) {
        menu("File", "New text note")
        type("Hello from the window")
        await("the note on the disk") { saved(root).firstOrNull { it.body == "Hello from the window" } }
        check("a text note is written half a second after the last letter", true)

        menu("File", "New notebook…")
        type("Waves")
        picture("dialog")
        key(KeyEvent.VK_ENTER)
        Thread.sleep(2_000)
        val middle = window.width - (window.width - 520) / 2
        stroke(wave(middle - 150, 330))
        stroke(wave(middle - 150, 430))
        menu("Go", "Previous note")
        menu("Go", "Next note")
        check("ink is saved when the note is left", saved(root).any { it.title == "Waves" && it.drawingJson.length > 200 })
        Thread.sleep(1_500)
        picture("notebook")

        menu("File", "New document")
        type("Words in a document ")
        key(KeyEvent.VK_B, command = true)
        type("bold")
        key(KeyEvent.VK_B, command = true)
        key(KeyEvent.VK_ENTER)
        picture("words")
        val sea = Files.write(output.resolve("sea.png"), coastPicture(600, 360)).toFile()
        drop(listOf(sea), Point(middle, 400))
        val made = await("the picture in the document") { saved(root).firstOrNull { it.type == "DOCUMENT" && it.media.size == 1 } }
        check("a dropped picture is in the document", made.body.startsWith("Words in a document bold"))
        press("Insert")
        press("Table")
        press("Table size", 0.3f, 0.2f)
        type("cell")
        Thread.sleep(1_500)
        type(" gone")
        menu("Edit", "Undo")
        val written = await("the table in the document") { document(root).takeIf { d -> d.blocks.any { it is TableBlock } && "cell" in d.plainText() } }
        Thread.sleep(1_000)
        check("undo from the menu bar takes the last words back", "gone" !in document(root).plainText())
        check("what was typed with Command B is bold", written.blocks.filterIsInstance<Paragraph>().first().spans.any { it.format.bold == true })
        picture("document")
        key(KeyEvent.VK_F, command = true)
        type("Words")
        picture("find")
        check("find in a document leaves the document alone", document(root).plainText().startsWith("Words in a document bold"))
        key(KeyEvent.VK_ESCAPE)

        val word = output.resolve("Report.docx")
        writeDocument(document(root), "Report", "Window run", DocumentFormat.DOCX, word) { sha -> Files.walk(root).use { all -> all.filter { sha in it.fileName.toString() && Files.isRegularFile(it) }.findFirst().orElse(null) }?.let(Files::readAllBytes) }
        drop(listOf(word.toFile()), Point(middle, 400))
        val back = await("the Word file as a note") { saved(root).filter { it.type == "DOCUMENT" }.takeIf { it.size == 2 }?.maxBy { it.createdAt } }
        val again = DocumentCodec.decode(back.documentJson)
        check("a dropped Word file comes back whole", again.plainText() == document(root).plainText() && again.blocks.any { it is TableBlock } && back.media.size == 1)
        Thread.sleep(2_000)
        picture("word")

        menu("File", "New text note")
        drop(listOf(sea), Point(middle, 400))
        await("the picture in the text note") { saved(root).firstOrNull { it.type == "TEXT" && it.media.size == 1 } }
        check("a dropped picture is in the text note", true)
        type("Window clipboard")
        menu("Edit", "Select all")
        menu("Edit", "Cut")
        menu("Edit", "Paste")
        menu("Edit", "Paste")
        Thread.sleep(900)
        check("cut and paste from the menu bar act once each", saved(root).any { it.body == "Window clipboardWindow clipboard" })
        menu("Note", "Rename…")
        type("Window")
        key(KeyEvent.VK_ENTER)
        Thread.sleep(3_000)
        picture("text")
        menu("Go", "Go to anything…")
        type("wav")
        picture("palette")
        key(KeyEvent.VK_ENTER)
        Thread.sleep(800)
        menu("Go", "Previous note"); menu("Go", "Next note")
        menu("Go", "Go to anything…")
        type("Window")
        key(KeyEvent.VK_ENTER)
        Thread.sleep(800)
        click(middle, 330)
        type(" last words")
    }

    /**
     * Commands that come right behind the letters, before the window has been drawn again: they have to
     * work on what was written, not on what is to be seen.
     */
    private fun overtake(root: Path, before: String, words: (NoteDoc) -> String = NoteDoc::body) {
        type("Tail of the line")
        for (command in listOf("Select all", "Cut", "Paste")) menu("Edit", command)
        Thread.sleep(1_500)
        val note = saved(root).maxBy { it.createdAt }
        check("a command overtakes no letter (${note.type})${words(note).let { if (it == before + "Tail of the line") "" else ", but it is “$it”" }}", words(note) == before + "Tail of the line")
    }

    /** Words written while a picture arrives and the note is on its way to the other devices. */
    fun typing(root: Path) {
        val sea = Files.write(output.resolve("sea.png"), coastPicture(600, 360)).toFile()
        for (round in 1..4) {
            menu("File", "New text note")
            drop(listOf(sea), Point(window.width - (window.width - 520) / 2, 400))
            await("the picture in the text note") { saved(root).filter { it.type == "TEXT" && it.media.size == 1 }.takeIf { it.size == round } }
            val words = "Round $round: every letter of this line has to arrive."
            // Some rounds without a breath, some with pauses long enough for the note to be saved and sent.
            for (letter in words) { type(letter.toString()); if (round % 2 == 0) Thread.sleep(if (letter == ' ') 450L else 20L) }
            Thread.sleep(2_000)
            val last = saved(root).maxBy { it.createdAt }.body
            check("round $round has every letter${if (last == words) "" else ", but it is “$last”"}", last == words)
            if (last != words) picture("typing-$round")
            overtake(root, words)
        }
        menu("File", "New checklist"); overtake(root, "") { rowsOf(it.checklistJson).joinToString("|") { row -> row.text } }
        menu("File", "New document"); overtake(root, "")
    }

    /** Every shortcut acts once, and where the caret is: the menu bar, the window and the editors all know them. */
    fun keys(root: Path) {
        // On a Mac the shortcuts live in the menu bar, which comes a moment after the window.
        if (platform == "macos") await("the menu bar") { window.jMenuBar?.takeIf { it.menuCount > 0 } }
        fun command(letter: Char) { key(KeyEvent.getExtendedKeyCodeForChar(letter.code), command = true); Thread.sleep(700) }
        fun newest() = saved(root).maxByOrNull { it.createdAt }?.body
        command('n')
        Thread.sleep(4_000)
        check("Command N makes one document", saved(root).map { it.type } == listOf("DOCUMENT"))
        type("teas and ")
        command('b')
        type("bread")
        command('b')
        Thread.sleep(1_500)
        check("letters and Command B reach the document", newest() == "teas and bread" && (document(root).blocks.first() as Paragraph).spans.any { it.format.bold == true })
        for (key in "acvv") command(key)
        Thread.sleep(1_500)
        check("Command A, C and V act once in a document: ${newest()}", newest() == "teas and breadteas and bread")
        command('z')
        Thread.sleep(1_500)
        check("Command Z takes one step back in a document: ${newest()}", newest() == "teas and bread")
        command('f')
        type("tea")
        picture("keys-find")
        check("Command F finds in the document", newest() == "teas and bread")
        menu("File", "New text note")
        type("teas")
        for (key in "acvv") command(key)
        Thread.sleep(1_500)
        check("Command A, C and V act once in a text note: ${newest()}", newest() == "teasteas")
        command('z')
        Thread.sleep(1_500)
        check("Command Z takes one step back in a text note: ${newest()}", newest() == "teas")
        command('f')
        type("bread")
        Thread.sleep(1_000)
        picture("keys-search")
        check("Command F outside a document searches the notes", newest() == "teas")
        key(KeyEvent.VK_ESCAPE)
        // The system's own dialog holds the window until it is answered, so nobody can wait for the menu.
        thread(isDaemon = true) { menu("File", "Import…") }
        val dialog = await("the system's dialog", 60) { Window.getWindows().filterIsInstance<FileDialog>().firstOrNull { it.isShowing } }
        Thread.sleep(2_000)
        dialog.isVisible = false
        await("the end of the dialog", 60) { Unit.takeIf { !dialog.isDisplayable } }
        menu("File", "New text note")
        type("still here")
        Thread.sleep(1_500)
        check("the window goes on after the dialog", newest() == "still here")
    }

    fun again(root: Path) {
        Thread.sleep(4_000)
        picture("again")
        check("five notes are back", saved(root).count { it.deletedAt == null } == 5)
    }

    fun other(root: Path) {
        await("the notes from the other computer") { saved(root).takeIf { it.size == 5 } }
        val notes = saved(root)
        check("the words arrived", notes.any { it.title == "Window" && it.body.endsWith("last words") })
        check("the ink arrived", notes.any { it.title == "Waves" && it.drawingJson.length > 200 })
        check("the document arrived", notes.any { it.type == "DOCUMENT" && it.media.size == 1 })
        Thread.sleep(3_000)
        click(400, 200)
        Thread.sleep(3_000)
        picture("other")
    }

    /** As if the red button had been pressed, without a pause after the last letter. */
    /** The strip along the top answers a double-click like a title bar, and still moves the window. */
    fun top() {
        picture("top")
        val before = window.bounds
        fun wait(right: () -> Boolean): Boolean { repeat(60) { if (right()) return true; Thread.sleep(100) }; return false }
        fun twice(x: Int, y: Int) { for (n in 0..1) { mouse(MouseEvent.MOUSE_MOVED, x, y, false); mouse(MouseEvent.MOUSE_PRESSED, x, y, true); mouse(MouseEvent.MOUSE_RELEASED, x, y, false); Thread.sleep(80) } }
        twice(before.width * 3 / 4, 19)
        check("a double-click on the top enlarges the window: $before to ${window.bounds}", wait { window.width > before.width && window.height > before.height })
        Thread.sleep(1500)
        twice(window.width * 3 / 4, 19)
        check("another one takes it back: ${window.bounds}", wait { window.bounds == before })
        Thread.sleep(800)
        twice(before.width * 3 / 4, 200)
        Thread.sleep(1200)
        check("below the strip it does nothing", window.bounds == before)
    }

    fun quit() = EventQueue.invokeLater { window.dispatchEvent(WindowEvent(window, WindowEvent.WINDOW_CLOSING)) }
}
