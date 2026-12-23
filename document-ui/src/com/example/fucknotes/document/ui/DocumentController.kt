package com.example.fucknotes.document.ui

import androidx.compose.runtime.Stable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontFamily
import com.example.fucknotes.document.Align
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.ListItem
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.NamedStyle
import com.example.fucknotes.document.PageSetup
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphBorder
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.TableBlock

// This source folder is compiled into both the Android app and the desktop app. Use only
// androidx.compose APIs that exist in Compose 1.9 (Android's BOM) and in Compose Desktop 1.13,
// kotlinx libraries and :document. Anything a platform does its own way goes through DocumentHost.

/**
 * An open document: what the page draws, what the toolbar shows, and the one way to change it.
 *
 * Properties are snapshot state, read on the main thread. The toolbar knows nothing but this
 * interface, and the page knows nothing about the toolbar.
 */
@Stable
interface DocumentController {
    val document: RichDocument
    /** What the selection has in common, or what the next typed character gets. */
    val selection: SelectionInfo
    val canUndo: Boolean
    val canRedo: Boolean
    val stats: DocumentStats
    val zoom: Float
    val find: FindState
    /** Paragraphs with a heading style, in order. */
    val outline: List<OutlineItem>
    val readOnly: Boolean

    fun perform(command: DocumentCommand)
    /** Scrolls a block into view and puts the caret at its start. */
    fun goTo(blockId: String)
    fun setZoom(zoom: Float)
    /** Gives the page the keyboard back after a menu or a dialog. */
    fun focusPage()

    /** Something a shortcut or a click on the page asks the toolbar to open; null when there is nothing. */
    val request: PageRequest? get() = null
    /** Says that [request] was taken up, so that the same can be asked for again. */
    fun requestHandled() {}
}

sealed interface PageRequest {
    /** Ctrl or Cmd+K: the address of the selection, or of the link at the caret. */
    data class Link(val address: String?, val text: String) : PageRequest
    data class Find(val replace: Boolean) : PageRequest
    data object Comment : PageRequest
    /** Null asks for a new one; otherwise the selected one, which `InsertEquation` then replaces. */
    data class Equation(val latex: String?) : PageRequest
}

data class DocumentStats(val words: Int = 0, val characters: Int = 0, val pages: Int = 1, val currentPage: Int = 1, val selectedWords: Int = 0)
data class OutlineItem(val blockId: String, val level: Int, val text: String, val page: Int)
data class FindState(val query: String = "", val matchCase: Boolean = false, val wholeWord: Boolean = false, val matches: Int = 0, val current: Int = -1)

data class SelectionInfo(
    /** Resolved through the styles. A property the selection does not agree on is null. */
    val char: CharFormat = CharFormat(),
    val paragraph: ParagraphFormat = ParagraphFormat(),
    val collapsed: Boolean = true,
    val text: String = "",
    /** The table the caret is in, with its cell. */
    val table: TablePosition? = null,
    /** The picture selected as an object. */
    val image: ImageBlock? = null,
    /** Set while a format painter waits for its target. */
    val painting: Boolean = false,
    /** The caret is in the header or the footer, not in the body. */
    val area: Area = Area.BODY,
) {
    enum class Area { BODY, HEADER, FOOTER, FOOTNOTE }
}

data class TablePosition(val table: TableBlock, val row: Int, val column: Int)

/** Everything a user can do to a document. Each is one step of undo; typing is grouped by the word. */
sealed interface DocumentCommand {
    data object Undo : DocumentCommand
    data object Redo : DocumentCommand
    data object SelectAll : DocumentCommand
    data object Cut : DocumentCommand
    data object Copy : DocumentCommand
    data class Paste(val plain: Boolean = false) : DocumentCommand
    data class InsertText(val text: String) : DocumentCommand
    data object Delete : DocumentCommand

    data object ToggleBold : DocumentCommand
    data object ToggleItalic : DocumentCommand
    data object ToggleUnderline : DocumentCommand
    data object ToggleStrike : DocumentCommand
    /** Lays the stated properties over the selection. */
    data class Format(val char: CharFormat) : DocumentCommand
    /** Takes a colour back to the style's: null fields mean nothing in [Format]. */
    data class ClearColor(val highlight: Boolean) : DocumentCommand
    data object ClearFormatting : DocumentCommand
    /** +1 or -1 step on Word's size ladder. */
    data class StepSize(val by: Int) : DocumentCommand
    data class ChangeCase(val to: TextCase) : DocumentCommand
    data class PaintFormat(val sticky: Boolean = false) : DocumentCommand

