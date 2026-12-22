package com.example.fucknotes.document.ui.toolbar

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.fucknotes.document.ui.DocumentCommand
import com.example.fucknotes.document.ui.DocumentController
import com.example.fucknotes.document.ui.DocumentHost

internal enum class Tab(val title: String) {
    HOME("Home"), INSERT("Insert"), LAYOUT("Layout"), REVIEW("Review"), TABLE("Table"), PICTURE("Picture")
}

internal enum class EditorWidth { PHONE, TABLET, WIDE }

/** A menu, dialog or sheet. Which of the three it becomes depends on the window and on the anchor. */
internal class Popover(
    val id: String,
    val title: String,
    /** The control it hangs from. Without one it is a dialog in the middle. */
    val anchor: LayoutCoordinates?,
    val width: Dp = 260.dp,
    /** Set by the overlay once the menu is placed, to tell a click inside from one outside. */
    var bounds: Rect = Rect.Zero,
    val content: @Composable () -> Unit,
) {
    fun anchorBounds(): Rect? = anchor?.takeIf { it.isAttached }?.boundsInWindow()
}

internal class Tip(val text: String, val shortcut: String?, val anchor: LayoutCoordinates)

/** What is open around the page. The document's own state stays in the [DocumentController]. */
@Stable
internal class EditorUi(val controller: DocumentController, val host: DocumentHost) {
    var width by mutableStateOf(EditorWidth.WIDE)
    private var lastTab by mutableStateOf(Tab.HOME)
    private var pictureTab by mutableStateOf(true)

    /** A contextual tab holds only while its object is selected, then the one before it returns. */
    var tab: Tab
        get() = when {
            controller.selection.image != null && pictureTab -> Tab.PICTURE
            lastTab == Tab.TABLE && controller.selection.table == null -> Tab.HOME
            else -> lastTab
        }
        set(value) {
            pictureTab = value == Tab.PICTURE
            if (value != Tab.PICTURE) lastTab = value
        }

    val tabs: List<Tab>
        get() = Tab.entries.filter {
            when (it) {
                Tab.TABLE -> controller.selection.table != null
                Tab.PICTURE -> controller.selection.image != null
                else -> true
            }
        }

    /** Selecting the next picture shows its tools again, even if the last one's were put away. */
    fun pictureChanged() { pictureTab = true }

    var outline by mutableStateOf(false)
    var comments by mutableStateOf(false)
    var find by mutableStateOf(false)
    var replace by mutableStateOf(false)
    var focus by mutableStateOf(false)
    var tip by mutableStateOf<Tip?>(null)
    val popovers = mutableStateListOf<Popover>()

    /** Takes over a number that is still being typed. A button does this first, since a click does not move the focus. */
    var takeTyped: (() -> Unit)? = null

    fun run(command: DocumentCommand) {
        controller.perform(command)
        controller.focusPage()
    }

    /** Runs a command chosen in a menu, and closes the menu. */
    fun choose(command: DocumentCommand) {
        popovers.clear()
        run(command)
    }

    fun open(popover: Popover) {
        tip = null
        popovers.removeAll { it.id == popover.id }
        popovers.add(popover)
    }

    fun closeAll() {
        popovers.clear()
        controller.focusPage()
    }

    fun closeTop() {
        popovers.removeLastOrNull()
        if (popovers.isEmpty()) controller.focusPage()
    }

    fun openFind(withReplace: Boolean) {
        popovers.clear()
        find = true
        replace = replace || withReplace
    }

    fun closeFind() {
        find = false
        replace = false
        controller.perform(DocumentCommand.Find(""))
        controller.focusPage()
    }

    /** One step back out of whatever is open. False when nothing was. */
    fun back(): Boolean {
        when {
            popovers.isNotEmpty() -> closeTop()
            find -> closeFind()
            focus -> { focus = false; controller.focusPage() }
            width != EditorWidth.WIDE && comments -> { comments = false; controller.focusPage() }
            width != EditorWidth.WIDE && outline -> { outline = false; controller.focusPage() }
            else -> return false
        }
        return true
    }

    val canGoBack: Boolean
        get() = popovers.isNotEmpty() || find || focus || (width != EditorWidth.WIDE && (comments || outline))
}

internal val LocalEditorUi = staticCompositionLocalOf<EditorUi> { error("No editor") }

/** What was used last, kept while the app runs so that it carries over from one document to the next. */
internal object Recents {
    val fonts = mutableStateListOf<String>()
    val colors = mutableStateListOf<Int>()
    val symbols = mutableStateListOf<String>()
    /** What a tap on the colour buttons applies without opening the menu. */
    var textColor by mutableStateOf(0xFFC00000.toInt())
    var highlight by mutableStateOf(0xFFFFF176.toInt())

    fun font(name: String) = push(fonts, name, 5)
    fun color(argb: Int) = push(colors, argb, 10)
    fun symbol(text: String) = push(symbols, text, 16)

    private fun <T> push(list: MutableList<T>, item: T, limit: Int) {
        list.remove(item)
        list.add(0, item)
        while (list.size > limit) list.removeAt(list.lastIndex)
    }
}
