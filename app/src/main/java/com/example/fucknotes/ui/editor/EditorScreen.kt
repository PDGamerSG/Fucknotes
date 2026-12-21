package com.example.fucknotes.ui.editor

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.foundation.background
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.example.fucknotes.data.model.NoteType
import com.example.fucknotes.data.model.InkColors
import com.example.fucknotes.data.model.PaperStyle
import com.example.fucknotes.data.model.SortOrder
import com.example.fucknotes.ServiceLocator
import com.example.fucknotes.data.model.ToolbarPosition
import com.example.fucknotes.input.PenInputBus
import com.example.fucknotes.export.ExportFormat
import com.example.fucknotes.media.AudioPlayer
import com.example.fucknotes.media.MediaStore
import com.example.fucknotes.ui.common.paperColorOr
import com.example.fucknotes.ui.components.ColorPickerDialog
import com.example.fucknotes.ui.components.ConfirmDialog
import com.example.fucknotes.ui.components.TextPromptDialog
import com.example.fucknotes.ui.editor.ink.DefaultRuleColor
import com.example.fucknotes.ui.editor.ink.InkSurface
import com.example.fucknotes.ui.editor.ink.InkToolbar
import com.example.fucknotes.ui.document.DocumentScreen
import com.example.fucknotes.ui.editor.tabs.EditorTabBar
import com.example.fucknotes.ui.editor.tabs.OpenTabs
import com.example.fucknotes.ui.theme.PageTheme
import com.example.fucknotes.ui.theme.brand
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * One open note.
 *
 * The screen splits by what the note *is*: an ink note is a page with chrome floating over it
 * ([InkEditor]), a typed note is a form with a bar at each end ([TypedEditor]). This function owns
 * only what both need — the note's state, the system pickers, and the dialogs the menu opens.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    viewModel: EditorViewModel,
    onBack: () -> Unit,
    onOpenNote: (Long) -> Unit,
    splitViewModel: EditorViewModel? = null,
    onSplitNoteSelected: (Long) -> Unit = {},
    onCloseSplit: () -> Unit = {},
) {
    NoteScreen(
        remember(viewModel) { NotePane.Page(viewModel) }, onBack, onOpenNote,
        remember(splitViewModel) { splitViewModel?.let(NotePane::Page) }, onSplitNoteSelected, onCloseSplit,
    )
}

