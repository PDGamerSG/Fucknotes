package com.example.fucknotes.ui.document

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.fucknotes.MainActivity
import com.example.fucknotes.data.document.isBlank
import com.example.fucknotes.document.ui.DocumentController
import com.example.fucknotes.document.ui.DocumentEditor
import com.example.fucknotes.document.ui.LocalDocumentBackHandler
import com.example.fucknotes.document.ui.rememberDocumentController
import com.example.fucknotes.export.ExportFormat
import com.example.fucknotes.lock.rememberNoteAuthentication
import com.example.fucknotes.data.model.NoteType
import com.example.fucknotes.reminder.Notifications
import com.example.fucknotes.ui.common.ToolButton
import com.example.fucknotes.ui.components.ConfirmDialog
import com.example.fucknotes.ui.components.FolderPickerDialog
import com.example.fucknotes.ui.components.ProgressDialog
import com.example.fucknotes.ui.components.SAVE_AS_PDF
import com.example.fucknotes.ui.components.rememberPdfPlace
import com.example.fucknotes.ui.editor.ExportDialog
import com.example.fucknotes.ui.editor.tabs.EditorTabBar
import com.example.fucknotes.ui.common.Milestones
import com.example.fucknotes.ui.editor.tabs.OpenTabs
import com.example.fucknotes.ui.theme.brand
import kotlinx.coroutines.launch