    data class ApplyStyle(val name: String) : DocumentCommand
    data class DefineStyle(val style: NamedStyle) : DocumentCommand
    data class SetAlign(val align: Align) : DocumentCommand
    /** Lays the stated properties over the selected paragraphs; the style name in it is ignored. */
    data class FormatParagraph(val format: ParagraphFormat) : DocumentCommand
    data class SetBorder(val border: ParagraphBorder?) : DocumentCommand
    data class SetShading(val color: Int?) : DocumentCommand
    /** The same kind and marker again takes the list away. */
    data class ToggleList(val kind: ListKind, val marker: String? = null) : DocumentCommand
    data class SetList(val item: ListItem?) : DocumentCommand
    /** List level inside a list, otherwise the paragraph indent. */
    data class Indent(val by: Int) : DocumentCommand
    data class SortParagraphs(val descending: Boolean) : DocumentCommand

    data class InsertTable(val rows: Int, val columns: Int) : DocumentCommand
    data class EditTable(val edit: TableEdit) : DocumentCommand
    data class ShadeCells(val color: Int?) : DocumentCommand
    data class InsertImage(val sha256: String, val extension: String, val pixelWidth: Int, val pixelHeight: Int) : DocumentCommand
    /** Same id as an existing picture. */
    data class UpdateImage(val image: ImageBlock) : DocumentCommand
    data class SetLink(val address: String?, val text: String? = null) : DocumentCommand
    data class InsertEquation(val latex: String) : DocumentCommand
    data class InsertFootnote(val text: String = "") : DocumentCommand
    data class AddComment(val text: String) : DocumentCommand
    data class ResolveComment(val id: String, val delete: Boolean = false) : DocumentCommand
    data object InsertPageBreak : DocumentCommand
    data object InsertDivider : DocumentCommand
    /** Makes the selected paragraphs a block of code, or begins one at the caret; in code it takes the block away. */
    data object ToggleCode : DocumentCommand
    /** An id of `CodeLanguages`, or null to work it out from the code. [line] is a paragraph of the block, or else the caret's. */
    data class SetCodeLanguage(val language: String?, val line: String? = null) : DocumentCommand
    /** Copies a whole block as plain text. */
    data class CopyCode(val line: String? = null) : DocumentCommand
    data object InsertContents : DocumentCommand
    data object InsertDate : DocumentCommand
    data class SetPage(val setup: PageSetup) : DocumentCommand
    data class SetHeaderFooter(val header: List<Paragraph>? = null, val footer: List<Paragraph>? = null) : DocumentCommand
    data class EditArea(val area: SelectionInfo.Area) : DocumentCommand

    data class Find(val query: String, val matchCase: Boolean = false, val wholeWord: Boolean = false) : DocumentCommand
    data class FindNext(val backwards: Boolean = false) : DocumentCommand
    data class Replace(val with: String, val all: Boolean = false) : DocumentCommand
}

enum class TextCase { SENTENCE, LOWER, UPPER, TITLE, TOGGLE }
enum class TableEdit {
    ROW_ABOVE, ROW_BELOW, COLUMN_BEFORE, COLUMN_AFTER, DELETE_ROW, DELETE_COLUMN, DELETE_TABLE,
    MERGE_CELLS, SPLIT_CELL, TOGGLE_HEADER_ROW, EVEN_COLUMNS, BORDERS_ON, BORDERS_OFF, FIT_PAGE,
}

/** What the editor needs from the app and the platform around it. */
interface DocumentHost {
    /** The picture, no larger than needed for [maxPixels] on its long side; null while it is missing. */
    suspend fun loadImage(sha256: String, extension: String, maxPixels: Int): ImageBitmap?
    /** Lets the user choose pictures, stores their bytes, and hands each one back. */
    fun pickImages(onPicked: (DocumentCommand.InsertImage) -> Unit)
    /** Null where there is no camera. */
    val takePhoto: ((onTaken: (DocumentCommand.InsertImage) -> Unit) -> Unit)?
    fun openLink(address: String)
    /** The last thing copied, in the richest form the platform has. */
    suspend fun readClipboard(): ClipboardContent?
    suspend fun writeClipboard(content: ClipboardContent)
    val fonts: DocumentFonts
    /** Keeps a picture that came with pasted web content, under the name the document uses for it. False when it could not. */
    suspend fun storeImage(sha256: String, extension: String, bytes: ByteArray): Boolean = false
    /** The document's title, for the TITLE field. */
    val title: String
    val author: String
    /** Command on a Mac, Control elsewhere. */
    val isMac: Boolean
}

data class ClipboardContent(
    val text: String = "",
    val html: String? = null,
    /** Blocks copied from one of our own documents, as `DocumentCodec` JSON. */
    val document: String? = null,
    val image: DocumentCommand.InsertImage? = null,
)

interface DocumentFonts {
    /** Names for the font menu, bundled families first. */
    val families: List<String>
    /** The nearest family there is; Word's own names map to their metric-compatible twins. */
    fun family(name: String): FontFamily
}
