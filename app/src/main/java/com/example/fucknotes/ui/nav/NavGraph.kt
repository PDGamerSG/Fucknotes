package com.example.fucknotes.ui.nav

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.example.fucknotes.ServiceLocator
import com.example.fucknotes.data.model.NoteType
import com.example.fucknotes.lock.canOpenNote
import com.example.fucknotes.ui.appViewModel
import com.example.fucknotes.ui.document.DocumentViewModel
import com.example.fucknotes.ui.editor.EditorViewModel
import com.example.fucknotes.ui.editor.NotePane
import com.example.fucknotes.ui.editor.NoteScreen
import com.example.fucknotes.ui.home.HomeScreen
import com.example.fucknotes.ui.home.HomeViewModel
import com.example.fucknotes.ui.search.SearchScreen
import com.example.fucknotes.ui.search.SearchViewModel
import com.example.fucknotes.ui.settings.SettingsScreen
import com.example.fucknotes.ui.settings.SettingsViewModel
import com.example.fucknotes.ui.trash.TrashScreen
import com.example.fucknotes.ui.trash.TrashViewModel

object Routes {
    const val HOME = "home"
    const val EDITOR = "editor/{noteId}"
    const val SEARCH = "search"
    const val TRASH = "trash"
    const val SETTINGS = "settings"

    fun editor(noteId: Long) = "editor/$noteId"
}

@Composable
fun FucknotesNavGraph(
    navController: NavHostController,
    openNoteId: Long?,
    onOpenNoteHandled: () -> Unit,
) {
    // A reminder notification hands us a note id; jump straight into it once.
    LaunchedEffect(openNoteId) {
        if (openNoteId != null && openNoteId > 0) {
            navController.navigate(Routes.editor(openNoteId))
            onOpenNoteHandled()
        }
    }

    NavHost(
        navController = navController, startDestination = Routes.HOME,
        // Short enough never to be waited for: the default cross-fade takes most of a second.
        enterTransition = { fadeIn(tween(180)) + scaleIn(tween(220), initialScale = 0.97f) },
        exitTransition = { fadeOut(tween(120)) },
        popEnterTransition = { fadeIn(tween(160)) },
        popExitTransition = { fadeOut(tween(140)) + scaleOut(tween(180), targetScale = 0.97f) },
    ) {

        composable(Routes.HOME) {
            val viewModel = appViewModel { HomeViewModel(it) }
            HomeScreen(
                viewModel = viewModel,
                onOpenNote = { navController.navigate(Routes.editor(it)) },
                onOpenSearch = { navController.navigate(Routes.SEARCH) },
                onOpenTrash = { navController.navigate(Routes.TRASH) },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
            )
        }

        composable(
            route = Routes.EDITOR,
            arguments = listOf(navArgument("noteId") { type = NavType.LongType }),
        ) { entry ->
            val noteId = entry.arguments?.getLong("noteId") ?: return@composable
            var splitNoteId by rememberSaveable(noteId) { mutableStateOf<Long?>(null) }
            val note = notePane(noteId) { navController.popBackStack() } ?: return@composable
            val beside = splitNoteId?.takeIf { it != noteId }?.let { id ->
                notePane(id) { splitNoteId = null } ?: return@composable
            }
            NoteScreen(
                note = note,
                onBack = { navController.popBackStack() },
                onOpenNote = { id ->
                    navController.popBackStack()
                    navController.navigate(Routes.editor(id))
                },
                beside = beside,
                onSplitNoteSelected = { splitNoteId = it },
                onCloseSplit = { splitNoteId = null },
            )
        }

        composable(Routes.SEARCH) {
            val viewModel = appViewModel { SearchViewModel(it) }
            SearchScreen(
                viewModel = viewModel,
                onBack = { navController.popBackStack() },
                onOpenNote = { navController.navigate(Routes.editor(it)) },
            )
        }

        composable(Routes.TRASH) {
            val viewModel = appViewModel { TrashViewModel(it) }
            TrashScreen(viewModel = viewModel, onBack = { navController.popBackStack() })
        }

        composable(Routes.SETTINGS) {
            val viewModel = appViewModel { SettingsViewModel(it) }
            SettingsScreen(viewModel = viewModel, onBack = { navController.popBackStack() })
        }
    }
}

/**
 * The editor for a note, or null while it may not be shown yet. The kind of note is asked for at the
 * same time as the lock, so knowing it costs an opening note nothing.
 */
@Composable
private fun notePane(id: Long, onCancel: () -> Unit): NotePane? {
    val context = LocalContext.current
    var document by rememberSaveable(id) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(id) { if (document == null) document = ServiceLocator.notes(context).typeOf(id) == NoteType.DOCUMENT }
    if (!canOpenNote(id, onCancel)) return null
    return when (document) {
        null -> null
        true -> {
            val viewModel = appViewModel(key = "document-$id") { DocumentViewModel(it, id) }
            remember(viewModel) { NotePane.Document(viewModel) }
        }
        false -> {
            val viewModel = appViewModel(key = "editor-$id") { EditorViewModel(it, id) }
            remember(viewModel) { NotePane.Page(viewModel) }
        }
    }
}
