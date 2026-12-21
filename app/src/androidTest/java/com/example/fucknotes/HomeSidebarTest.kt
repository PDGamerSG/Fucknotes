package com.example.fucknotes

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.fucknotes.ui.home.HomeRail
import com.example.fucknotes.ui.home.HomeUiState
import com.example.fucknotes.ui.home.Scope
import com.example.fucknotes.ui.theme.FucknotesTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeSidebarTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun collapsingSidebarReclaimsShelfWidthAndKeepsNavigationAvailable() {
        var collapsed by mutableStateOf(false)
        var scope by mutableStateOf<Scope>(Scope.All)
        compose.setContent {
            FucknotesTheme {
                Row(Modifier.fillMaxSize()) {
                    HomeRail(
                        state = HomeUiState(scope = scope),
                        expandedFolders = emptySet(),
                        onToggleFolder = {},
                        onScope = { scope = it },
                        onNewFolder = {},
                        onRenameFolder = {},
                        onDeleteFolder = {},
                        onDeleteTag = {},
                        onExportFolder = {},
                        onToggleTheme = {},
                        onTrash = {},
                        onSettings = {},
                        onToggleSidebar = { collapsed = !collapsed },
                        collapsed = collapsed,
                    )
                    Box(Modifier.weight(1f).fillMaxHeight().testTag("shelf"))
                }
            }
        }

        val shelf = compose.onNodeWithTag("shelf")
        fun shelfWidth() = shelf.getUnclippedBoundsInRoot().let { it.right - it.left }
        val initialWidth = shelfWidth()
        compose.onNodeWithText("Collections").assertIsDisplayed()
        compose.onNodeWithContentDescription("Collapse sidebar").performClick()

        assertTrue(shelfWidth() > initialWidth + 150.dp)
        compose.onNodeWithText("Collections").assertDoesNotExist()
        compose.onNodeWithContentDescription("Unfiled")
            .assertIsDisplayed()
            .performClick()
            .assertIsSelected()
        compose.runOnIdle { assertEquals(Scope.Unfiled, scope) }

        compose.onNodeWithContentDescription("Expand sidebar").performClick()
        assertEquals(initialWidth, shelfWidth())
        compose.onNodeWithText("Collections").assertIsDisplayed()
        compose.runOnIdle { assertEquals(Scope.Unfiled, scope) }
    }
}