/** An open note of any kind, alone or beside another one. */
@Composable
internal fun NoteScreen(
    note: NotePane,
    onBack: () -> Unit,
    onOpenNote: (Long) -> Unit,
    beside: NotePane? = null,
    onSplitNoteSelected: (Long) -> Unit = {},
    onCloseSplit: () -> Unit = {},
) {
    var showSplitPicker by rememberSaveable { mutableStateOf(false) }
    if (beside == null) {
        // The chrome follows the open note: a notebook made in dark mode is read with dark bars even
        // while the rest of the app is light, and a light one stays light at night.
        PageTheme(dark = note.dark()) {
            when (note) {
                is NotePane.Page -> EditorContent(
                    viewModel = note.viewModel, onBack = onBack, onOpenNote = onOpenNote, onSplit = { showSplitPicker = true },
                )
                is NotePane.Document -> DocumentScreen(note.viewModel, onBack, onOpenNote, onSplit = { showSplitPicker = true })
            }
        }
    } else {
        SplitEditorLayout(
            primary = note,
            secondary = beside,
            onBack = onBack,
            onOpenNote = onOpenNote,
            onCloseSplit = onCloseSplit,
            onChooseSecondary = { showSplitPicker = true },
        )
    }
    if (showSplitPicker) {
        SplitNotePicker(
            currentNoteId = note.noteId,
            onSelect = {
                showSplitPicker = false
                beside?.flushPendingSave()
                onSplitNoteSelected(it)
            },
            onDismiss = { showSplitPicker = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditorContent(
    viewModel: EditorViewModel,
    onBack: () -> Unit,
    onOpenNote: (Long) -> Unit,
    onSplit: () -> Unit,
    modifier: Modifier = Modifier,
    showTabs: Boolean = true,
    penButtonsEnabled: Boolean = true,
    frozen: Boolean = false,
    onActivate: (() -> Unit)? = null,
) {
    val pdfProgress by viewModel.pdfProgress.collectAsStateWithLifecycle()
    pdfProgress?.let { com.example.fucknotes.ui.components.ProgressDialog("Exporting PDF", it) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.removed) {
        if (state.removed) {
            OpenTabs.forget(state.noteId)
            onBack()
        }
    }
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val player = remember { AudioPlayer() }
    var playing by remember { mutableStateOf<String?>(null) }

    // Keep page, pan and zoom through rotation without storing them in the note's content.
    val position = viewModel.readingPosition
    val camera = position.camera
    val contentScroll = position.scroll
    if (state.loaded) {
        androidx.compose.runtime.DisposableEffect(position, state.type) {
            onDispose { position.save(state.type.isInk) }
        }
        androidx.lifecycle.compose.LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
            position.save(state.type.isInk)
        }
    }

    val isInkNote = state.type.isInk
    // One lock cycles the chrome: every control, the pen bar alone, or nothing but the page.
    var chrome by rememberSaveable(state.noteId) { mutableStateOf(EditorChrome.FULL) }
    var focusMode by rememberSaveable(state.noteId) { mutableStateOf(false) }
    val compact = focusMode || chrome != EditorChrome.FULL
    val readingLocked = isInkNote && chrome == EditorChrome.READING && state.lockReadingMode
    val acceptsPenButtons by rememberUpdatedState(penButtonsEnabled && state.inkActive && !readingLocked)
    val verticalToolbar = state.toolbarPosition != ToolbarPosition.TOP

    // Handed to the ink surface as a stable lambda so committing a stroke does not recompose it.
    val inkStrokes = remember(viewModel) { { viewModel.strokes } }
    val shownInk = remember(viewModel) { { viewModel.shownStrokes } }
    val inkLoad = remember(viewModel) { { viewModel.inkLoad } }
    val typedLasso = remember(viewModel, viewModel.contentVersion) { com.example.fucknotes.ui.editor.ink.LassoState() }

    val pictures = remember(viewModel, viewModel.contentVersion) { com.example.fucknotes.ui.editor.ink.PictureEditState() }
    val pictureActions = remember(viewModel) {
        PictureActions(
            onChange = viewModel::changePicture,
            onCrop = { image, part, done -> viewModel.cropPicture(image, part, done) },
            onTurn = { image, done -> viewModel.turnPicture(image, done) },
            onDuplicate = { image, done -> viewModel.duplicatePicture(image, done) },
            onRemove = viewModel::removePicture,
        )
    }
    // A note just made from a picture opens ready to size it.
    LaunchedEffect(state.attachments) {
        state.attachments.firstOrNull { it.pageIndex != null && it.id == NewPicture.id }?.let {
            NewPicture.id = null
            pictures.select(it)
        }
    }

    var overflow by remember { mutableStateOf(false) }
    var showColor by remember { mutableStateOf(false) }
    var showPaper by remember { mutableStateOf(false) }
    var showPages by remember { mutableStateOf(false) }
    var showPageImages by remember { mutableStateOf(false) }
    var showExport by remember { mutableStateOf(false) }
    var showYouTube by rememberSaveable(state.noteId) { mutableStateOf(false) }
    var youtubeId by rememberSaveable(state.noteId) { mutableStateOf<String?>(null) }
    var showTagDialog by remember { mutableStateOf(false) }
    // Straight to the share sheet: the PDF takes the note's own mode, so there is nothing to ask.
    val exportPdf = {
        viewModel.export(ExportFormat.PDF) { file, mime ->
            context.startActivity(Intent.createChooser(viewModel.shareIntentFor(file, mime), "Export PDF"))
        }
        Unit
    }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var quickHighlighterVisible by rememberSaveable(state.noteId) { mutableStateOf(false) }
    var showStrokeColor by remember { mutableStateOf(false) }
    var showToolbarItems by remember { mutableStateOf(false) }
    var showToolbarPosition by remember { mutableStateOf(false) }
    var recolorSelection by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var pendingCameraPath by rememberSaveable(state.noteId) { mutableStateOf<String?>(null) }

    val pickImage = rememberLauncherForActivityResult(
        // Copy the provider's document immediately; this also works when the Photo Picker is
        // unavailable or disabled by the tablet's ROM.
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    it,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            viewModel.attachImage(it, camera.pageAtCentre(state.page), camera.centre(), camera.view(), pictures::select)
        }
    }
    val pickImagePage = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let {
            viewModel.insertImagePage(it, camera.pageAtCentre(state.page)) { index ->
                camera.goToPage(index, state.page)
            }
        }
    }

    val takePhoto = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val file = pendingCameraPath?.let { java.io.File(it) }
        pendingCameraPath = null
        if (success && file != null) viewModel.attachCameraPhoto(
            file, camera.pageAtCentre(state.page), camera.centre(), camera.view(), pictures::select,
        )
        else file?.delete()
    }

    val requestAudioPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) viewModel.startRecording()
        else scope.launch { snackbar.showSnackbar("Microphone access is needed to record a voice note") }
    }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    // Hardware stylus buttons are delivered by the activity and consumed only by the visible
    // editor. This also keeps button presses out of text notes and the home screen.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(viewModel, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                withContext(Dispatchers.Main.immediate) {
                    PenInputBus.events.collect { event ->
                        if (acceptsPenButtons) viewModel.handlePenButton(event)
                    }
                }
            } finally {
                viewModel.releaseHeldEraser()
            }
        }
    }
    LaunchedEffect(acceptsPenButtons) {
        if (!acceptsPenButtons) viewModel.releaseHeldEraser()
    }

    // The tab bar names notes by their title, and a note is usually named after it is started.
    LaunchedEffect(state.noteId, state.title, state.removed) {
        if (!state.removed) OpenTabs.open(state.noteId, state.title.ifBlank { "Untitled" })
    }

    // Going back to the shelf keeps the tab: a note stays open until its cross is tapped. Only a
    // note that was never written in — and is therefore deleted on the way out — loses its tab.
    val leaveNote: () -> Unit = {
        scope.launch {
            if (viewModel.discardIfEmpty()) OpenTabs.forget(state.noteId)
            onBack()
        }
    }

    // Back leaves the note only while every control is out. With the chrome locked or in reading
    // mode, an edge swipe or a stray back press is a hand on the page, not an instruction, so it
    // is swallowed here; the lock button is the way out of those modes.
    androidx.activity.compose.BackHandler(enabled = penButtonsEnabled) {
        if (pictures.active) pictures.stepBack()
        else if (focusMode) focusMode = false
        else if (chrome == EditorChrome.FULL) leaveNote()
    }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) {
        viewModel.flushPendingSave()
    }

    val closeTab: (Long) -> Unit = { id ->
        val next = OpenTabs.close(id)
        when {
            id != state.noteId -> Unit
            next == null -> scope.launch { viewModel.discardIfEmpty(); onBack() }
            else -> { scope.launch { viewModel.saveNow(); onOpenNote(next) } }
        }
    }

    // Until the row is read the note's kind is unknown, and the typed-note frame — title field,
    // "Start writing…" — used to show for a beat before a notebook replaced it. Show the desk.
    if (!state.loaded) {
        Box(modifier.fillMaxSize().background(MaterialTheme.brand.desk))
        return
    }

    val typedToolbar: @Composable () -> Unit = {
        InkToolbar(
            pens = state.pens, selectedPen = state.selectedPen, tool = state.effectiveTool,
            fingerInputMode = state.fingerInputMode, onFingerInputMode = viewModel::setFingerInputMode,
            chrome = if (compact) EditorChrome.COMPACT else EditorChrome.FULL,
            onSelectPen = viewModel::selectPen,
            onEditPen = viewModel::editPen, onSelectTool = viewModel::setTool,
            onCycleChrome = { chrome = if (compact) EditorChrome.FULL else EditorChrome.COMPACT },
            darkReader = state.darkReader,
            shape = state.shape, onSelectShape = viewModel::selectShape,
            canUndo = viewModel.canUndoInk,
            onUndo = { typedLasso.clear(); viewModel.undo() },
            hidden = state.hiddenToolbarItems,
            eraserRadius = state.eraserRadius, onEraserRadius = viewModel::setEraserRadius,
            sketchyShapes = state.sketchyShapes, onSketchyShapes = viewModel::setSketchyShapes,
            vertical = verticalToolbar,
        )
    }

    val paneActivation = onActivate?.let { activate ->
        Modifier.pointerInput(activate) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.any { it.changedToDown() }) activate()
                }
            }
        }
    } ?: Modifier
    Scaffold(
        modifier = modifier.then(paneActivation),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Column {
                // Locked chrome is an uncluttered surface: the tab strip only shows while
                // every control is out.
                if (showTabs && !compact) EditorTabBar(
                    tabs = OpenTabs.tabs,
                    activeNoteId = state.noteId,
                    onSelect = { id -> if (id != state.noteId) scope.launch { viewModel.saveNow(); onOpenNote(id) } },
                    onClose = closeTab,
                    onOpenAnother = { viewModel.newNotebook(onOpenNote) },
                    onHideControls = { focusMode = true },
                )
                youtubeId?.let { id -> YouTubePanel(id) { youtubeId = null } }
                // A typed note keeps an ordinary bar; an ink note's controls float over its page.
                if (!isInkNote && !compact) {
                    TopAppBar(
                        title = {},
                        navigationIcon = {
                            IconButton(onClick = leaveNote) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to notes")
                            }
                        },
                        actions = {
                            IconButton(onClick = { viewModel.setInkMode(!state.inkMode) }) {
                                Icon(
                                    Icons.Outlined.Brush,
                                    contentDescription = "Write over this note",
                                    tint = if (state.inkMode) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Box {
                                IconButton(onClick = { overflow = true }) {
                                    Icon(Icons.Filled.MoreVert, contentDescription = "More")
                                }
                                EditorMenu(
                                    expanded = overflow,
                                    state = state,
                                    viewModel = viewModel,
                                    context = context,
                                    onDismiss = { overflow = false },
                                    onColor = { showColor = true },
                                    onPaper = { showPaper = true },
                                    onTags = { showTagDialog = true },
                                    onPdf = exportPdf,
                                    onAddImage = { pickImage.launch(arrayOf("image/*")) },
                                    onPageImages = if (isInkNote) ({ showPageImages = true }) else null,
                                    onToolbarPosition = { showToolbarPosition = true },
                                    onInsertImagePage = if (state.type == NoteType.NOTEBOOK) {
                                        { pickImagePage.launch(arrayOf("image/*")) }
                                    } else null,
                                    onExport = { showExport = true },
                                    onDelete = { showDeleteConfirm = true },
                                    onOpenNote = onOpenNote,
                                    onSplit = onSplit,
                                    onYouTube = { showYouTube = true },
                                )
                            }
                        },
                    )
                }
            }
        },
        bottomBar = {
            if (focusMode) return@Scaffold
            if (!isInkNote && state.inkActive && !verticalToolbar) {
                Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.CenterEnd) {
                    typedToolbar()
                }
            } else if (!isInkNote && !state.inkActive) {
                EditorBottomBar(
                    state = state,
                    onAddImage = {
                        pickImage.launch(arrayOf("image/*"))
                    },
                    onTakePhoto = {
                        val file = MediaStore.newFile(context, "jpg")
                        pendingCameraPath = file.absolutePath
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                        try {
                            takePhoto.launch(uri)
                        } catch (error: android.content.ActivityNotFoundException) {
                            pendingCameraPath = null
                            file.delete()
                            scope.launch { snackbar.showSnackbar("No camera app is available") }
                        }
                    },
                    onRecord = {
                        if (state.recording) viewModel.stopRecording()
                        else requestAudioPermission.launch(android.Manifest.permission.RECORD_AUDIO)
                    },
                    onCancelRecording = viewModel::cancelRecording,
                    onAddChecklistItem = { viewModel.addChecklistItem() },
                )
            }
        },
    ) { padding ->
        Box(
            Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            if (isInkNote) {
                InkEditor(
                    state = state,
                    strokes = inkStrokes,
                    shownStrokes = shownInk,
                    load = inkLoad,
                    camera = camera,
                    canUndo = viewModel.canUndoInk,
                    canRedo = viewModel.canRedoInk,
                    pageCount = { viewModel.pageCount },
                    onStrokesFinished = viewModel::commitStrokes,
                    contentVersion = viewModel.contentVersion,
                    onWetInk = viewModel::setWetInk,
                    onShapeFinished = viewModel::commitShape,
                    onSelectShape = viewModel::selectShape,
                    onSketchyShapes = viewModel::setSketchyShapes,
                    onErase = viewModel::eraseStrokes,
                    onToggleEraser = viewModel::toggleEraser,
                    onMoveStrokes = viewModel::moveStrokes,
                    onDuplicateStrokes = viewModel::duplicateStrokes,
                    onLassoColor = { selection -> recolorSelection = selection; showStrokeColor = true },
                    quickHighlighterVisible = quickHighlighterVisible,
                    onToggleQuickHighlighter = viewModel::toggleQuickHighlighter,
                    onUndo = viewModel::undo,
                    onRedo = viewModel::redo,
                    onSelectPen = viewModel::selectPen,
                    onEditPen = viewModel::editPen,
                    onSelectTool = viewModel::setTool,
                    onFingerInputMode = viewModel::setFingerInputMode,
                    onToggleZoomLock = viewModel::toggleZoomLock,
                    chrome = chrome,
                    onCycleChrome = { chrome = chrome.next() },
                    onAppendPage = viewModel::appendPage,
                    focusMode = focusMode,
                    frozen = frozen,
                    onHideControls = { focusMode = true },
                    onShowControls = { focusMode = false },
                    onEraserRadius = viewModel::setEraserRadius,
                    onBack = leaveNote,
                    onPages = { showPages = true },
                    attachments = state.attachments,
                    playingPath = playing,
                    onPlayAttachment = { path ->
                        player.toggle(path) { playing = null }
                        playing = player.playingPath
                    },
                    onRemoveAttachment = viewModel::removeAttachment,
                    onMore = { overflow = true },
                    inputTool = viewModel::inputTool,
                    pictures = pictures,
                    pictureActions = pictureActions,
                )

                // Anchored under the quick bar, where the button that opens it sits.
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 8.dp, top = (com.example.fucknotes.ui.editor.ink.ToolbarLayout.BAR_DP + 16f).dp)
                ) {
                    EditorMenu(
                        expanded = overflow,
                        state = state,
                        viewModel = viewModel,
                        context = context,
                        onDismiss = { overflow = false },
                        onColor = { showColor = true },
                        onPaper = { showPaper = true },
                        onTags = { showTagDialog = true },
                        onHighlighter = { quickHighlighterVisible = true },
                        onToolbarItems = { showToolbarItems = true },
                        onToolbarPosition = { showToolbarPosition = true },
                        onToggleReadingLock = viewModel::toggleReadingLock,
                        onInsertImagePage = if (state.type == NoteType.NOTEBOOK) {
                            { pickImagePage.launch(arrayOf("image/*")) }
                        } else null,
                        onPdf = exportPdf,
                        onAddImage = { pickImage.launch(arrayOf("image/*")) },
                        onPageImages = { showPageImages = true },
                        onExport = { showExport = true },
                        onDelete = { showDeleteConfirm = true },
                        onOpenNote = onOpenNote,
                        onSplit = onSplit,
                        onYouTube = { showYouTube = true },
                    )
                }
            } else {
                TypedEditor(
                    state = state,
                    viewModel = viewModel,
                    playingPath = playing,
                    onPlay = { path ->
                        player.toggle(path) { playing = null }
                        playing = player.playingPath
                    },
                    onAddTag = { showTagDialog = true },
                    contentScroll = contentScroll,
                ) {
                    // Layered ink over a typed note: the same surface, transparent, with no paper
                    // of its own so the words underneath stay visible.
                    InkSurface(
                        strokes = inkStrokes,
                        shownStrokes = shownInk,
                        load = inkLoad,
                        camera = camera,
                        tool = state.effectiveTool,
                        colorArgb = state.activePen.colorArgb,
                        widthDp = state.activePen.widthDp,
                        enabled = state.inkActive,
                        fingerInputMode = state.fingerInputMode,
                        zoomLocked = state.zoomLocked,
                        eraserRadius = state.eraserRadius.toFloat(),
                        notebook = false,
                        paperStyle = PaperStyle.PLAIN,
                        pageSpec = state.page,
                        ruleColor = state.lineColorArgb.paperColorOr(DefaultRuleColor),
                        ruleSpacingDp = state.ruleSpacingDp,
                        deskColor = MaterialTheme.brand.desk,
                        onStrokesFinished = viewModel::commitStrokes,
                        contentVersion = viewModel.contentVersion,
                        onWetInk = viewModel::setWetInk,
                        onErase = viewModel::eraseStrokes,
                        onToggleEraser = viewModel::toggleEraser,
                        modifier = Modifier.fillMaxSize(),
                        pageColor = androidx.compose.ui.graphics.Color.Transparent,
                        darkReader = state.darkReader,
                        contentScroll = contentScroll,
                        shape = state.shape, onShapeFinished = viewModel::commitShape,
                        sketchyShapes = state.sketchyShapes,
                        lasso = typedLasso, onMoveStrokes = viewModel::moveStrokes,
                        inputTool = viewModel::inputTool,
                    )
                    if (typedLasso.active) LassoActions(
                        lasso = typedLasso, strokes = inkStrokes, camera = camera,
                        onDelete = { viewModel.eraseStrokes(typedLasso.selection); typedLasso.clear() },
                        onDuplicate = { typedLasso.selection = viewModel.duplicateStrokes(typedLasso.selection, 24f, 24f) },
                        onColor = { recolorSelection = typedLasso.selection; showStrokeColor = true },
                        onDismiss = typedLasso::clear,
                    )
                }
                if (!focusMode && state.inkActive && verticalToolbar) {
                    val left = state.toolbarPosition == ToolbarPosition.LEFT
                    Box(Modifier.align(if (left) AbsoluteAlignment.TopLeft else AbsoluteAlignment.TopRight).padding(8.dp)) {
                        typedToolbar()
                    }
                }
            }
        }
    }

    if (showColor) {
        ColorPickerDialog(
            selected = state.colorArgb,
            onDismiss = { showColor = false },
            onPick = { viewModel.setColor(it); showColor = false },
        )
    }

    if (showStrokeColor) {
        ColorPickerDialog(
            selected = recolorSelection.firstOrNull()?.let { viewModel.strokes.getOrNull(it) }
                ?.stroke?.brush?.colorIntArgb?.or(0xFF000000.toInt()) ?: state.activePen.colorArgb,
            title = "Stroke colour",
            colors = InkColors,
            onDismiss = { showStrokeColor = false },
            onPick = {
                viewModel.recolorStrokes(recolorSelection, it)
                recolorSelection = emptySet()
                showStrokeColor = false
            },
        )
    }

    if (showToolbarItems) {
        ToolbarItemsDialog(
            pens = state.pens,
            hidden = state.hiddenToolbarItems,
            darkReader = state.darkReader,
            onToggle = viewModel::setToolbarItemHidden,
            onShowAll = viewModel::showAllToolbarItems,
            onDismiss = { showToolbarItems = false },
        )
    }

    if (showToolbarPosition) {
        ToolbarPositionDialog(
            selected = state.toolbarPosition,
            onSelect = { viewModel.setToolbarPosition(it); showToolbarPosition = false },
            onDismiss = { showToolbarPosition = false },
        )
    }

    if (showPaper) {
        PaperSheet(
            style = state.paperStyle,
            paperColorArgb = state.colorArgb,
            lineColorArgb = state.lineColorArgb,
            spacingDp = state.lineSpacingDp,
            page = state.page,
            notebook = state.type == NoteType.NOTEBOOK,
            dark = state.darkReader,
            onStyle = viewModel::setPaperStyle,
            onPaperColor = viewModel::setColor,
            onLineColor = viewModel::setLineColor,
            onSpacing = viewModel::setLineSpacing,
            onPage = viewModel::setPageSpec,
            onDismiss = { showPaper = false },
        )
    }

    if (showPageImages) {
        val index = if (state.type == NoteType.NOTEBOOK) camera.pageAtCentre(state.page)
            .coerceIn(0, (viewModel.pageCount - 1).coerceAtLeast(0)) else 0
        PageImagesSheet(
            images = state.attachments.filter { it.pageIndex == index },
            onEdit = { showPageImages = false; pictures.select(it) }, onRemove = viewModel::removePicture,
            onDismiss = { showPageImages = false },
        )
    }

    if (viewModel.editingPages) {
        com.example.fucknotes.ui.components.ProgressDialog("Updating pages", "Saving handwriting and images…")
    }

    if (showPages) {
        val current = camera.pageAtCentre(state.page).coerceIn(0, viewModel.pageCount - 1)
        PagesSheet(
            darkReader = state.darkReader,
            pageCount = viewModel.pageCount,
            currentPage = current,
            style = state.paperStyle,
            paperColorArgb = state.colorArgb,
            lineColorArgb = state.lineColorArgb,
            spacingDp = state.ruleSpacingDp,
            page = state.page,
            strokes = viewModel.strokes,
            load = viewModel.inkLoad,
            attachments = state.attachments,
            onGoToPage = { index ->
                camera.goToPage(index, state.page)
                showPages = false
            },
            onEdit = { edit ->
                // Rearranging usually takes more than one move.
                if (edit !is com.example.fucknotes.data.ink.NotebookPageEdit.Move) showPages = false
                viewModel.editPages(edit) {
                    val next = edit.destination(current) ?: current.coerceAtMost(viewModel.pageCount - 1)
                    if (next != current) {
                        val dy = (current - next) * com.example.fucknotes.data.ink.NotebookLayout.strideOf(state.page)
                        camera.panBy(androidx.compose.ui.geometry.Offset(0f, dy * camera.scale))
                    }
                }
            },
            onDismiss = { showPages = false },
        )
    }

    if (showExport) {
        ExportDialog(
            onDismiss = { showExport = false },
            formats = ExportFormat.of(state.type),
            onExport = { format ->
                showExport = false
                viewModel.export(format) { file, mime ->
                    context.startActivity(
                        Intent.createChooser(viewModel.shareIntentFor(file, mime), "Export note")
                    )
                }
            },
        )
    }

    if (showYouTube) {
        YouTubeDialog(onDismiss = { showYouTube = false }) {
            youtubeId = it
            showYouTube = false
        }
    }

    if (showTagDialog) {
        TextPromptDialog(
            title = "Add tag",
            label = "Tag name",
            confirmText = "Add",
            supportingText = "Tags group notes across notebooks.",
            onDismiss = { showTagDialog = false },
            onConfirm = { viewModel.addTag(it); showTagDialog = false },
        )
    }

    if (showDeleteConfirm) {
        ConfirmDialog(
            title = "Move to trash?",
            message = "The note stays in Trash for 30 days before it is removed for good.",
            confirmText = "Move to trash",
            destructive = true,
            onDismiss = { showDeleteConfirm = false },
            onConfirm = {
                showDeleteConfirm = false
                OpenTabs.forget(state.noteId)
                viewModel.trash(onBack)
            },
        )
    }

}

