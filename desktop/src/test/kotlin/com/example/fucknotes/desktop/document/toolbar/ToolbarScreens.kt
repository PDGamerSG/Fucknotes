package com.example.fucknotes.desktop.document.toolbar

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ListItem
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.ui.DocumentCommand
import com.example.fucknotes.document.ui.PageRequest
import com.example.fucknotes.document.ui.toolbar.Recents
import com.example.fucknotes.document.ui.toolbar.Tab
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Pictures of the whole editor in `desktop/build/document-toolbar`, to be looked at after a change to its design. */
@OptIn(ExperimentalTestApi::class)
class ToolbarScreens {
    /** They take a while and only a person can judge them: `DOCUMENT_SCREENS=1 ./gradlew :desktop:test --tests "*ToolbarScreens*"`. */
    @Before fun onlyWhenAskedFor() = assumeTrue(System.getenv("DOCUMENT_SCREENS") != null)

    @Test fun everyWidthInBothThemes() {
        for (dark in listOf(false, true)) for ((width, touch) in listOf(390 to true, 780 to true, 1165 to true, 1165 to false, 1500 to false)) {
            val name = "$width-${if (touch) "touch" else "mouse"}-${if (dark) "dark" else "light"}"
            stage(width, if (width == 390) 780 else 820, dark, touch) { shoot("home-$name") }
        }
    }

    @Test fun everyTab() {
        for ((width, touch) in listOf(780 to true, 1165 to false)) stage(width, 420, touch = touch) {
            for (tab in listOf(Tab.INSERT, Tab.LAYOUT, Tab.REVIEW)) { ui.tab = tab; shoot("tab-${tab.name.lowercase()}-$width") }
            controller.select(READINGS); ui.tab = Tab.TABLE; shoot("tab-table-$width")
            controller.select(PHOTO); shoot("tab-picture-$width")
        }
    }

    private fun Stage.press(name: String) = test.onNode(hasContentDescription(name)).performClick()
    private fun Stage.pressText(name: String) = test.onNode(hasText(name)).performClick()

    /** Opens each control by what it is called and closes it again. */
    private fun Stage.menus(prefix: String, vararg names: String) {
        for (name in names) {
            press(name)
            shoot("$prefix-${name.lowercase().replace(Regex("[^a-z]+"), "-")}")
            ui.closeAll()
            test.waitForIdle()
        }
    }

    @Test fun homeMenus() {
        Recents.fonts.clear(); Recents.font("Lora"); Recents.font("Kalam")
        Recents.colors.clear(); Recents.color(0xFF6C4CE0.toInt())
        for (dark in listOf(false, true)) stage(1500, 640, dark) {
            controller.perform(DocumentCommand.SetList(ListItem(ListKind.NUMBER, marker = "1.")))
            menus("menu-${if (dark) "dark" else "light"}", "Style: Normal", "Font: Carlito", "Underline options", "Text colour options", "Highlight options",
                "Change case", "Bullets options", "Numbering options", "Line spacing", "Borders and shading", "Sort paragraphs")
            press("Style: Normal"); press("Edit Heading 1"); shoot("menu-${if (dark) "dark" else "light"}-style-editor"); ui.closeAll()
            press("Line spacing"); pressText("Paragraph options"); shoot("menu-${if (dark) "dark" else "light"}-paragraph"); ui.closeAll()
            press("Text colour options"); pressText("Custom colour…"); shoot("menu-${if (dark) "dark" else "light"}-custom-colour"); ui.closeAll()
        }
    }

    @Test fun otherMenus() {
        for (touch in listOf(false, true)) stage(1165, 700, dark = touch, touch = touch) {
            val prefix = if (touch) "touch" else "mouse"
            ui.tab = Tab.INSERT; test.waitForIdle()
            menus(prefix, "Table", "Link", "Comment", "Equation", "Symbol")
            ui.tab = Tab.LAYOUT; test.waitForIdle()
            menus(prefix, "Margins", "Orientation", "Size", "Header and footer", "Page number")
            controller.select(PHOTO); test.waitForIdle()
            menus(prefix, "Size", "Crop", "Rotate", "Border", "Corners", "Caption")
        }
    }

    @Test fun moreMenu() = stage(780, 760, touch = true) {
        test.onNodeWithContentDescription("More tools").performClick()
        shoot("more-780")
    }

    @Test fun panelsAndSearch() {
        for ((width, touch) in listOf(1500 to false, 780 to true, 390 to true)) stage(width, 700, touch = touch, dark = width == 780) {
            ui.outline = true
            if (width == 1500) ui.comments = true
            shoot("panel-outline-$width"); ui.outline = false
            ui.comments = true; shoot("panel-comments-$width"); ui.comments = false
            controller.select(INTRO, 0, 5)
            ui.openFind(true); shoot("find-$width"); ui.closeFind()
            ui.focus = true; shoot("focus-$width")
        }
    }

    @Test fun phoneSheets() {
        for (dark in listOf(false, true)) stage(390, 780, dark, touch = true) {
            val prefix = "phone-${if (dark) "dark" else "light"}"
            press("All formatting"); shoot("$prefix-format")
            for (tab in listOf(Tab.INSERT, Tab.LAYOUT, Tab.REVIEW)) { ui.tab = tab; shoot("$prefix-${tab.name.lowercase()}") }
            ui.tab = Tab.HOME; test.waitForIdle()
            press("Font: Carlito"); shoot("$prefix-font"); ui.closeTop(); test.waitForIdle()
            press("Style: Normal"); shoot("$prefix-style"); ui.closeAll(); test.waitForIdle()
            controller.select(PHOTO); shoot("$prefix-picture-bar")
            controller.select(READINGS); test.waitForIdle(); press("All formatting"); shoot("$prefix-table"); ui.closeAll()
        }
    }

    @Test fun formsOpenedFromThePage() {
        for (width in listOf(390, 1165)) stage(width, 700, touch = width == 390) {
            controller.request = PageRequest.Equation(null); shoot("form-equation-$width"); ui.closeAll()
            controller.request = PageRequest.Link("https://example.com/tides", "the tide table"); shoot("form-link-$width"); ui.closeAll()
            controller.request = PageRequest.Comment; shoot("form-comment-$width")
        }
    }

    @Test fun mixedAndHinted() = stage(1165, 300) {
        controller.perform(DocumentCommand.Format(CharFormat(bold = true, italic = true, font = "Calibri")))
        controller.perform(DocumentCommand.EditArea(com.example.fucknotes.document.ui.SelectionInfo.Area.HEADER))
        ui.tip = com.example.fucknotes.document.ui.toolbar.Tip("Bold", "⌘B", test.onNodeWithContentDescription("Bold").fetchSemanticsNode().layoutInfo.coordinates)
        shoot("tip")
    }
}
