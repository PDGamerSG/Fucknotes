package com.example.fucknotes

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.fucknotes.ui.editor.EditorOverflowMenu
import com.example.fucknotes.ui.theme.FucknotesTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SplitScreenMenuTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun splitScreenMenuActionIsReachable() {
        var selected = 0
        compose.setContent {
            FucknotesTheme {
                EditorOverflowMenu(
                    expanded = true,
                    onDismiss = {},
                    onColor = {},
                    onPaper = {},
                    onTags = {},
                    onAddImage = {},
                    onPageImages = null,
                    onExport = {},
                    onExportPdf = {},
                    onShareText = {},
                    onDuplicate = {},
                    onSplit = { selected++ },
                    onDelete = {},
                    darkReader = false,
                )
            }
        }

        compose.onNodeWithText("Split screen").performClick()
        compose.runOnIdle { assertEquals(1, selected) }
    }
}
