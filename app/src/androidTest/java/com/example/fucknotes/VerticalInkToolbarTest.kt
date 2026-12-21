package com.example.fucknotes

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.fucknotes.data.model.DefaultPenTray
import com.example.fucknotes.data.model.FingerInputMode
import com.example.fucknotes.ui.editor.EditorChrome
import com.example.fucknotes.ui.editor.ink.InkToolbar
import com.example.fucknotes.ui.editor.ink.penLabel
import com.example.fucknotes.ui.theme.FucknotesTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VerticalInkToolbarTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun swatchesScrollAndRemainEditableOnAShortVerticalBarWithAPinnedLock() {
        val pens = DefaultPenTray
        var selectedPen by mutableIntStateOf(0)
        compose.setContent {
            FucknotesTheme {
                Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.TopEnd) {
                    InkToolbar(
                        pens = pens,
                        selectedPen = selectedPen,
                        tool = pens[selectedPen].tool,
                        fingerInputMode = FingerInputMode.DRAW,
                        chrome = EditorChrome.FULL,
                        onSelectPen = { selectedPen = it },
                        onEditPen = { _, _, _ -> },
                        onSelectTool = {},
                        onFingerInputMode = {},
                        onCycleChrome = {},
                        vertical = true,
                    )
                }
            }
        }

        val lock = compose.onNodeWithContentDescription(EditorChrome.FULL.lockLabel)
        val lockCenter = lock.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center
        val eraserCenter = compose.onNodeWithContentDescription("Eraser")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center
        assertEquals(lockCenter.x, eraserCenter.x, 1f)
        assertTrue(eraserCenter.y > lockCenter.y)

        val highlighter = compose.onNodeWithContentDescription(penLabel(pens[7]))
        highlighter.assertIsNotDisplayed()
        highlighter.performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
        assertEquals(lockCenter, lock.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center)
        highlighter.performClick()
        compose.onNodeWithText("Colour").assertIsDisplayed()
    }
}
