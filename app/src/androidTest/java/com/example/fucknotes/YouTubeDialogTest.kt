package com.example.fucknotes

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.fucknotes.ui.editor.YouTubeDialog
import com.example.fucknotes.ui.theme.FucknotesTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class YouTubeDialogTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun opensOnlyAfterConfirmingAYouTubeLink() {
        var openId: String? = null
        compose.setContent {
            FucknotesTheme { YouTubeDialog(onDismiss = {}, onOpen = { openId = it }) }
        }
        val input = compose.onNode(hasSetTextAction())
        val confirm = compose.onNodeWithText("Open video")
        input.performTextReplacement("https://example.org/watch?v=ABC-09xyz_X")
        confirm.assertIsNotEnabled()
        input.performTextReplacement("https://youtu.be/ABC-09xyz_X?si=example")
        compose.runOnIdle { assertNull(openId) }
        confirm.performClick()
        compose.runOnIdle { assertEquals("ABC-09xyz_X", openId) }
    }
}