/**
 * The overflow menu, wired to the view model.
 *
 * Both layouts open the same menu from different corners, so the wiring lives in one place rather
 * than being repeated at each anchor.
 */
@Composable
private fun EditorMenu(
    expanded: Boolean,
    state: EditorUiState,
    viewModel: EditorViewModel,
    context: android.content.Context,
    onDismiss: () -> Unit,
    onColor: () -> Unit,
    onPaper: () -> Unit,
    onTags: () -> Unit,
    onAddImage: () -> Unit,
    onPageImages: (() -> Unit)?,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    onOpenNote: (Long) -> Unit,
    onSplit: () -> Unit,
    onYouTube: () -> Unit,
    onPdf: () -> Unit = {},
    onHighlighter: (() -> Unit)? = null,
    onToolbarItems: (() -> Unit)? = null,
    onToolbarPosition: (() -> Unit)? = null,
    onToggleReadingLock: (() -> Unit)? = null,
    onInsertImagePage: (() -> Unit)? = null,
) {
    EditorOverflowMenu(
        expanded = expanded,
        onHighlighter = onHighlighter?.let { action -> { onDismiss(); action() } },
        onToolbarItems = onToolbarItems?.let { action -> { onDismiss(); action() } },
        onToolbarPosition = onToolbarPosition?.let { action -> { onDismiss(); action() } },
        onInsertImagePage = onInsertImagePage?.let { action -> { onDismiss(); action() } },
        lockReadingMode = state.lockReadingMode,
        onToggleReadingLock = onToggleReadingLock?.let { action -> { onDismiss(); action() } },
        onDismiss = onDismiss,
        onColor = { onDismiss(); onColor() },
        onPaper = { onDismiss(); onPaper() },
        onTags = { onDismiss(); onTags() },
        onAddImage = { onDismiss(); onAddImage() },
        onPageImages = onPageImages?.let { action -> { onDismiss(); action() } },
        onExport = { onDismiss(); onExport() },
        onExportPdf = { onDismiss(); onPdf() },
        onShareText = {
            onDismiss()
            viewModel.shareAsText { text ->
                context.startActivity(
                    Intent.createChooser(
                        Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, text)
                        },
                        "Share note",
                    )
                )
            }
        },
        onDuplicate = { onDismiss(); viewModel.duplicate(onOpenNote) },
        onSplit = { onDismiss(); onSplit() },
        onYouTube = { onDismiss(); onYouTube() },
        onDelete = { onDismiss(); onDelete() },
        darkReader = state.darkReader,
        onToggleDarkReader = { onDismiss(); viewModel.toggleDarkReader() },
    )
}

