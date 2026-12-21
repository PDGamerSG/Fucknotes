package com.example.fucknotes

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.fucknotes.ui.editor.EditorOverflowMenu
import com.example.fucknotes.ui.home.CreateAction
import com.example.fucknotes.ui.home.CreateMenu
import com.example.fucknotes.ui.theme.FucknotesTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImageImportMenuTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun homeCreateMenuOffersAnImageNote() {
        var chosen: CreateAction? = null
        compose.setContent {
            FucknotesTheme { CreateMenu(expanded = true, onDismiss = {}, onPick = { chosen = it }) }
        }

        compose.onNodeWithText("Image note").performClick()
        compose.runOnIdle { assertEquals(CreateAction.IMPORT_IMAGE, chosen) }
    }

    @Test fun editorOverflowOffersImagePageInsertionWhenWired() {
        var selected = 0
        compose.setContent {
            FucknotesTheme {
                EditorOverflowMenu(
                    expanded = true,
                    onDismiss = {}, onColor = {}, onPaper = {}, onTags = {}, onAddImage = {},
                    onPageImages = null, onExport = {}, onExportPdf = {}, onShareText = {},
                    onDuplicate = {}, onSplit = {}, onDelete = {},
                    onInsertImagePage = { selected++ },
                )
            }
        }

        compose.onNodeWithText("Insert image page").performClick()
        compose.runOnIdle { assertEquals(1, selected) }
    }
}
