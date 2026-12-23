package com.example.fucknotes.document.ui.engine

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import com.example.fucknotes.document.Align
import com.example.fucknotes.document.BuiltInStyles
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.Script
import com.example.fucknotes.document.edit.Cases
import com.example.fucknotes.document.edit.Container
import com.example.fucknotes.document.edit.DocSelection
import com.example.fucknotes.document.edit.EditKind
import com.example.fucknotes.document.edit.Step
import com.example.fucknotes.document.edit.indentCode
import com.example.fucknotes.document.edit.insertLineBreak
import com.example.fucknotes.document.edit.insertText
import com.example.fucknotes.document.edit.locate
import com.example.fucknotes.document.edit.moved
import com.example.fucknotes.document.edit.nextCell
import com.example.fucknotes.document.edit.toggleScript
import com.example.fucknotes.document.ui.DocumentCommand
import com.example.fucknotes.document.ui.PageRequest
import com.example.fucknotes.document.ui.SelectionInfo
import com.example.fucknotes.document.ui.TextCase

/** The keys of Word on Windows and on the Mac. True when the key was used. */
internal class Shortcuts(private val editing: Editing) {
    private val isMac = editing.host.isMac

    /** [composing] keys belong to the keyboard until it is done with them. */
    fun handle(event: KeyEvent, composing: Boolean, pageHeight: Float): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val shift = event.isShiftPressed
        val alt = event.isAltPressed
        val main = if (isMac) event.isMetaPressed else event.isCtrlPressed
        val key = event.key
        if (composing) return false
        // The Windows key and, on a Mac, Control are for the system, but for the few of Word's own.
        if (isMac && event.isCtrlPressed && !main) return control(key, shift, alt)
        if (!isMac && event.isMetaPressed) return false
        return move(key, shift, alt, main, pageHeight) || edit(key, shift, alt, main) || main && command(key, shift, alt) || !main && function(key, shift, alt)
    }

    private fun move(key: Key, shift: Boolean, alt: Boolean, main: Boolean, pageHeight: Float): Boolean {
        val word = if (isMac) alt else main
        val ahead = when {
            !word -> Step.CHARACTER
            isMac -> Step.WORD_END
            else -> Step.WORD
        }
        when (key) {
            Key.DirectionLeft -> if (isMac && main) editing.moveToLineEdge(false, shift) else if (!isMac && alt) return false else editing.select(editing.state.moved(false, if (word) Step.WORD else Step.CHARACTER, shift))
            Key.DirectionRight -> if (isMac && main) editing.moveToLineEdge(true, shift) else if (!isMac && alt) return false else editing.select(editing.state.moved(true, ahead, shift))
            Key.DirectionUp -> if (isMac && main) editing.moveToDocumentEdge(false, shift) else if (word) editing.moveByParagraph(false, shift) else editing.moveVertically(false, shift)
            Key.DirectionDown -> if (isMac && main) editing.moveToDocumentEdge(true, shift) else if (word) editing.moveByParagraph(true, shift) else editing.moveVertically(true, shift)
            Key.MoveHome -> if (main) editing.moveToDocumentEdge(false, shift) else editing.moveToLineEdge(false, shift)
            Key.MoveEnd -> if (main) editing.moveToDocumentEdge(true, shift) else editing.moveToLineEdge(true, shift)
            Key.PageUp -> editing.moveVertically(false, shift, pageHeight)
            Key.PageDown -> editing.moveVertically(true, shift, pageHeight)
            else -> return false
        }
        return true
    }

    private fun edit(key: Key, shift: Boolean, alt: Boolean, main: Boolean): Boolean {
        val word = if (isMac) alt else main
        when (key) {
            Key.Backspace -> if (isMac && main) editing.eraseToLineStart() else if (!isMac && alt) editing.perform(if (shift) DocumentCommand.Redo else DocumentCommand.Undo) else editing.erase(false, word)
            Key.Delete -> if (shift && !isMac) editing.perform(DocumentCommand.Cut) else editing.erase(true, word)
            Key.Insert -> if (shift) editing.perform(DocumentCommand.Paste()) else if (main) editing.perform(DocumentCommand.Copy) else return false
            Key.Enter, Key.NumPadEnter -> when {
                main -> if (!editing.leaveCode()) editing.perform(DocumentCommand.InsertPageBreak)
                // Every line of code is a line of its own already.
                shift && !editing.inCode -> if (!editing.readOnly) editing.commit(editing.state.insertLineBreak(), EditKind.TYPING)
                else -> editing.enter()
            }
            Key.Tab -> if (main || alt) return false else tab(!shift)
            Key.Escape -> escape()
            else -> return false
        }
        return true
    }

    private fun tab(forward: Boolean) {
        if (editing.readOnly) return
        val state = editing.state
        val at = state.document.locate(state.caret.block) ?: return
        val paragraph = at.block as? Paragraph
        when {
            at.container is Container.Cell -> state.nextCell(forward).let { if (it.document === state.document) editing.select(it) else editing.commit(it) }
            editing.inCode && forward && state.selection.collapsed -> editing.commit(state.indentCode(1), EditKind.TYPING)
            // In a list it changes the level from anywhere in the item, and the indent of whole paragraphs.
            paragraph?.format?.list != null || !state.selection.collapsed && state.selection.anchor.block != state.caret.block || !forward || editing.inCode -> editing.perform(DocumentCommand.Indent(if (forward) 1 else -1))
            else -> editing.commit(state.insertText("\t"), EditKind.TYPING)
        }
    }

    private fun escape() {
        when {
            editing.painted != null -> editing.stopPainting()
            editing.offer != null -> editing.offer = null
            !editing.state.selection.collapsed -> editing.state.let { s ->
                val at = s.document.locate(s.caret.block) ?: return
                if (at.block is Paragraph) editing.select(DocSelection(s.caret)) else editing.select(s.moved(forward = true))
            }
            editing.area != SelectionInfo.Area.BODY -> editing.editArea(SelectionInfo.Area.BODY, editing.marginPage)
        }
    }

    private fun command(key: Key, shift: Boolean, alt: Boolean): Boolean {
        val s = editing.state
        fun run(command: DocumentCommand) { editing.perform(command) }
        if (alt) {
            when (key) {
                Key.One, Key.Two, Key.Three -> run(DocumentCommand.ApplyStyle("Heading ${digit(key)}"))
                Key.Zero -> run(DocumentCommand.ApplyStyle(BuiltInStyles.NORMAL))
                Key.Eight -> run(DocumentCommand.ToggleCode)
                Key.C -> editing.copyFormat()
                Key.V -> editing.pasteFormat()
                Key.F -> run(DocumentCommand.InsertFootnote())
                Key.M -> if (isMac) return false else editing.ask(PageRequest.Comment)
                Key.A -> if (isMac) editing.ask(PageRequest.Comment) else return false
                else -> return false
            }
            return true
        }
        when (key) {
            Key.B -> run(DocumentCommand.ToggleBold)
            Key.I -> run(DocumentCommand.ToggleItalic)
            Key.U -> run(DocumentCommand.ToggleUnderline)
            Key.X -> run(if (shift) DocumentCommand.ToggleStrike else DocumentCommand.Cut)
            Key.C -> if (shift) editing.copyFormat() else run(DocumentCommand.Copy)
            Key.V -> run(DocumentCommand.Paste(plain = shift))
            Key.Z -> run(if (shift) DocumentCommand.Redo else DocumentCommand.Undo)
            Key.Y -> run(DocumentCommand.Redo)
            Key.A -> run(DocumentCommand.SelectAll)
            Key.K -> editing.askForLink()
            Key.F -> editing.ask(PageRequest.Find(replace = false))
            Key.H -> if (isMac) return false else editing.ask(PageRequest.Find(replace = true))
            Key.G -> run(DocumentCommand.FindNext(backwards = shift))
            Key.E -> run(DocumentCommand.SetAlign(Align.CENTER))
            Key.L -> run(if (shift) DocumentCommand.ToggleList(ListKind.BULLET) else DocumentCommand.SetAlign(Align.START))
            Key.R -> run(DocumentCommand.SetAlign(Align.END))
            Key.J -> run(DocumentCommand.SetAlign(Align.JUSTIFY))
            Key.M -> if (isMac && !shift) return false else run(DocumentCommand.Indent(if (shift) -1 else 1))
            Key.N -> if (shift) run(DocumentCommand.ApplyStyle(BuiltInStyles.NORMAL)) else return false
            Key.Seven -> if (shift) run(DocumentCommand.ToggleList(ListKind.NUMBER)) else return false
            Key.Eight -> if (shift) run(DocumentCommand.ToggleList(ListKind.BULLET)) else return false
            Key.One, Key.Two, Key.Five -> if (shift) return false else run(DocumentCommand.FormatParagraph(ParagraphFormat(lineSpacing = if (key == Key.One) 1f else if (key == Key.Two) 2f else 1.5f)))
            Key.Period -> if (shift) run(DocumentCommand.StepSize(1)) else return false
            Key.Comma -> if (shift) run(DocumentCommand.StepSize(-1)) else return false
            Key.RightBracket -> run(DocumentCommand.StepSize(1))
            Key.LeftBracket -> run(DocumentCommand.StepSize(-1))
            Key.Minus -> if (shift) editing.commit(s.toggleScript(Script.SUB)) else editing.setZoom(editing.zoom / 1.1f)
            Key.Equals, Key.Plus -> if (shift) editing.commit(s.toggleScript(Script.SUPER)) else editing.setZoom(editing.zoom * 1.1f)
            Key.Zero -> editing.setZoom(1f)
            Key.Spacebar -> if (isMac) return false else run(DocumentCommand.ClearFormatting)
            else -> return false
        }
        return true
    }

    private fun digit(key: Key) = when (key) { Key.One -> 1; Key.Two -> 2; else -> 3 }

    /** Control on a Mac: three of Word's own, and the rest left to the system. */
    private fun control(key: Key, shift: Boolean, alt: Boolean): Boolean {
        when {
            alt -> return false
            key == Key.H -> editing.ask(PageRequest.Find(replace = true))
            key == Key.Equals -> editing.ask(PageRequest.Equation(null))
            key == Key.M && shift -> editing.perform(DocumentCommand.Indent(1))
            else -> return false
        }
        return true
    }

    private fun function(key: Key, shift: Boolean, alt: Boolean): Boolean {
        when {
            key == Key.Equals && alt && !isMac -> editing.ask(PageRequest.Equation(null))
            key == Key.F3 && shift -> cycleCase()
            else -> return false
        }
        return true
    }

    /** Shift+F3: small, capitals, First Letters, and around again. */
    private fun cycleCase() {
        val text = editing.selection.text
        val next = when {
            text.isNotEmpty() && text == Cases.upper(text) && text != Cases.lower(text) -> TextCase.LOWER
            text == Cases.lower(text) -> TextCase.TITLE
            else -> TextCase.UPPER
        }
        editing.perform(DocumentCommand.ChangeCase(next))
    }
}