@Composable
private fun SplitEditorLayout(
    primary: NotePane,
    secondary: NotePane,
    onBack: () -> Unit,
    onOpenNote: (Long) -> Unit,
    onCloseSplit: () -> Unit,
    onChooseSecondary: () -> Unit,
) {
    var activePane by rememberSaveable(secondary.noteId) { mutableStateOf(0) }
    var lockedPane by rememberSaveable(secondary.noteId) { mutableStateOf(-1) }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val pane: @Composable (Int, Modifier) -> Unit = { index, paneModifier ->
        val note = if (index == 0) primary else secondary
        val locked = lockedPane == index
        val back = if (index == 0) onBack else ({ secondary.flushPendingSave(); onCloseSplit() })
        val active = !locked && activePane == index
        val activate = { if (!locked) activePane = index }
        androidx.compose.runtime.key(note) {
            PageTheme(note.dark()) {
                Box(paneModifier) {
                    when (note) {
                        is NotePane.Page -> EditorContent(
                            viewModel = note.viewModel, onBack = back,
                            onOpenNote = onOpenNote, onSplit = onChooseSecondary,
                            modifier = Modifier.fillMaxSize(), showTabs = false, frozen = locked,
                            penButtonsEnabled = active,
                            onActivate = activate,
                        )
                        is NotePane.Document -> DocumentScreen(
                            note.viewModel, back, onOpenNote, onSplit = onChooseSecondary,
                            showTabs = false, active = active, onActivate = activate,
                        )
                    }
                    // Intercept before the page or its floating buttons see the first contact.
                    if (locked) Box(Modifier.fillMaxSize().pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                        }
                    })
                }
            }
        }
    }
    val closeSplit = {
        secondary.flushPendingSave()
        onCloseSplit()
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val orientation = splitOrientation(maxWidth.value, maxHeight.value)
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val stacked = orientation == SplitOrientation.STACKED
                val names = if (stacked) listOf("top", "bottom") else listOf("left", "right")
                names.forEachIndexed { index, name ->
                    val locked = lockedPane == index
                    TextButton(onClick = {
                        focus.clearFocus(force = true)
                        lockedPane = if (locked) -1 else index
                        if (!locked) activePane = 1 - index
                    }) {
                        Icon(if (locked) Icons.Outlined.Lock else Icons.Outlined.LockOpen,
                            contentDescription = if (locked) "Unlock $name pane" else "Lock $name pane")
                        Text(name.replaceFirstChar { it.uppercase() })
                    }
                }
                TextButton(onClick = onChooseSecondary, modifier = Modifier.weight(1f)) {
                    Text(secondary.title().ifBlank { "Choose note" }, maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
                IconButton(onClick = closeSplit) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close split screen")
                }
            }
            HorizontalDivider()

            when (orientation) {
                SplitOrientation.SIDE_BY_SIDE -> Row(Modifier.fillMaxSize()) {
                    pane(0, Modifier.weight(1f).fillMaxHeight())
                    VerticalDivider(Modifier.fillMaxHeight())
                    pane(1, Modifier.weight(1f).fillMaxHeight())
                }
                SplitOrientation.STACKED -> Column(Modifier.fillMaxSize()) {
                    pane(0, Modifier.weight(1f).fillMaxWidth())
                    HorizontalDivider()
                    pane(1, Modifier.weight(1f).fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun SplitNotePicker(
    currentNoteId: Long,
    onSelect: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val shelfNotes by remember(context) {
        ServiceLocator.notes(context).observeShelf(null, inFolderView = false, archived = false, sort = SortOrder.UPDATED_DESC)
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val openTabs = OpenTabs.tabs
    val choices = remember(currentNoteId, openTabs, shelfNotes) {
        splitNoteChoices(
            currentNoteId = currentNoteId,
            openTabs = openTabs,
            shelfNotes = shelfNotes.map { SplitNoteChoice(it.id, it.title) },
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose the second note") },
        text = {
            if (choices.isEmpty()) {
                Text("Open another note first, then choose it here.")
            } else {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    choices.forEach { choice ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onSelect(choice.noteId) }
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(choice.title, Modifier.weight(1f))
                            if (choice.isOpen) {
                                Text(
                                    "Open",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
