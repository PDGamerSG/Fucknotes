package com.example.fucknotes

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fucknotes.data.model.ChecklistItem
import com.example.fucknotes.data.model.NoteType
import com.example.fucknotes.ui.editor.ChecklistBody
import com.example.fucknotes.ui.editor.EditorViewModel
import com.example.fucknotes.ui.theme.FucknotesTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** A long list builds only the rows near the screen, and still scrolls, types and ticks as a whole. */
class LongChecklistTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
    private val repo = ServiceLocator.notes(app)

    @Test fun theWholeListIsThereThoughOnlyAScreenOfItIsBuilt() {
        val id = runBlocking {
            repo.createNote(NoteType.CHECKLIST, null, title = "List").also { id ->
                // The last two share an id, which a list merged from another device can do.
                val items = List(1_000) { ChecklistItem(if (it == 999) "item998" else "item$it", "thing $it", it == 5) }
                repo.save(repo.getNote(id)!!.copy(checklistJson = repo.encodeChecklist(items)))
            }
        }
        val store = ViewModelStore()
        val scroll = ScrollState(0)
        lateinit var vm: EditorViewModel
        compose.runOnUiThread { vm = EditorViewModel(app, id); store.put("list", vm) }
        compose.setContent {
            val state by vm.state.collectAsStateWithLifecycle()
            FucknotesTheme { ChecklistBody(state, vm, scroll) }
        }
        try {
            compose.waitUntil(20_000) { vm.state.value.checklist.size == 1_000 }
            compose.waitForIdle()
            val rows = SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)
            assertTrue("${compose.onAllNodes(rows).fetchSemanticsNodes().size} rows built",
                compose.onAllNodes(rows).fetchSemanticsNodes().size in 5..60)

            compose.onNode(hasSetTextAction() and hasText("thing 3")).performClick()
            compose.onNode(hasSetTextAction() and hasText("thing 3")).performTextInput("new ")

            compose.runOnUiThread { runBlocking { scroll.scrollTo(scroll.maxValue) } }
            compose.waitForIdle()
            compose.onNodeWithText("thing 999").assertIsDisplayed()
            compose.onNodeWithText("Add item").assertIsDisplayed()
            compose.onNodeWithText("thing 500").assertDoesNotExist()
            // The field being typed in is still there, a thousand rows away.
            compose.onNode(hasSetTextAction() and hasText("new", substring = true)).assertIsFocused()

            compose.onNodeWithText("Add item").performClick()
            compose.waitForIdle()
            assertEquals(1_001, vm.state.value.checklist.size)

            compose.runOnUiThread { runBlocking { scroll.scrollTo(0) } }
            compose.waitForIdle()
            compose.onAllNodes(isToggleable()).onFirst().assertIsOff().performClick()
            compose.waitForIdle()
            assertTrue(vm.state.value.checklist.first().checked)
            compose.onAllNodesWithContentDescription("Remove item").onFirst().performClick()
            compose.waitForIdle()
            assertEquals("item1", vm.state.value.checklist.first().id)
            assertTrue("new" in vm.state.value.checklist[2].text)
        } finally {
            compose.runOnUiThread { store.clear() }
            runBlocking { repo.deleteForever(listOf(id)) }
        }
    }
}
