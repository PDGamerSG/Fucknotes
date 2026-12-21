package com.example.fucknotes.desktop.document.toolbar

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import com.example.fucknotes.document.Align
import com.example.fucknotes.document.BuiltInStyles
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ImageWrap
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.ParagraphBorder
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.ui.DocumentCommand
import com.example.fucknotes.document.ui.PageRequest
import com.example.fucknotes.document.ui.TableEdit
import com.example.fucknotes.document.ui.toolbar.Tab
import com.example.fucknotes.document.ui.toolbar.tools
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class ToolbarTest {
    private fun Stage.named(name: String) = test.onNode(hasContentDescription(name))
    private fun Stage.press(name: String) = test.onAllNodes(hasContentDescription(name)).onFirst().performClick().also { test.waitForIdle() }
    private fun Stage.pressText(name: String) = test.onNode(hasText(name)).performClick().also { test.waitForIdle() }
    private fun Stage.field(name: String) = test.onNode(hasContentDescription(name) and hasSetTextAction())
    private fun Stage.keys(block: androidx.compose.ui.test.KeyInjectionScope.() -> Unit) = test.onRoot().performKeyInput(block).also { test.waitForIdle() }

    /** Every plain button of every tab: it must do something, give the page its keyboard back and leave the selection alone. */
    @Test fun everyButtonActsAndGivesTheFocusBack() = stage(1500) {
        for (tab in Tab.entries) {
            for (tool in ui.tools(tab, touch = false).filter { it.action != null }) {
                controller.select(when (tab) { Tab.TABLE -> READINGS; Tab.PICTURE -> PHOTO; else -> INTRO }, 0, if (tab == Tab.TABLE || tab == Tab.PICTURE) 0 else 5)
                // Beside text a picture has no place of its own to align.
                controller.selection.image?.let { controller.perform(DocumentCommand.UpdateImage(it.copy(wrap = ImageWrap.BLOCK))) }
                ui.tab = tab
                test.waitForIdle()
                val before = controller.log.size
                val focused = controller.focused
                val state = listOf(ui.outline, ui.comments, ui.find, ui.replace, ui.focus)
                press(tool.label)
                assertTrue("$tab ${tool.label} did nothing", controller.log.size > before || state != listOf(ui.outline, ui.comments, ui.find, ui.replace, ui.focus))
                if (!ui.find) assertTrue("${tool.label} kept the focus", controller.focused > focused)
                if (tab == Tab.HOME) assertEquals(tool.label, "Water", controller.selection.text)
                ui.focus = false; ui.outline = false; ui.comments = false; if (ui.find) ui.closeFind()
            }
        }
    }

    /** Whatever the width, no control may stick out of the window or lie half under another. */
    @Test fun nothingIsClippedAtAnyWidth() {
        for (touch in listOf(true, false)) for (width in listOf(600, 660, 744, 780, 834, 899, 900, 1024, 1165, 1280, 1500, 1920)) stage(width, 300, touch = touch) {
            for (tab in Tab.entries) {
                controller.select(when (tab) { Tab.TABLE -> READINGS; Tab.PICTURE -> PHOTO; else -> INTRO })
                ui.tab = tab
                test.waitForIdle()
                val nodes = test.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes().filter { it.size.width > 0 }
                val bounds = nodes.map { it.name() to Rect(it.positionInRoot.x, it.positionInRoot.y, it.positionInRoot.x + it.size.width, it.positionInRoot.y + it.size.height) }
                for ((name, box) in bounds) assertTrue("$tab at $width: $name $box", box.left >= 0 && box.right <= width * 2 + 0.5f)
                for ((i, a) in bounds.withIndex()) for (b in bounds.drop(i + 1)) {
                    val over = a.second.intersect(b.second)
                    val nested = over == a.second || over == b.second
                    assertTrue("$tab at $width: ${a.first} lies over ${b.first}", nested || over.width <= 1f || over.height <= 1f)
                }
            }
        }
    }

    private fun SemanticsNode.name() = config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull() ?: config.getOrNull(SemanticsProperties.Text)?.joinToString() ?: "?"

    @Test fun toolsThatDoNotFitAreInTheMoreMenu() = stage(780, touch = true) {
        assertTrue(test.onAllNodes(hasContentDescription("Sort paragraphs")).fetchSemanticsNodes().isEmpty())
        press("More tools")
        press("Sort paragraphs"); pressText("Sort Z to A")
        assertEquals(DocumentCommand.SortParagraphs(true), controller.log.last())
        assertTrue(ui.popovers.isEmpty())
    }

    @Test fun stylesAreAppliedChangedAndAdded() = stage(1500) {
        press("Style: Normal"); pressText("Heading 2")
        assertEquals(DocumentCommand.ApplyStyle("Heading 2"), controller.log.last())
        press("Style: Heading 2"); press("Edit Heading 2"); press("Bold style"); field("Style size").performTextReplacement("21"); pressText("Save")
        val style = (controller.log.last() as DocumentCommand.DefineStyle).style
        assertEquals("Heading 2", style.name); assertEquals(true, style.char.bold); assertEquals(21f, style.char.size); assertEquals(2, style.outline)
        press("Style: Heading 2"); pressText("New style from selection…"); field("Style name").performTextInput("Lead"); pressText("Add")
        assertEquals(DocumentCommand.ApplyStyle("Lead"), controller.log.last())
        assertEquals("Lead", controller.document.styles.getValue("Lead").paragraph.style)
        press("Style: Lead"); pressText("Update Lead to match")
        assertEquals("Lead", (controller.log.last() as DocumentCommand.DefineStyle).style.name)
    }

    @Test fun fontsAreFoundByNameAndRemembered() = stage(1500) {
        press("Font: Carlito"); field("Search fonts").performTextInput("lib"); test.waitForIdle()
        field("Search fonts").performKeyInput { pressKey(Key.Enter) }; test.waitForIdle()
        assertEquals(DocumentCommand.Format(CharFormat(font = "Libre Baskerville")), controller.log.last())
        assertTrue(ui.popovers.isEmpty())
        press("Font: Libre Baskerville"); test.onNodeWithText("Recent").assertIsDisplayed()
    }

    @Test fun aDocumentsOwnFontNameIsKept() = stage(1500) {
        controller.perform(DocumentCommand.Format(CharFormat(font = "Calibri"))); test.waitForIdle()
        press("Font: Calibri")
        test.onNodeWithText("shown as Carlito").assertIsDisplayed()
    }

    @Test fun sizesAreTypedSteppedAndPicked() = stage(1500) {
        field("Font size").performClick(); test.waitForIdle()
        field("Font size").performTextReplacement("13,5"); field("Font size").performKeyInput { pressKey(Key.Enter) }; test.waitForIdle()
        assertEquals(DocumentCommand.Format(CharFormat(size = 13.5f)), controller.log.last())
        press("More Font size"); assertEquals(DocumentCommand.StepSize(1), controller.log.last())
        ui.closeAll(); field("Font size").performClick(); test.waitForIdle(); pressText("24")
        assertEquals(DocumentCommand.Format(CharFormat(size = 24f)), controller.log.last())
    }

    @Test fun coloursAreAppliedRememberedAndTakenBack() = stage(1500) {
        press("Text colour options"); press("Teal blue")
        assertEquals(DocumentCommand.Format(CharFormat(color = 0xFF156082.toInt())), controller.log.last())
        controller.select(INTRO, 6, 12); press("Text colour")
        assertEquals("the button repeats the last one", DocumentCommand.Format(CharFormat(color = 0xFF156082.toInt())), controller.log.last())
        press("Text colour options"); pressText("Custom colour…"); field("Hex colour").performTextReplacement("#12ab34"); pressText("Use")
        assertEquals(DocumentCommand.Format(CharFormat(color = 0xFF12AB34.toInt())), controller.log.last())
        press("Highlight options"); pressText("No highlight")
        assertEquals(DocumentCommand.ClearColor(highlight = true), controller.log.last())
    }

    @Test fun listsBordersAndSpacing() = stage(1500) {
        press("Numbering options"); press("Numbers a."); assertEquals(DocumentCommand.ToggleList(ListKind.NUMBER, "a."), controller.log.last())
        press("Numbering options"); field("Start at").performTextReplacement("4"); field("Start at").performKeyInput { pressKey(Key.Enter) }; test.waitForIdle()
        assertEquals(4, (controller.log.last() as DocumentCommand.SetList).item?.startAt); ui.closeAll(); test.waitForIdle()
        press("Line spacing"); pressText("1.5"); assertEquals(DocumentCommand.FormatParagraph(ParagraphFormat(lineSpacing = 1.5f)), controller.log.last())
        press("Borders and shading"); press("Box")
        assertEquals(DocumentCommand.SetBorder(ParagraphBorder(0xFF000000.toInt(), 0.75f, true, true, true, true)), controller.log.last())
        press("No border"); assertEquals(DocumentCommand.SetBorder(null), controller.log.last())
    }

    @Test fun insertsWhatIsAskedFor() = stage(1500) {
        ui.tab = Tab.INSERT; test.waitForIdle()
        press("Table")
        named("Table size").performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(width * 0.3f, height * 0.2f)); press(); release() }; test.waitForIdle()
        assertEquals(DocumentCommand.InsertTable(2, 3), controller.log.last())
        assertEquals("the table's own tab is offered", true, Tab.TABLE in ui.tabs)
        controller.select(INTRO, 0, 5); test.waitForIdle()
        press("Link"); field("Web address, e-mail or heading").performTextInput("example.com"); pressText("Add link")
        assertEquals(DocumentCommand.SetLink("https://example.com"), controller.log.last())
        press("Link"); pressText("Open"); assertEquals(listOf("https://example.com"), host.opened)
        press("Equation"); field("LaTeX source").performTextInput("x"); press("\\sqrt{}"); field("LaTeX source").performKeyInput { withKeyDown(Key.MetaLeft) { pressKey(Key.Enter) } }; test.waitForIdle()
        assertEquals(DocumentCommand.InsertEquation("x\\sqrt{}"), controller.log.last())
        press("Symbol"); press("Insert ₹"); assertEquals(DocumentCommand.InsertText("₹"), controller.log.last()); ui.closeAll(); test.waitForIdle()
        press("Comment"); field("Write a comment").performTextInput("Look again"); test.onNode(hasText("Comment") and !hasContentDescription("Comment")).performClick(); test.waitForIdle()
        assertEquals(DocumentCommand.AddComment("Look again"), controller.log.first { it is DocumentCommand.AddComment })
    }

    @Test fun pageAndPictureAndTableTools() = stage(1500) {
        ui.tab = Tab.LAYOUT; test.waitForIdle()
        press("Orientation"); pressText("Landscape")
        assertTrue(controller.document.setup.let { it.width > it.height })
        press("Margins"); pressText("Narrow"); assertEquals(36f, controller.document.setup.marginLeft)
        press("Page number"); pressText("Page 1 of 9"); press("Centre")
        assertEquals(Align.CENTER, controller.document.footer.single().format.align)
        controller.select(PHOTO); test.waitForIdle()
        assertEquals("a picture brings its tab along", Tab.PICTURE, ui.tab)
        press("Size"); pressText("Half")
        val image = controller.selection.image!!
        assertEquals(150f / 240f, image.height / image.width, 0.001f); ui.closeAll(); test.waitForIdle()
        press("Crop"); field("Crop left").performTextReplacement("50"); field("Crop left").performKeyInput { pressKey(Key.Enter) }; test.waitForIdle()
        assertEquals(0.5f, controller.selection.image!!.cropLeft); assertEquals(image.width / 2, controller.selection.image!!.width, 0.01f)
        controller.select(READINGS); ui.tab = Tab.TABLE; test.waitForIdle()
        press("Row below"); assertEquals(DocumentCommand.EditTable(TableEdit.ROW_BELOW), controller.log.last())
        controller.select(INTRO); test.waitForIdle(); assertEquals("the tab leaves with the table", Tab.HOME, ui.tab)
    }

    @Test fun aSecondChangeStartsFromTheFirst() = stage(1500) {
        controller.select(PHOTO); test.waitForIdle(); press("Size")
        fun type(name: String, text: String) { field(name).performTextReplacement(text); field(name).performKeyInput { pressKey(Key.Enter) }; test.waitForIdle() }
        type("Picture width", "4"); type("Picture height", "5")
        val image = controller.selection.image!!
        assertEquals("the proportions survive both", 240f / 150f, image.width / image.height, 0.01f)
        // The button of a field takes what was typed into it first.
        field("Picture width").performTextReplacement("6"); press("More Picture width")
        assertTrue(controller.selection.image!!.width > 6f / 2.54f * 72f)
    }

    @Test fun everyTableEditHasAButton() = stage(1500) {
        controller.select(READINGS)
        for (tool in ui.tools(Tab.TABLE, false)) tool.action?.invoke()
        assertEquals(TableEdit.entries.toSet(), controller.log.filterIsInstance<DocumentCommand.EditTable>().map { it.edit }.toSet())
    }

    @Test fun findingCountsStepsAndReplaces() = stage(1165) {
        test.waitForIdle()
        controller.select("title")
        keys { withKeyDown(Key.MetaLeft) { pressKey(Key.F) } }
        field("Find in document").performTextInput("the"); test.waitForIdle()
        assertTrue(controller.find.matches > 1)
        test.onNodeWithText("1 of ${controller.find.matches}").assertIsDisplayed()
        field("Find in document").performKeyInput { pressKey(Key.Enter) }; test.waitForIdle()
        assertEquals(1, controller.find.current)
        pressText("Replace…"); field("Replace with").performTextInput("a"); pressText("All")
        assertEquals(DocumentCommand.Replace("a", all = true), controller.log.last())
        keys { pressKey(Key.Escape) }
        assertFalse(ui.find); assertEquals("", controller.find.query)
    }

    @Test fun keysOpenFormsAndEscapeLeavesOneStepAtATime() = stage(1165) {
        keys { withKeyDown(Key.MetaLeft) { pressKey(Key.K) } }
        assertEquals("link", ui.popovers.single().id)
        keys { pressKey(Key.Escape) }; assertTrue(ui.popovers.isEmpty())
        keys { withKeyDown(Key.CtrlLeft) { pressKey(Key.H) } }; assertTrue(ui.find && ui.replace)
        ui.focus = true; test.waitForIdle()
        keys { pressKey(Key.Escape) }; assertFalse(ui.find)
        keys { pressKey(Key.Escape) }; assertFalse(ui.focus)
        assertFalse("nothing is left to close", ui.back())
    }

    @Test fun aClickBesideAMenuClosesItAndItsButtonDoesNotReopenIt() = stage(1500) {
        press("Line spacing"); assertEquals(1, ui.popovers.size)
        press("Line spacing"); assertTrue(ui.popovers.isEmpty())
        press("Line spacing"); test.onRoot().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(200f, 1200f)); press(); release() }; test.waitForIdle()
        assertTrue(ui.popovers.isEmpty())
        press("Line spacing"); press("Borders and shading"); assertEquals("one click changes menus", listOf("borders"), ui.popovers.map { it.id })
    }

    @Test fun panelsLeadToTheirPlace() = stage(1500) {
        press("Outline"); test.onAllNodes(hasText("Results"))[0].performClick(); test.waitForIdle()
        assertEquals("h1b", controller.went)
        press("Comments"); pressText("Check this against the harbour tide table before we send it."); assertEquals(INTRO, controller.went)
        press("Resolve"); assertEquals(DocumentCommand.ResolveComment("c0"), controller.log.last())
    }

    @Test fun thePageCanAskForAForm() = stage(1165) {
        controller.request = PageRequest.Link("https://old.example", "the tide table"); test.waitForIdle()
        field("Text to show").assertIsDisplayed(); test.onNode(hasText("the tide table")).assertIsDisplayed()
        field("Web address, e-mail or heading").performTextReplacement("new.example"); pressText("Change")
        assertEquals(DocumentCommand.SetLink("https://new.example"), controller.log.last())
        assertNull(controller.request)
        controller.request = PageRequest.Find(true); test.waitForIdle(); assertTrue(ui.replace)
    }

    @Test fun twoTapsKeepTheFormatPainterLoaded() = stage(1500) {
        press("Copy formatting"); press("Copy formatting")
        assertEquals(DocumentCommand.PaintFormat(sticky = true), controller.log.last())
        assertTrue(controller.selection.painting)
    }

    @Test fun aReadOnlyDocumentOffersNothingThatChangesIt() = stage(1165, readOnly = true) {
        for (name in listOf("Undo", "Bold", "Style: Normal")) assertTrue(name, test.onAllNodes(hasContentDescription(name)).fetchSemanticsNodes().isEmpty())
        keys { withKeyDown(Key.MetaLeft) { pressKey(Key.K) } }; assertTrue(ui.popovers.isEmpty())
        press("Find"); assertTrue(test.onAllNodes(hasText("Replace…")).fetchSemanticsNodes().isEmpty())
    }

    @Test fun thePhoneReachesEverythingThroughItsSheet() = stage(390, touch = true) {
        press("Bold"); assertEquals(DocumentCommand.ToggleBold, controller.log.last())
        for (tab in listOf(Tab.HOME, Tab.INSERT, Tab.LAYOUT, Tab.REVIEW)) for (tool in ui.tools(tab, true)) assertTrue(tool.id, tool.field != null || tool.menu != null || tool.action != null)
        press("All formatting"); press("Style: Normal"); pressText("Title")
        assertEquals(DocumentCommand.ApplyStyle("Title"), controller.log.last()); assertTrue(ui.popovers.isEmpty())
    }

    @Test fun zoomFitsThePageToTheWindow() = stage(1165) {
        press("Zoom, 100 percent"); pressText("Page width")
        assertEquals((1165f - 48f) / (595.3f * 4 / 3), controller.zoom, 0.01f)
        press("Zoom out"); assertEquals(1.4f, controller.zoom, 0.001f)
    }
}
