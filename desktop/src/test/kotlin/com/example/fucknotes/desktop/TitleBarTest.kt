package com.example.fucknotes.desktop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** The strip along the top stands in for the title bar of a Mac window. */
class TitleBarTest {
    @get:Rule val screen = createComposeRule()
    private val window = WindowState()
    private var pressed = 0

    @Before
    fun strip() = screen.setContent {
        Box(Modifier.testTag("strip").fillMaxWidth().height(38.dp).onFreeDoubleClick { window.doubleClicked(TitleBarAction.ZOOM) }) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                Box(Modifier.testTag("button").size(40.dp).clickable { pressed++ })
                Box(Modifier.size(200.dp).fillMaxHeight())
            }
        }
    }

    @Test
    fun aDoubleClickOnTheFreePartEnlargesAndTheNextOneTakesItBack() {
        screen.onNodeWithTag("strip").performMouseInput { doubleClick(Offset(150f, 10f)) }
        screen.runOnIdle { assertEquals(WindowPlacement.Maximized, window.placement) }
        screen.mainClock.advanceTimeBy(1_000)
        screen.onNodeWithTag("strip").performMouseInput { doubleClick(Offset(150f, 10f)) }
        screen.runOnIdle { assertEquals(WindowPlacement.Floating, window.placement) }
    }

    @Test
    fun buttonsAndSlowOrDistantClicksDoNotCount() {
        screen.onNodeWithTag("button").performMouseInput { doubleClick() }
        screen.runOnIdle { assertEquals(2, pressed) }
        screen.mainClock.advanceTimeBy(1_000)
        screen.onNodeWithTag("strip").performMouseInput { click(Offset(150f, 10f)); advanceEventTime(900); click(Offset(150f, 10f)) }
        screen.mainClock.advanceTimeBy(1_000)
        screen.onNodeWithTag("strip").performMouseInput { click(Offset(80f, 10f)); advanceEventTime(80); click(Offset(200f, 10f)) }
        screen.runOnIdle { assertEquals(WindowPlacement.Floating, window.placement) }
    }

    @Test
    fun theOwnersChoiceInSystemSettingsIsKept() {
        assertEquals(TitleBarAction.ZOOM, titleBarAction(""))
        assertEquals(TitleBarAction.ZOOM, titleBarAction("Fill"))
        assertEquals(TitleBarAction.ZOOM, titleBarAction("Maximize"))
        assertEquals(TitleBarAction.NOTHING, titleBarAction("None"))
        assertEquals(TitleBarAction.MINIMIZE, titleBarAction("Minimize"))
    }
}