/** A document open for editing: the app's own bars around the shared editor. */
@Composable
fun DocumentScreen(
    viewModel: DocumentViewModel,
    onBack: () -> Unit,
    onOpenNote: (Long) -> Unit,
    onSplit: () -> Unit,
    modifier: Modifier = Modifier,
    /** Off inside a split, where each half has only its own bars. */
    showTabs: Boolean = true,
    /** Whether this is the half of a split that keys and the back gesture belong to. */
    active: Boolean = true,
    onActivate: (() -> Unit)? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var dialog by rememberSaveable { mutableStateOf<DocumentAction?>(null) }
    val authenticate = rememberNoteAuthentication()

    LaunchedEffect(state.removed) {
        if (state.removed) {
            OpenTabs.forget(state.noteId)
            onBack()
        }
    }
    LaunchedEffect(state.loaded, state.title, state.removed) {
        if (state.loaded && !state.removed) OpenTabs.open(state.noteId, state.title.ifBlank { UNTITLED })
    }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.messageShown()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { viewModel.flushPendingSave() }

    // Leaving keeps the tab, unless nothing was ever written and the note goes with it.
    val leave: () -> Unit = {
        scope.launch {
            if (viewModel.discardIfEmpty()) OpenTabs.forget(state.noteId)
            onBack()
        }
    }
    val closeTab: (Long) -> Unit = { id ->
        val next = OpenTabs.close(id)
        if (id == state.noteId) scope.launch {
            viewModel.discardIfEmpty()
            if (next != null) onOpenNote(next) else onBack()
        }
    }
    BackHandler(enabled = active) { leave() }

    val share: (ExportFormat, String) -> Unit = { format, title ->
        viewModel.export(format) { file, mime ->
            // The app opens such files too, but bringing the document back in is not what an export is for.
            context.startActivity(Intent.createChooser(viewModel.shareIntent(file, mime), title)
                .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, MainActivity::class.java))))
        }
    }
    val askWhere = rememberPdfPlace { viewModel.writePdf(it) }
    val print: () -> Unit = {
        viewModel.print { file -> printPdf(context, file, state.title.ifBlank { UNTITLED }, viewModel.current.setup) }
    }
    val pick: (DocumentAction) -> Unit = { action ->
        when (action) {
            DocumentAction.DARK -> viewModel.toggleDark()
            DocumentAction.SPLIT -> onSplit()
            DocumentAction.PIN -> viewModel.togglePinned()
            // The screen itself asks for the unlock as soon as a note becomes locked.
            DocumentAction.LOCK -> authenticate(
                if (state.locked) "Unlock note" else "Lock note",
                if (state.locked) "Verify your identity to remove the lock" else "Verify your identity to lock this note",
            ) { viewModel.setLocked(!state.locked) }
            DocumentAction.PDF -> viewModel.savePdf(askWhere)
            DocumentAction.PRINT -> print()
            DocumentAction.SHARE_TEXT -> viewModel.shareAsText { text ->
                context.startActivity(Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share note",
                ))
            }
            DocumentAction.DUPLICATE -> viewModel.duplicate(onOpenNote)
            DocumentAction.REMINDER, DocumentAction.MOVE, DocumentAction.TAGS, DocumentAction.EXPORT, DocumentAction.TRASH -> dialog = action
        }
    }

    Box(
        modifier
            .fillMaxSize()
            .background(MaterialTheme.brand.desk)
            .activates(onActivate)
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || !event.isCtrlPressed) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.S -> viewModel.flushPendingSave()
                    Key.P -> print()
                    else -> return@onPreviewKeyEvent false
                }
                true
            },
    ) {
        val opened = viewModel.opened
        // Until the row is read there is nothing to say about it; an empty desk does not flicker.
        if (!state.loaded || opened == null) return@Box
        Column(Modifier.fillMaxSize().imePadding()) {
            if (showTabs) EditorTabBar(
                tabs = OpenTabs.tabs,
                activeNoteId = state.noteId,
                onSelect = { id ->
                    if (id != state.noteId) scope.launch { viewModel.saveNow(); onOpenNote(id) }
                },
                onClose = closeTab,
                onOpenAnother = { viewModel.newDocument(onOpenNote) },
                newLabel = "New document",
            )
            val host = rememberDocumentHost(viewModel, state.title.ifBlank { UNTITLED })
            var controller by remember { mutableStateOf<DocumentController?>(null) }
            DocumentTitleBar(state, viewModel::setTitle, onBack = leave, onPick = pick, onDone = { controller?.focusPage() })
            state.problem?.let { Problem(it) }
            // Another version from a sync gets an editor of its own: undo steps and a caret from
            // the old text would point at places that are no longer there.
            key(opened.version) {
                val editor = rememberDocumentController(
                    initial = viewModel.current, host = host, readOnly = state.problem != null,
                    onChange = { viewModel.change(opened.version, it) },
                )
                SideEffect { controller = editor; host.controller = editor }
                KeepPlace(viewModel, editor)
                CompositionLocalProvider(LocalDocumentBackHandler provides { enabled, back -> BackHandler(enabled && active, back) }) {
                    DocumentEditor(editor, host, Modifier.weight(1f).fillMaxWidth(), night = state.dark) {
                        ToolButton(Icons.Outlined.PictureAsPdf, SAVE_AS_PDF, { viewModel.savePdf(askWhere) }, size = 44.dp, iconSize = 21.dp)
                        ToolButton(Icons.Outlined.Share, "Export and share", { dialog = DocumentAction.EXPORT }, size = 44.dp, iconSize = 21.dp)
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).imePadding().padding(bottom = 32.dp))
    }

    state.progress?.let { ProgressDialog("Please wait", it) }

    val close = { dialog = null }
    val askToNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) viewModel.tell("Allow notifications in the system settings to see this reminder")
    }
    when (dialog) {
        DocumentAction.EXPORT -> ExportDialog(onDismiss = close, formats = ExportFormat.of(NoteType.DOCUMENT)) { close(); share(it, "Export note") }
        DocumentAction.TAGS -> TagsDialog(state.tags, viewModel::addTag, viewModel::removeTag, close)
        DocumentAction.MOVE -> {
            val folders by viewModel.folders.collectAsStateWithLifecycle(emptyList())
            FolderPickerDialog(folders, close) { close(); viewModel.moveTo(it) }
        }
        DocumentAction.REMINDER -> ReminderDialog(state.reminderAt, close) { at ->
            close()
            viewModel.setReminder(at)
            if (at != null) {
                Notifications.createChannels(context)
                if (Build.VERSION.SDK_INT >= 33) askToNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        DocumentAction.TRASH -> ConfirmDialog(
            title = "Move to trash?",
            message = "The note stays in Trash for 30 days before it is removed for good.",
            confirmText = "Move to trash",
            destructive = true,
            onDismiss = close,
            onConfirm = {
                close()
                OpenTabs.forget(state.noteId)
                viewModel.trash(onBack)
            },
        )
        else -> Unit
    }
}

/**
 * The zoom belongs to the reader, not to the document, so it is carried over to the editor that
 * takes a replaced version. A blank page is there to be typed on at once.
 */
@Composable
private fun KeepPlace(viewModel: DocumentViewModel, controller: DocumentController) {
    LaunchedEffect(controller) {
        Milestones.reach("page")
        Milestones.reach("ready")
        viewModel.zoom?.let(controller::setZoom)
        if (!controller.readOnly && viewModel.current.isBlank()) controller.focusPage()
        androidx.compose.runtime.snapshotFlow { controller.zoom }.collect { viewModel.zoom = it }
    }
}

@Composable
private fun DocumentTitleBar(
    state: DocumentUiState, onTitle: (String) -> Unit, onBack: () -> Unit, onPick: (DocumentAction) -> Unit, onDone: () -> Unit,
) {
    val brand = MaterialTheme.brand
    val style = MaterialTheme.typography.titleMedium.copy(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().background(brand.chrome).height(48.dp).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ToolButton(Icons.AutoMirrored.Filled.ArrowBack, "Back to notes", onBack)
        BasicTextField(
            value = state.title,
            onValueChange = onTitle,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp).semantics { contentDescription = "Title" },
            singleLine = true,
            textStyle = style,
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
            keyboardActions = KeyboardActions(onAny = { onDone() }),
            decorationBox = { field ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (state.title.isEmpty()) Text(UNTITLED, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
                    field()
                }
            },
        )
        ToolButton(Icons.Outlined.PushPin, if (state.pinned) "Unpin" else "Pin", { onPick(DocumentAction.PIN) }, selected = state.pinned)
        Box {
            ToolButton(Icons.Filled.MoreVert, "More", { menu = true })
            DocumentMenu(menu, state, onDismiss = { menu = false }) { menu = false; onPick(it) }
        }
    }
}

/** Why the page below cannot be edited. */
@Composable
private fun Problem(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onErrorContainer,
    modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(horizontal = 16.dp, vertical = 10.dp),
)

/** Reports the first touch anywhere in this half of a split, without taking it from what is touched. */
private fun Modifier.activates(onActivate: (() -> Unit)?): Modifier = if (onActivate == null) this else pointerInput(onActivate) {
    awaitPointerEventScope {
        while (true) if (awaitPointerEvent(PointerEventPass.Initial).changes.any { it.changedToDown() }) onActivate()
    }
}

private const val UNTITLED = "Untitled document"
