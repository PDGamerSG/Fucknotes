package com.example.fucknotes.ui.editor

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.fucknotes.ServiceLocator
import com.example.fucknotes.data.db.AttachmentEntity
import com.example.fucknotes.data.db.NoteEntity
import com.example.fucknotes.data.db.TagEntity
import androidx.ink.strokes.Stroke
import com.example.fucknotes.data.ink.DEFAULT_RULE_SPACING_DP
import com.example.fucknotes.data.ink.InkCodec
import kotlinx.coroutines.async
import com.example.fucknotes.data.ink.InkCache
import com.example.fucknotes.data.ink.InkStroke
import com.example.fucknotes.data.ink.PageSpec
import com.example.fucknotes.data.ink.NotebookLayout
import com.example.fucknotes.data.ink.insertedPageIndex
import com.example.fucknotes.data.ink.NotebookPageEdit
import com.example.fucknotes.data.ink.InkShape
import com.example.fucknotes.ui.editor.ink.ToolbarLayout
import com.example.fucknotes.ui.editor.ink.ToolbarTool
import com.example.fucknotes.data.model.AttachmentType
import com.example.fucknotes.data.model.ChecklistItem
import com.example.fucknotes.data.model.DefaultPenTray
import com.example.fucknotes.data.model.FingerInputMode
import com.example.fucknotes.data.model.InkTool
import com.example.fucknotes.data.model.NoteType
import com.example.fucknotes.data.model.MAX_NOTEBOOK_PAGES
import com.example.fucknotes.data.model.PageAppearance
import com.example.fucknotes.data.model.PaperStyle
import com.example.fucknotes.data.model.PenPreset
import com.example.fucknotes.data.model.PenButton
import com.example.fucknotes.data.model.PenButtonAction
import com.example.fucknotes.data.model.nextPenColorIndex
import com.example.fucknotes.data.model.ToolbarPosition
import com.example.fucknotes.input.PenButtonEvent
import com.example.fucknotes.export.ExportFormat
import com.example.fucknotes.export.NoteExporter
import com.example.fucknotes.media.AudioRecorder
import com.example.fucknotes.media.MediaStore
import com.example.fucknotes.media.PictureBaker
import com.example.fucknotes.reminder.ReminderScheduler
import com.example.fucknotes.ui.common.Milestones
import com.example.fucknotes.ui.editor.ink.InkBuilders
import com.example.fucknotes.ui.editor.ink.InkLoad
import com.example.fucknotes.ui.editor.ink.PageInkLayers
import com.example.fucknotes.ui.editor.ink.PageInkStore
import com.example.fucknotes.ui.editor.ink.PictureGeometry
import com.example.fucknotes.ui.editor.ink.Sheet
import com.example.fucknotes.ui.editor.ink.loadPageImage
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

data class EditorUiState(
    val loaded: Boolean = false,
    val removed: Boolean = false,
    val noteId: Long = 0,
    val title: String = "",
    val body: String = "",
    val type: NoteType = NoteType.TEXT,
    val checklist: List<ChecklistItem> = emptyList(),
    val paperStyle: PaperStyle = PaperStyle.PLAIN,
    val colorArgb: Int = 0,
    /** 0 keeps the default rule tone. */
    val lineColorArgb: Int = 0,
    /** 0 keeps the default rule spacing. */
    val lineSpacingDp: Int = 0,
    /** Sheet size and direction; only a notebook has sheets to size. */
    val page: PageSpec = PageSpec.Default,
    val pinned: Boolean = false,
    val locked: Boolean = false,
    val archived: Boolean = false,
    val reminderAt: Long? = null,
    val updatedAt: Long = 0,
    val attachments: List<AttachmentEntity> = emptyList(),
    val tags: List<TagEntity> = emptyList(),
    // Ink editing state
    val inkMode: Boolean = false,
    val tool: InkTool = InkTool.PEN,
    val shape: InkShape = InkShape.RECTANGLE,
    /** Shapes are drawn hand-drawn style rather than with exact geometry; app-wide. */
    val sketchyShapes: Boolean = true,
    /** Pen-bar items put away from the ⋯ menu; app-wide. See [ToolbarLayout]. */
    val hiddenToolbarItems: Set<String> = emptySet(),
    val toolbarPosition: ToolbarPosition = ToolbarPosition.TOP,
    val lockReadingMode: Boolean = true,
    val pens: List<PenPreset> = DefaultPenTray,
    val selectedPen: Int = 0,
    /** Mirrors the app-wide finger mode without changing the selected stylus tool. */
    val fingerInputMode: FingerInputMode = FingerInputMode.DRAW,
    /** Mirrors the app-wide setting; true pins the page scale against stray pinches. */
    val zoomLocked: Boolean = false,
    val autoHideControls: Boolean = true,
    val eraserRadius: Int = 6,
    /** This note's own light-or-dark choice; FOLLOW takes the app-wide setting. */
    val appearance: PageAppearance = PageAppearance.FOLLOW,
    /** Mirrors the app-wide "Dark mode for pages" setting, which a FOLLOW note takes. */
    val appDarkReader: Boolean = false,
    /** Actions assigned to the physical Xiaomi Pen controls. */
    val penPrimaryAction: PenButtonAction = PenButtonAction.TOGGLE_ERASER,
    val penSecondaryAction: PenButtonAction = PenButtonAction.CYCLE_PEN_COLOR,
    val penTertiaryAction: PenButtonAction = PenButtonAction.REDO,
    val heldEraserButtons: Set<PenButton> = emptySet(),
    val recording: Boolean = false,
    val recordingElapsedMs: Long = 0,
    val message: String? = null,
) {
    /**
     * Whether the writing surface takes input.
     *
     * A canvas or notebook note is nothing but its ink, so writing is never off there whatever the
     * layered-ink toggle says; on a text note it follows the toggle.
     */
    val inkActive: Boolean get() = inkMode || type.isInk

    val effectiveTool: InkTool get() = if (heldEraserButtons.isEmpty()) tool else InkTool.ERASER

    /** Night colours for this note's pages. */
    val darkReader: Boolean get() = appearance.isDark(appDarkReader)

    /** The pen the brush tools draw with. Falls back to the first slot if an index goes stale. */
    val activePen: PenPreset get() = pens.getOrElse(selectedPen) { DefaultPenTray.first() }
    /** The rule spacing to draw with, in world units. */
    val ruleSpacingDp: Float get() = lineSpacingDp.takeIf { it > 0 }?.toFloat() ?: DEFAULT_RULE_SPACING_DP
}

class EditorViewModel(app: Application, private val noteId: Long) : AndroidViewModel(app) {

    internal val readingPosition = ReadingPosition(app, noteId)
    private val repo = ServiceLocator.notes(app)
    private val settings = ServiceLocator.settings(app)
    private val exporter = NoteExporter(app, repo)
    private val recorder = AudioRecorder(app)

    private val _state = MutableStateFlow(EditorUiState(noteId = noteId))
    val state: StateFlow<EditorUiState> = _state.asStateFlow()

    /**
     * Ink lives in Compose snapshot state rather than in [state].
     *
     * `InProgressStrokes` hands finished strokes back on the UI thread and requires them to be
     * rendered by the dry layer in that same run loop. Routing them through a [StateFlow] adds a
     * collect hop, so for a frame the stroke belongs to neither layer and the page blinks. Writing
     * snapshot state directly in the callback keeps the handoff seamless.
     */
    var strokes: List<InkStroke> by mutableStateOf(emptyList())
        private set

    var canUndoInk: Boolean by mutableStateOf(false)
        private set

    var canRedoInk: Boolean by mutableStateOf(false)
        private set

    /**
     * How many sheets the notebook currently holds.
     *
     * Pages are implicit — a notebook is as long as its ink reaches — so this is derived from the
     * stroke bounds rather than stored, and kept as snapshot state next to [strokes] so the page
     * counter updates in the same frame a stroke lands on a new sheet.
     */
    // Pages are created explicitly from the page controls. Deriving this from stroke bounds makes
    // camera settling or legacy screen coordinates create phantom pages on an empty notebook.
    var pageCount: Int by mutableStateOf(1)
        private set

    /**
     * Undo history as whole-page snapshots.
     *
     * Snapshots share their [InkStroke] elements, so a step costs one list header rather than a
     * copy of the ink; that buys correct undo for erases and clears, not just for the last stroke.
     */
    /** One step back: the ink as it was, or one picture as it was and as it became. */
    private sealed interface Step {
        class Ink(val strokes: List<InkStroke>) : Step
        class Picture(val before: AttachmentEntity?, val after: AttachmentEntity?) : Step
    }

    private val undoStack = ArrayDeque<Step>()
    private val redoStack = ArrayDeque<Step>()

    private val saveMutex = Mutex()
    private var saveJob: Job? = null
    private var inkJob: Job? = null
    private var wetInk = false
    private val openEditor = ServiceLocator.openNotes.open(noteId, ::reloadFromSync, ::saveNow)

    internal var contentVersion by mutableStateOf(0L)
        private set
    private var penSaveJob: Job? = null
    private var recordingTicker: Job? = null

    /** Set once the app-wide tray has arrived, so only the first copy may choose the tool. */
    private var trayRestored = false

    /** The pen-tray slot to restore when the page-level highlighter shortcut is switched off. */
    private var quickHighlighterPreviousPen: Int? = null

    /** Set when the ink changed, so an autosave triggered by typing does not re-encode the page. */
    private var inkDirty = false
    private var encodedInk = ""

    /** The ink in the database, as far as this editor has read or written it. */
    private var storedInk = ""

    /**
     * False until every stored stroke is on the page. Ink is streamed in after the page shows,
     * and a save in that window must keep the stored JSON as it is: encoding the half-built list
     * would write a note with its tail cut off.
     */
    private var inkLoaded by mutableStateOf(false)

    var editingPages by mutableStateOf(false)
        private set

    private val pictures = PageInkStore(app, noteId)

    /** Where the stored ink stands. Until it is all built, the pages show their stored pictures. */
    internal var inkLoad by mutableStateOf(InkLoad(loading = true, store = pictures))
        private set

    /**
     * Builds the stored strokes away from the main thread. Until they are all there [strokes]
     * holds only what is being written now, and the stored ink then goes in front of it in one
     * step — so the note can be written on at once, and no save or undo ever sees half a page.
     */
    private fun loadInk(json: String, page: PageSpec) = viewModelScope.launch {
        val hadPictures = inkLoad.pictures != null
        val stored = withContext(InkBuilders) {
            val opened = InkCodec.parse(json).chunked(256)
                .map { part -> async { part.mapNotNull(InkCodec::open) } }.awaitAll().flatten()
            // A long notebook builds outlines page by page as they are drawn. Without a picture the
            // page being opened needs them at once, and an endless canvas always draws them all.
            val paged = _state.value.type == NoteType.NOTEBOOK && opened.size >= PageInkLayers.MIN_STROKES
            if (!paged || !hadPictures) opened.filter { !paged || it.near(page) }.chunked(48)
                .map { part -> async { part.forEach { it.stroke } } }.awaitAll()
            opened
        }
        // History recorded meanwhile knew only the new strokes; the stored ones were there too.
        for (stack in listOf(undoStack, redoStack)) for (i in stack.indices) {
            (stack[i] as? Step.Ink)?.let { stack[i] = Step.Ink(stored + it.strokes) }
        }
        strokes = if (strokes.isEmpty()) stored else stored + strokes
        inkLoad = InkLoad(loading = false, store = pictures, stored = stored.size)
        inkLoaded = true
        if (!inkDirty) {
            InkCache.put(noteId, json, strokes)
            if (!hadPictures) publishPictures()
        } else scheduleSave()
        // Shown from their pictures until now; the pen, the eraser and a zoom want the real thing.
        if (hadPictures) withContext(InkBuilders) { stored.forEach { if (it.near(page)) it.stroke } }
    }

    /** On the page this notebook was left at, or next to it. */
    private fun InkStroke.near(page: PageSpec): Boolean {
        val box = bounds ?: return true
        val centre = readingPosition.camera.pageAtCentre(page)
        return NotebookLayout.pageIndexAt(box.yMax, page) >= centre - 1 && NotebookLayout.pageIndexAt(box.yMin, page) <= centre + 1
    }

    /** Leaves pictures of the pages behind, so the note opens on them next time. */
    private fun publishPictures() {
        val s = _state.value
        if (!s.loaded || !inkLoaded || inkDirty || s.type != NoteType.NOTEBOOK) return
        val camera = readingPosition.camera
        pictures.publish(PageInkStore.keyOf(encodedInk), strokes, s.page, pageCount, s.darkReader,
            camera.pageAtCentre(s.page), camera.scale)
    }

    init {
        // Stylus-only is a property of the user's hardware, and the pen tray of the pens the user
        // set up — neither belongs to one note, so both are kept app-wide and observed rather than
        // copied in once. A copy that matches what is already here is dropped by the StateFlow.
        viewModelScope.launch {
            settings.settings.collect { s ->
                val current = _state.value
                val index = s.selectedPen.coerceIn(0, s.penTray.lastIndex.coerceAtLeast(0))
                _state.value = current.copy(
                    fingerInputMode = s.fingerInputMode,
                    zoomLocked = s.zoomLocked,
                    autoHideControls = s.autoHideControls,
                    eraserRadius = s.eraserRadius,
                    appDarkReader = s.darkReader,
                    sketchyShapes = s.sketchyShapes,
                    hiddenToolbarItems = s.hiddenToolbarItems,
                    toolbarPosition = s.toolbarPosition,
                    lockReadingMode = s.lockReadingMode,
                    pens = s.penTray,
                    selectedPen = index,
                    penPrimaryAction = s.penPrimaryAction,
                    penSecondaryAction = s.penSecondaryAction,
                    penTertiaryAction = s.penTertiaryAction,
                    // The restored slot picks the tool once, as the note opens. After that the
                    // user's current tool stands: a later tray write must not take the eraser out
                    // of their hand mid-page.
                    tool = if (trayRestored) current.tool
                    else s.penTray.getOrNull(index)?.tool ?: current.tool,
                )
                trayRestored = true
            }
        }

        viewModelScope.launch {
            val version = contentVersion
            val note = repo.getNote(noteId)
            if (note == null || note.deletedAt != null) {
                if (version == contentVersion) _state.value = _state.value.copy(removed = true)
                return@launch
            }
            val page = PageSpec.decode(note.pageFormat)
            val appDark = settings.settings.first().darkReader
            val cached = InkCache.get(noteId, note.drawingJson)
            val stored = if (cached == null && note.type == NoteType.NOTEBOOK) withContext(Dispatchers.IO) {
                pictures.open(PageInkStore.keyOf(note.drawingJson), page, note.appearance.isDark(appDark))
            } else null
            // A sync can commit while the initial database read or saved picture load is suspended.
            if (version == contentVersion) showNote(note, appDark, cached, stored, opening = true)
        }
        repo.observeAttachments(noteId)
            // Mid-write the list is older than the page; the last write reads it again.
            .onEach { list -> if (pictureWrites == 0) _state.value = _state.value.copy(attachments = list) }
            .launchIn(viewModelScope)
        repo.observeTagsForNote(noteId)
            .onEach { list -> _state.value = _state.value.copy(tags = list) }
            .launchIn(viewModelScope)
    }

    private fun reloadFromSync(note: NoteEntity?) {
        contentVersion++
        undoStack.clear()
        redoStack.clear()
        canUndoInk = false
        canRedoInk = false
        if (note == null || note.deletedAt != null) {
            inkJob?.cancel()
            _state.value = _state.value.copy(removed = true)
            return
        }
        showNote(note, _state.value.appDarkReader, InkCache.get(noteId, note.drawingJson))
    }

    /**
     * Replace the document in place. Camera, scroll and tool state belong to this editor, and
     * an old decode job must never finish on top of newly downloaded ink.
     */
    private fun showNote(
        note: NoteEntity, appDark: Boolean, cached: List<InkStroke>?,
        stored: PageInkStore.Pictures? = null, opening: Boolean = false,
    ) {
        val current = _state.value
        val page = PageSpec.decode(note.pageFormat)
        storedInk = note.drawingJson
        val rebuild = opening || !current.loaded || note.drawingJson != encodedInk || page != current.page
        if (rebuild) {
            inkJob?.cancel()
            encodedInk = note.drawingJson
            inkDirty = false
            strokes = cached.orEmpty()
            inkLoaded = cached != null
            inkLoad = InkLoad(loading = !inkLoaded, store = pictures, pictures = stored, stored = strokes.size)
        }
        reachedPages = note.pageCount.coerceIn(1, MAX_NOTEBOOK_PAGES)
        pagesExplicitlyCreated = note.pagesExplicitlyCreated
        recountPages()
        _state.value = current.copy(
            loaded = true, title = note.title, body = note.body, type = note.type,
            checklist = repo.checklistOf(note), paperStyle = note.paperStyle, colorArgb = note.colorArgb,
            lineColorArgb = note.lineColorArgb, lineSpacingDp = note.lineSpacingDp, page = page,
            appDarkReader = appDark, appearance = note.appearance, pinned = note.pinned, locked = note.locked,
            archived = note.archived, reminderAt = note.reminderAt, updatedAt = note.updatedAt,
            inkMode = if (!current.loaded) note.type.isInk else current.inkMode,
        )
        if (rebuild && !inkLoaded) inkJob = loadInk(note.drawingJson, page)
    }

    /** Mark the note before changing editor memory, including the synchronous wet-to-dry callback. */
    private fun editContent(edit: () -> Unit) = openEditor.edit {
        if (!_state.value.loaded || _state.value.removed) return@edit
        openEditor.busy = true
        try {
            edit()
        } finally {
            reportBusy()
        }
    }

    private fun editSelection(edit: () -> Unit) {
        val version = contentVersion
        editContent { if (version == contentVersion) edit() }
    }

    internal fun setWetInk(active: Boolean) {
        wetInk = active
        reportBusy()
    }

    private fun reportBusy() {
        openEditor.busy = revision != savedRevision || wetInk || editingPages || pictureWrites > 0 ||
            _state.value.recording
    }

    // ---- text --------------------------------------------------------------

    fun setTitle(value: String) = editContent {
        _state.value = _state.value.copy(title = value)
        scheduleSave()
    }

    fun setBody(value: String) = editContent {
        _state.value = _state.value.copy(body = value)
        scheduleSave()
    }

    // ---- checklist ---------------------------------------------------------

    fun addChecklistItem(text: String = "") = editContent {
        val item = ChecklistItem(id = UUID.randomUUID().toString(), text = text)
        _state.value = _state.value.copy(checklist = _state.value.checklist + item)
        scheduleSave()
    }

    fun updateChecklistItem(id: String, text: String) = editContent {
        _state.value = _state.value.copy(
            checklist = _state.value.checklist.map { if (it.id == id) it.copy(text = text) else it }
        )
        scheduleSave()
    }

    fun toggleChecklistItem(id: String) = editContent {
        _state.value = _state.value.copy(
            checklist = _state.value.checklist.map { if (it.id == id) it.copy(checked = !it.checked) else it }
        )
        scheduleSave()
    }

    fun removeChecklistItem(id: String) = editContent {
        _state.value = _state.value.copy(checklist = _state.value.checklist.filterNot { it.id == id })
        scheduleSave()
    }

    fun moveChecklistItem(from: Int, to: Int) = editContent {
        val items = _state.value.checklist.toMutableList()
        if (from !in items.indices || to !in items.indices) return@editContent
        items.add(to, items.removeAt(from))
        _state.value = _state.value.copy(checklist = items)
        scheduleSave()
    }

    fun uncheckAll() = editContent {
        _state.value = _state.value.copy(checklist = _state.value.checklist.map { it.copy(checked = false) })
        scheduleSave()
    }

    fun deleteCheckedItems() = editContent {
        _state.value = _state.value.copy(checklist = _state.value.checklist.filterNot { it.checked })
        scheduleSave()
    }

    /** Turns a text note into a checklist by splitting on newlines, and back by joining them. */
    fun convertType(target: NoteType) = editContent {
        val s = _state.value
        when {
            s.type == target -> return@editContent

            target == NoteType.CHECKLIST -> _state.value = s.copy(
                type = target,
                checklist = s.body.lines().filter { it.isNotBlank() }.map {
                    ChecklistItem(UUID.randomUUID().toString(), it.trim())
                },
                body = "",
                inkMode = false,
            )

            target == NoteType.TEXT -> _state.value = s.copy(
                type = target,
                body = if (s.type == NoteType.CHECKLIST) s.checklist.joinToString("\n") { it.text } else s.body,
                checklist = emptyList(),
                inkMode = false,
            )

            // Canvas and notebook differ only in how the page is laid out, so switching between
            // them keeps the ink exactly where it is.
            target.isInk -> _state.value = s.copy(type = target, inkMode = true)
        }
        scheduleSave()
    }

    // ---- ink ---------------------------------------------------------------

    fun setInkMode(on: Boolean) {
        _state.value = _state.value.copy(inkMode = on)
    }

    fun setTool(tool: InkTool) {
        // Tapping an active eraser or pan button a second time returns to the last pen.
        val next = if (_state.value.tool == tool && !tool.isBrush) _state.value.activePen.tool else tool
        if (next.isBrush) {
            // A tool shortcut (including a Xiaomi Pen button) should also move the tray selection
            // to a slot of that family. Otherwise a Marker action would leave the blue Pen slot
            // highlighted and silently use its colour and width.
            val index = _state.value.pens.indexOfFirst { it.tool == next }
            if (index >= 0) {
                _state.value = _state.value.copy(selectedPen = index, tool = next)
                viewModelScope.launch { settings.setSelectedPen(index) }
            } else {
                _state.value = _state.value.copy(tool = _state.value.activePen.tool)
            }
        } else {
            _state.value = _state.value.copy(tool = next)
        }
    }

    /** Toggles the page-level highlighter shortcut while preserving the brush the user had out. */
    fun toggleQuickHighlighter() {
        val current = _state.value
        if (current.tool == InkTool.HIGHLIGHTER) {
            val previous = quickHighlighterPreviousPen
                ?.takeIf { index -> current.pens.getOrNull(index)?.tool?.let { it.isBrush && it != InkTool.HIGHLIGHTER } == true }
            val fallback = current.pens.indexOfFirst { it.tool.isBrush && it.tool != InkTool.HIGHLIGHTER }
            when {
                previous != null -> selectPen(previous)
                fallback >= 0 -> selectPen(fallback)
                else -> setTool(InkTool.PEN)
            }
            quickHighlighterPreviousPen = null
        } else {
            quickHighlighterPreviousPen = current.selectedPen
            setTool(InkTool.HIGHLIGHTER)
        }
    }

    /**
     * The double-tap swap: eraser out, then the pen back.
     *
     * Unlike [setTool] this returns to the pen actually in the tray slot rather than to a plain
     * pen, so a double tap in the middle of a highlighter pass gives the highlighter back.
     */
    fun toggleEraser() {
        val s = _state.value
        _state.value = s.copy(tool = if (s.tool == InkTool.ERASER) s.activePen.tool else InkTool.ERASER)
    }

    /** Applies the action assigned to a physical Xiaomi Pen button. */
    fun handlePenButton(event: PenButtonEvent) {
        val button = when (event) {
            is PenButtonEvent.Released -> {
                val current = _state.value
                if (event.button in current.heldEraserButtons) {
                    _state.value = current.copy(heldEraserButtons = current.heldEraserButtons - event.button)
                }
                return
            }
            PenButtonEvent.Reset -> {
                releaseHeldEraser()
                return
            }
            is PenButtonEvent.Pressed -> event.button
            is PenButtonEvent.Tapped -> event.button
        }
        val current = _state.value
        if (!current.inkActive || editingPages) return
        val action = when (button) {
            PenButton.PRIMARY -> current.penPrimaryAction
            PenButton.SECONDARY -> current.penSecondaryAction
            PenButton.TERTIARY -> current.penTertiaryAction
        }
        when (action) {
            PenButtonAction.NONE -> Unit
            PenButtonAction.TOGGLE_ERASER -> toggleEraser()
            PenButtonAction.HOLD_ERASER -> if (event is PenButtonEvent.Pressed) {
                _state.value = current.copy(heldEraserButtons = current.heldEraserButtons + button)
            }
            PenButtonAction.UNDO -> undo()
            PenButtonAction.REDO -> redo()
            PenButtonAction.PEN -> setTool(InkTool.PEN)
            PenButtonAction.MARKER -> setTool(InkTool.MARKER)
            PenButtonAction.HIGHLIGHTER -> setTool(InkTool.HIGHLIGHTER)
            PenButtonAction.PAN -> setTool(InkTool.PAN)
            PenButtonAction.CYCLE_PEN_COLOR -> if (event is PenButtonEvent.Pressed || event is PenButtonEvent.Tapped) {
                cyclePenColor()
            }
        }
    }

    /** Selects the next colour in the active brush family, preserving pen versus highlighter. */
    fun cyclePenColor() {
        val current = _state.value
        val next = nextPenColorIndex(current.pens, current.selectedPen) { ToolbarLayout.penKey(it) !in current.hiddenToolbarItems }
        if (next != current.selectedPen) selectPen(next)
    }

    fun releaseHeldEraser() {
        val current = _state.value
        if (current.heldEraserButtons.isNotEmpty()) _state.value = current.copy(heldEraserButtons = emptySet())
    }

    internal fun inputTool(): InkTool = _state.value.effectiveTool

    fun setToolbarPosition(position: ToolbarPosition) {
        _state.value = _state.value.copy(toolbarPosition = position)
        viewModelScope.launch { settings.setToolbarPosition(position) }
    }

    fun toggleReadingLock() {
        val locked = !_state.value.lockReadingMode
        _state.value = _state.value.copy(lockReadingMode = locked)
        viewModelScope.launch { settings.setLockReadingMode(locked) }
    }

    /** Sets touch behavior independently of the pen/eraser, and restores a brush after legacy pan. */
    fun setFingerInputMode(mode: FingerInputMode) {
        val current = _state.value
        _state.value = current.copy(
            fingerInputMode = mode,
            tool = if (current.tool == InkTool.PAN) current.activePen.tool else current.tool,
        )
        viewModelScope.launch { settings.setFingerInputMode(mode) }
    }

    /** Night colours for every page, image and stroke; app-wide, like the lock. */
    /** Flips this note between light and night pages; the choice is the note's, not the app's. */
    fun toggleDarkReader() = setDarkPages(!_state.value.darkReader)

    /** Light or black pages for this note, kept with it like its paper. */
    fun setDarkPages(dark: Boolean) = editContent {
        _state.value = _state.value.copy(appearance = PageAppearance.of(dark))
        scheduleSave()
    }

    fun selectShape(shape: InkShape) {
        _state.value = _state.value.copy(tool = InkTool.SHAPE, shape = shape)
    }

    /** Hand-drawn or exact shapes, for every note. Shapes already on a page stay as drawn. */
    fun setSketchyShapes(sketchy: Boolean) {
        _state.value = _state.value.copy(sketchyShapes = sketchy)
        viewModelScope.launch { settings.setSketchyShapes(sketchy) }
    }

    /**
     * Puts a pen-bar item away or brings it back. A tool or pen that is in hand when it is put
     * away is exchanged for a pen that is still on the bar, so the page is never written on with
     * something that cannot be seen. The last pen stays whatever is asked.
     */
    fun setToolbarItemHidden(key: String, hide: Boolean) {
        val current = _state.value
        if (hide && !ToolbarLayout.canHide(key, current.pens, current.hiddenToolbarItems)) return
        val hidden = if (hide) current.hiddenToolbarItems + key else current.hiddenToolbarItems - key
        // The bar follows the stored set rather than a guess made here: a guess can be overtaken
        // by the store's report of an earlier switch and flick an item back for a moment.
        viewModelScope.launch {
            settings.updateHiddenToolbarItems { stored ->
                when {
                    !hide -> stored - key
                    ToolbarLayout.canHide(key, current.pens, stored) -> stored + key
                    else -> stored
                }
            }
        }
        if (!hide) return
        val replacement = ToolbarLayout.penSlots(current.pens)
            .firstOrNull { ToolbarLayout.penKey(it) !in hidden } ?: return
        val toolInHand = when (current.tool) {
            InkTool.ERASER -> ToolbarTool.ERASER.key
            InkTool.LASSO -> ToolbarTool.SELECT.key
            InkTool.SHAPE -> ToolbarTool.SHAPES.key
            InkTool.LASER -> ToolbarTool.RED_HIGHLIGHTER.key
            else -> null
        }
        when {
            // The tool in hand went away: back to a pen.
            toolInHand == key -> selectPen(replacement)
            key != ToolbarLayout.penKey(current.selectedPen) -> Unit
            // The pen in hand went away: write with one that is still there.
            current.tool.isBrush -> selectPen(replacement)
            // The pen the eraser or a shape will hand back to went away. The bar always shows
            // the tray's selected slot, so move the selection or the pen would stay in view;
            // the tool in hand is left alone.
            else -> {
                _state.value = _state.value.copy(selectedPen = replacement)
                viewModelScope.launch { settings.setSelectedPen(replacement) }
            }
        }
    }

    /** Every pen-bar item back on the bar. */
    fun showAllToolbarItems() {
        viewModelScope.launch { settings.setHiddenToolbarItems(emptySet()) }
    }

    fun commitShape(stroke: Stroke, shape: InkShape) = editContent {
        pushUndo()
        applyStrokes(strokes + InkStroke(stroke, InkCodec.toolForStroke(stroke, InkTool.MARKER), shape))
    }

    /** Pins or releases the page scale for every ink note. */
    fun setEraserRadius(radius: Int) {
        viewModelScope.launch { settings.setEraserRadius(radius) }
    }

    fun toggleZoomLock() {
        viewModelScope.launch { settings.setZoomLocked(!_state.value.zoomLocked) }
    }

    fun selectPen(index: Int) {
        val pen = _state.value.pens.getOrNull(index) ?: return
        _state.value = _state.value.copy(selectedPen = index, tool = pen.tool)
        viewModelScope.launch { settings.setSelectedPen(index) }
    }

    /**
     * Edits a tray slot in place; the slot keeps its own colour and nib between switches, and now
     * between sessions too.
     *
     * State moves at once so the next stroke uses the new nib, while the store write is debounced —
     * a nib slider fires this on every frame of the drag, and each write is a whole-file rewrite.
     */
    fun editPen(index: Int, colorArgb: Int, widthDp: Float) {
        val pens = _state.value.pens.toMutableList()
        val pen = pens.getOrNull(index) ?: return
        pens[index] = pen.copy(colorArgb = colorArgb, widthDp = widthDp)
        _state.value = _state.value.copy(pens = pens)
        penSaveJob?.cancel()
        penSaveJob = viewModelScope.launch {
            delay(300)
            settings.setPenTray(pens)
        }
    }

    /**
     * Ink hands back every stroke that finished together. They must land in state during this call
     * so the dry layer paints them in the same frame the wet layer drops them — otherwise the
     * stroke flickers.
     */
    fun commitStrokes(finished: List<Stroke>) = editContent {
        if (finished.isEmpty()) return@editContent
        val tool = _state.value.tool.takeIf { it.isBrush } ?: _state.value.activePen.tool
        pushUndo()
        applyStrokes(strokes + finished.map { InkStroke(it, InkCodec.toolForStroke(it, tool)) })
    }

    /** The eraser removes whole strokes it touches, which is what suits a note-sized page. */
    fun eraseStrokes(indices: Set<Int>) = editSelection {
        if (indices.isEmpty()) return@editSelection
        pushUndo()
        applyStrokes(strokes.filterIndexed { index, _ -> index !in indices })
    }

    /** Drags circled strokes to a new place; one undo step for the whole move. */
    fun moveStrokes(indices: Set<Int>, dx: Float, dy: Float) = editSelection {
        if (indices.isEmpty() || (dx == 0f && dy == 0f)) return@editSelection
        pushUndo()
        applyStrokes(strokes.mapIndexed { index, stroke ->
            if (index in indices) com.example.fucknotes.ui.editor.ink.Lasso.translate(stroke, dx, dy) else stroke
        })
    }

    /** Copies circled strokes, offset a little, and reports the copies' indices so they are what is selected next. */
    fun duplicateStrokes(indices: Set<Int>, dx: Float, dy: Float): Set<Int> {
        var selected = emptySet<Int>()
        editSelection {
            if (indices.isEmpty()) return@editSelection
            pushUndo()
            val copies = indices.sorted().mapNotNull { strokes.getOrNull(it) }
                .map { com.example.fucknotes.ui.editor.ink.Lasso.translate(it, dx, dy) }
            val first = strokes.size
            applyStrokes(strokes + copies)
            selected = (first until first + copies.size).toSet()
        }
        return selected
    }

    /** Recolours selected vector strokes without changing their paths, tools, or shape metadata. */
    fun recolorStrokes(indices: Set<Int>, colorArgb: Int) = editSelection {
        if (indices.isEmpty()) return@editSelection
        pushUndo()
        applyStrokes(strokes.mapIndexed { index, stroke ->
            if (index in indices) InkCodec.recolor(stroke, colorArgb) else stroke
        })
    }

    fun undo() = editSelection {
        when (val step = undoStack.removeLastOrNull() ?: return@editSelection) {
            is Step.Ink -> { redoStack.addLast(Step.Ink(strokes)); applyStrokes(step.strokes) }
            is Step.Picture -> { redoStack.addLast(step); storePicture(step.after, step.before); refreshHistory() }
        }
    }

    fun redo() = editSelection {
        when (val step = redoStack.removeLastOrNull() ?: return@editSelection) {
            is Step.Ink -> { undoStack.addLast(Step.Ink(strokes)); applyStrokes(step.strokes) }
            is Step.Picture -> { undoStack.addLast(step); storePicture(step.before, step.after); refreshHistory() }
        }
    }

    fun clearInk() = editSelection {
        if (strokes.isEmpty()) return@editSelection
        pushUndo()
        applyStrokes(emptyList())
    }

    private fun pushUndo(step: Step = Step.Ink(strokes)) {
        undoStack.addLast(step)
        while (undoStack.size > MAX_UNDO_DEPTH) undoStack.removeFirst()
        redoStack.clear()
    }

    private fun refreshHistory() {
        canUndoInk = undoStack.isNotEmpty()
        canRedoInk = redoStack.isNotEmpty()
    }

    /**
     * Applied synchronously: this runs inside the `onStrokesFinished` callback, and the dry layer
     * has to see the new stroke during the very same frame.
     */
    private fun applyStrokes(next: List<InkStroke>) {
        strokes = next
        refreshHistory()
        recountPages()
        inkDirty = true
        scheduleSave()
    }

    /**
     * Recomputes the sheet count from where the ink actually reaches.
     *
     * [reachedPages] lets the editor claim a page the user has scrolled to but not yet written on,
     * so "new page" produces a sheet that stays until the note is closed empty.
     */
    private fun recountPages() {
        pageCount = reachedPages.coerceAtLeast(1)
    }

    /** The furthest page the user has scrolled to this session. */
    private var reachedPages = 1
    private var pagesExplicitlyCreated = false

    /** Claims one more sheet at the end of the column, and reports its index. */
    fun appendPage(): Int {
        editContent {
            reachedPages = maxOf(reachedPages, (pageCount + 1).coerceAtMost(MAX_NOTEBOOK_PAGES))
            pagesExplicitlyCreated = true
            pageCount = reachedPages
            // Explicit page creation must survive quick navigation away from the editor.
            scheduleSave()
            flushPendingSave()
        }
        return pageCount - 1
    }

    // ---- note properties ---------------------------------------------------

    fun setPaperStyle(style: PaperStyle) = editContent {
        _state.value = _state.value.copy(paperStyle = style)
        scheduleSave()
    }

    /** Rule tone. 0 restores the default grey. */
    fun setLineColor(colorArgb: Int) = editContent {
        _state.value = _state.value.copy(lineColorArgb = colorArgb)
        scheduleSave()
    }

    /** Rule spacing in points. 0 restores the default. */
    fun setLineSpacing(spacingDp: Int) = editContent {
        _state.value = _state.value.copy(lineSpacingDp = spacingDp)
        scheduleSave()
    }

    /**
     * Resizes the sheets.
     *
     * The ink does not move: strokes are stored in page coordinates, so a taller sheet simply takes
     * in more of the column and a shorter one pushes the tail of a page over the fold. Nothing is
     * rescaled, which is the only behaviour that keeps handwriting the size it was written.
     */
    fun setPageSpec(spec: PageSpec) = editContent {
        _state.value = _state.value.copy(page = spec)
        recountPages()
        scheduleSave()
    }

    fun setColor(color: Int) = editContent {
        // Picking paper is an explicit request to see that color, including the default paper.
        // Dark mode otherwise masks it with black and makes the picker appear unresponsive.
        _state.value = _state.value.copy(colorArgb = color, appearance = PageAppearance.LIGHT)
        scheduleSave()
    }

    // ---- tags --------------------------------------------------------------

    fun addTag(name: String) = viewModelScope.launch { repo.addTagToNote(noteId, name) }

    fun removeTag(tagId: Long) = viewModelScope.launch { repo.removeTagFromNote(noteId, tagId) }

    // ---- attachments -------------------------------------------------------

    /** Puts a picture on the page around [centre], in world units, and reports it once it is there. */
    internal fun attachImage(
        uri: Uri, pageIndex: Int = 0, centre: Offset? = null, view: Rect? = null, onAdded: (AttachmentEntity) -> Unit = {},
    ) = viewModelScope.launch { importPageImage(uri, pageIndex, centre, view, onAdded) }

    /** Inserts a full-page image immediately after [afterPage], shifting later notebook content. */
    fun insertImagePage(uri: Uri, afterPage: Int, onInserted: (Int) -> Unit = {}) = openEditor.edit {
        viewModelScope.launch {
            if (pageCount >= MAX_NOTEBOOK_PAGES) {
                emit("This notebook already has $MAX_NOTEBOOK_PAGES pages")
                return@launch
            }
            val index = insertedPageIndex(pageCount, afterPage)
            changePages(NotebookPageEdit.Insert(index), uri) { onInserted(index) }
        }
    }

    fun editPages(edit: NotebookPageEdit, onDone: () -> Unit = {}) = openEditor.edit {
        viewModelScope.launch {
            require(edit !is NotebookPageEdit.Insert)
            changePages(edit, null, onDone)
        }
    }

    private suspend fun changePages(edit: NotebookPageEdit, source: Uri?, onDone: () -> Unit) {
        if (editingPages || _state.value.removed || _state.value.type != NoteType.NOTEBOOK) return
        editingPages = true
        reportBusy()
        var staged: File? = null
        try {
            // Reordering a partially decoded note would leave the remaining ink on the wrong pages.
            androidx.compose.runtime.snapshotFlow { inkLoaded }.first { it }
            val page = _state.value.page
            val oldCount = pageCount
            val count = edit.newCount(oldCount)
            val image = if (edit is NotebookPageEdit.Insert) {
                val file = MediaStore.importImage(getApplication<Application>(), checkNotNull(source))
                    ?: error("That image could not be read")
                staged = file
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                withContext(Dispatchers.IO) { android.graphics.BitmapFactory.decodeFile(file.absolutePath, bounds) }
                // Fitted to the page, never stretched over it.
                com.example.fucknotes.media.pageImage(
                    noteId, file, edit.index, page, bounds.outWidth, bounds.outHeight, margin = 0f,
                )
            } else null
            saveMutex.withLock {
                val original = strokes
                val savedInk = encodedInk.takeUnless { inkDirty }
                val (next, encoded) = withContext(Dispatchers.Default) {
                    val moved = original.chunked(64).map { part -> async(InkBuilders) { part.mapNotNull { ink ->
                        // Keep a stroke that crosses a boundary whole, with its centre page.
                        val bounds = ink.bounds ?: return@mapNotNull ink
                        val first = NotebookLayout.pageIndexAt(bounds.yMin, page)
                        // Only near a boundary does it take the exact outline to tell.
                        val old = if (first == NotebookLayout.pageIndexAt(bounds.yMax, page)) first else {
                            val exact = ink.stroke.shape.computeBoundingBox() ?: return@mapNotNull ink
                            NotebookLayout.pageIndexAt((exact.yMin + exact.yMax) / 2f, page)
                        }
                        val target = edit.destination(old) ?: return@mapNotNull null
                        if (old == target) ink else com.example.fucknotes.ui.editor.ink.Lasso.translate(
                            ink, 0f, (target - old) * NotebookLayout.strideOf(page),
                        )
                    } } }.awaitAll().flatten()
                    if (savedInk != null && moved == original) original to savedInk
                    else moved to InkCodec.encode(moved)
                }
                check(original === strokes && oldCount == pageCount && page == _state.value.page) {
                    "The notebook changed during the edit. Try again."
                }
                withContext(NonCancellable) {
                    withContext(Dispatchers.IO) {
                        repo.editNotebookPages(noteId, oldCount, page, edit, encoded, image)
                    }
                    staged = null
                    // Ink-only undo snapshots cannot describe an old arrangement of backgrounds.
                    undoStack.clear()
                    redoStack.clear()
                    canUndoInk = false
                    canRedoInk = false
                    strokes = next
                    encodedInk = encoded
                    storedInk = encoded
                    inkDirty = false
                    InkCache.put(noteId, encoded, next)
                    reachedPages = count
                    pagesExplicitlyCreated = true
                    recountPages()
                }
            }
            onDone()
        } catch (error: Exception) {
            staged?.delete()
            if (error is kotlinx.coroutines.CancellationException) throw error
            emit("Could not update pages: ${error.message}")
        } finally {
            editingPages = false
            reportBusy()
        }
    }

    private suspend fun importPageImage(
        uri: Uri, pageIndex: Int, centre: Offset?, view: Rect?, onAdded: (AttachmentEntity) -> Unit,
    ) {
        val file = MediaStore.importImage(getApplication<Application>(), uri)
        if (file == null) {
            emit("That image could not be read")
            return
        }
        try {
            val s = _state.value
            val attachment = if (s.type.isInk) {
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    android.graphics.BitmapFactory.decodeFile(file.absolutePath, bounds)
                }
                val sheet = Sheet(s.page, s.type == NoteType.NOTEBOOK, pageCount)
                val page = sheet.pageRect(pageIndex.coerceIn(0, (pageCount - 1).coerceAtLeast(0)))
                    ?: view ?: Rect(0f, 0f, s.page.widthDp, s.page.heightDp)
                val at = centre?.let { if (sheet.notebook) Offset(page.center.x, it.y.coerceIn(page.top, page.bottom - 1f)) else it } ?: page.center
                PictureGeometry.laidOn(
                    AttachmentEntity(noteId = noteId, path = file.absolutePath, type = AttachmentType.IMAGE),
                    PictureGeometry.landing(bounds.outWidth, bounds.outHeight, at, page, sheet, view), sheet,
                )
            } else AttachmentEntity(noteId = noteId, path = file.absolutePath, type = AttachmentType.IMAGE)
            // Finish the database handoff before cancellation can trigger file cleanup.
            val added = withContext(NonCancellable) { attachment.copy(id = repo.addAttachment(attachment)) }
            if (added.pageIndex != null) {
                showPicture(null, added)
                pushUndo(Step.Picture(null, added))
                refreshHistory()
                emit("Drag a corner to resize the picture")
                onAdded(added)
            } else emit("Image added")
        } catch (error: Exception) {
            file.delete()
            if (error is kotlinx.coroutines.CancellationException) throw error
            emit("Image could not be added: ${error.message}")
        }
    }

    internal fun attachCameraPhoto(
        file: File, pageIndex: Int = 0, centre: Offset? = null, view: Rect? = null, onAdded: (AttachmentEntity) -> Unit = {},
    ) = viewModelScope.launch {
        try {
            // Camera images need the same EXIF correction, bounded decoding and placement as
            // gallery images; keeping the original JPEG bypassed all three.
            importPageImage(Uri.fromFile(file), pageIndex, centre, view, onAdded)
        } finally { file.delete() }
    }

    // ---- pictures on the page ----------------------------------------------

    private val pictureLock = Mutex()
    private var pictureWrites = 0

    /** Files taken off the page this session. An undo may want them back, so they go with the editor. */
    private val retiredFiles = mutableSetOf<String>()

    /** A picture was moved or resized: one undo step, on the page at once. */
    fun changePicture(before: AttachmentEntity, after: AttachmentEntity) = editSelection {
        if (before == after || after.noteId != noteId) return@editSelection
        pushUndo(Step.Picture(before, after))
        storePicture(before, after)
        refreshHistory()
    }

    fun removePicture(image: AttachmentEntity) = editSelection {
        pushUndo(Step.Picture(image, null))
        storePicture(image, null)
        refreshHistory()
    }

    /** A copy a little down and across, sharing the file. */
    fun duplicatePicture(image: AttachmentEntity, onDone: (AttachmentEntity?) -> Unit) = viewModelScope.launch {
        val sheet = sheet()
        val rect = PictureGeometry.rectOf(image, sheet).translate(16f, 16f)
        val copy = PictureGeometry.laidOn(image.copy(id = 0, createdAt = System.currentTimeMillis()), rect, sheet)
        val added = withContext(NonCancellable) { copy.copy(id = repo.addAttachment(copy)) }
        showPicture(null, added)
        pushUndo(Step.Picture(null, added))
        refreshHistory()
        onDone(added)
    }

    internal fun cropPicture(image: AttachmentEntity, crop: Rect, onDone: (AttachmentEntity?) -> Unit) =
        rebake(image, crop, 0, onDone) { PictureGeometry.cropped(it, crop) }

    internal fun turnPicture(image: AttachmentEntity, onDone: (AttachmentEntity?) -> Unit) =
        rebake(image, null, 1, onDone) { PictureGeometry.turned(it, sheet()) }

    private fun rebake(
        image: AttachmentEntity, crop: Rect?, quarterTurns: Int, onDone: (AttachmentEntity?) -> Unit, shape: (Rect) -> Rect,
    ) = viewModelScope.launch {
        val file = PictureBaker.bake(getApplication<Application>(), File(image.path), crop, quarterTurns)
        // The page may have been rearranged, or the picture removed, while the file was written.
        val current = _state.value.attachments.firstOrNull { it.id == image.id }
        if (file == null || current != image) {
            file?.delete()
            if (file == null) emit("That picture could not be changed")
            onDone(null)
            return@launch
        }
        loadPageImage(file.absolutePath)
        val sheet = sheet()
        val next = PictureGeometry.laidOn(image.copy(path = file.absolutePath), shape(PictureGeometry.rectOf(image, sheet)), sheet)
        changePicture(image, next)
        onDone(next)
    }

    private fun sheet() = _state.value.let { Sheet(it.page, it.type == NoteType.NOTEBOOK, pageCount) }

    private fun showPicture(from: AttachmentEntity?, to: AttachmentEntity?) {
        val list = _state.value.attachments
        val next = when {
            to == null -> list.filterNot { it.id == from?.id }
            list.any { it.id == to.id } -> list.map { if (it.id == to.id) to else it }
            else -> (list + to).sortedBy { it.createdAt }
        }
        _state.value = _state.value.copy(attachments = next)
    }

    /**
     * Shows the change now and writes it behind. Writes keep the order they were made in and
     * outlive the editor, so a picture dropped a moment before leaving stays where it was put.
     */
    private fun storePicture(from: AttachmentEntity?, to: AttachmentEntity?) {
        showPicture(from, to)
        if (from != null && from.path != to?.path) retiredFiles += from.path
        pictureWrites++
        ServiceLocator.persistenceScope().launch(start = CoroutineStart.UNDISPATCHED) {
            pictureLock.withLock {
                runCatching {
                    when {
                        from != null && to != null -> repo.updateAttachment(to)
                        to != null -> repo.putAttachment(to)
                        from != null -> repo.detachAttachment(from)
                    }
                }
                    .onFailure { android.util.Log.e("NotesSave", "Could not save a picture of note $noteId", it) }
            }
            withContext(Dispatchers.Main) {
                if (pictureWrites == 1) {
                    val stored = repo.attachmentsForNote(noteId)
                    if (pictureWrites == 1) _state.value = _state.value.copy(attachments = stored)
                }
                pictureWrites--
                reportBusy()
            }
        }
    }

    fun removeAttachment(attachment: AttachmentEntity) = viewModelScope.launch {
        repo.deleteAttachment(attachment)
    }

    // ---- voice notes -------------------------------------------------------

    fun startRecording() {
        if (recorder.isRecording) return
        if (!recorder.start()) {
            emit("Recording could not start")
            return
        }
        _state.value = _state.value.copy(recording = true, recordingElapsedMs = 0)
        reportBusy()
        recordingTicker = viewModelScope.launch {
            while (recorder.isRecording) {
                delay(200)
                _state.value = _state.value.copy(recordingElapsedMs = _state.value.recordingElapsedMs + 200)
            }
        }
    }

    fun stopRecording() = viewModelScope.launch {
        recordingTicker?.cancel()
        val result = recorder.stop()
        _state.value = _state.value.copy(recording = false, recordingElapsedMs = 0)
        if (result == null) {
            reportBusy()
            emit("Nothing was recorded")
            return@launch
        }
        try {
            repo.addAttachment(
                AttachmentEntity(
                    noteId = noteId, path = result.file.absolutePath,
                    type = AttachmentType.AUDIO, durationMs = result.durationMs,
                )
            )
        } finally {
            reportBusy()
        }
    }

    fun cancelRecording() {
        recordingTicker?.cancel()
        recorder.cancel()
        _state.value = _state.value.copy(recording = false, recordingElapsedMs = 0)
        reportBusy()
    }

    // ---- export ------------------------------------------------------------

    private val _pdfProgress = MutableStateFlow<String?>(null)
    val pdfProgress: kotlinx.coroutines.flow.StateFlow<String?> = _pdfProgress

    /** Exports the note as it is set: black pages in dark mode, light pages otherwise. */
    fun export(format: ExportFormat, onReady: (File, String) -> Unit) =
        viewModelScope.launch {
            val pdf = format == ExportFormat.PDF
            if (pdf && !_pdfProgress.compareAndSet(null, "Preparing PDF…")) return@launch
            try {
                saveNow()
                val note = repo.getNote(noteId) ?: return@launch
                val editable = pdf && settings.settings.first().editablePdfExports
                val file = exporter.export(note, format, _state.value.darkReader, editable) {
                    if (pdf) _pdfProgress.value = it
                }
                onReady(file, format.mime)
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                emit("Export failed: ${error.message}")
            } finally {
                if (pdf) _pdfProgress.value = null
            }
        }

    /** Says so when a page has yet to come, and otherwise hands the title to [askWhere]. */
    fun savePdf(askWhere: (String) -> Unit) = viewModelScope.launch {
        saveNow()
        val missing = exporter.stillDownloading(listOf(noteId))
        if (missing != null) emit(missing) else askWhere(repo.getNote(noteId)?.title.orEmpty())
    }

    /** Writes the note as it is set to the place the user chose. */
    fun writePdf(target: android.net.Uri) = viewModelScope.launch {
        if (!_pdfProgress.compareAndSet(null, "Preparing PDF…")) return@launch
        try {
            saveNow()
            val note = repo.getNote(noteId) ?: return@launch
            exporter.savePdf(note, target, _state.value.darkReader, settings.settings.first().editablePdfExports) { _pdfProgress.value = it }
            emit("Saved as PDF")
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            emit("The PDF was not saved: ${error.message}")
        } finally {
            _pdfProgress.value = null
        }
    }

    fun shareIntentFor(file: File, mime: String) = exporter.shareIntent(file, mime)

    fun shareAsText(onReady: (String) -> Unit) = viewModelScope.launch {
        saveNow()
        val note = repo.getNote(noteId) ?: return@launch
        onReady(buildString {
            if (note.title.isNotBlank()) appendLine(note.title).appendLine()
            append(repo.plainTextOf(note))
        })
    }

    // ---- lifecycle ---------------------------------------------------------

    fun newNotebook(onDone: (Long) -> Unit) = viewModelScope.launch {
        saveNow()
        val folder = repo.getNote(noteId)?.folderId
        onDone(repo.createNote(NoteType.NOTEBOOK, folder, title = "Untitled Notebook"))
    }

    fun duplicate(onDone: (Long) -> Unit) = viewModelScope.launch {
        saveNow()
        repo.duplicate(noteId)?.let(onDone)
    }

    fun trash(onDone: () -> Unit) = viewModelScope.launch {
        ReminderScheduler.cancel(getApplication<Application>(), noteId)
        repo.trash(listOf(noteId))
        onDone()
    }

    /**
     * Drops an untouched note so backing out of "new note" does not litter the list.
     *
     * Reports whether the note was removed, so the caller can take its tab down with it.
     */
    suspend fun discardIfEmpty(): Boolean {
        saveNow()
        val s = _state.value
        val empty = s.title.isBlank() && s.body.isBlank() &&
            s.checklist.none { it.text.isNotBlank() } &&
            strokes.isEmpty() && s.attachments.isEmpty()
        // Ink streams in after the page shows: a note left before it has all arrived is not
        // empty, and the stored ink itself is the proof.
        val discard = s.loaded && inkLoaded && encodedInk.isBlank() && empty && !pagesExplicitlyCreated
        if (discard) repo.deleteForever(listOf(noteId))
        return discard
    }

    fun consumeMessage() {
        _state.value = _state.value.copy(message = null)
    }

    private fun emit(text: String) {
        _state.value = _state.value.copy(message = text)
    }

    // A tab switch, stop and onCleared can all flush the same note. Avoid fetching and
    // comparing multi-megabyte ink columns when nothing changed since the last write.
    private var revision = 0L
    private var savedRevision = 0L

    private fun scheduleSave() {
        revision++
        reportBusy()
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(400)
            saveNow()
        }
    }

    fun flushPendingSave() {
        saveJob?.cancel()
        ServiceLocator.persistenceScope().launch {
            runCatching { saveNow(); publishPictures() }.onFailure {
                android.util.Log.e("NotesSave", "Could not save note $noteId", it)
            }
        }
    }

    suspend fun saveNow() = withContext(NonCancellable + Dispatchers.Main.immediate) {
        saveMutex.withLock {
            val s = _state.value
            val savingRevision = revision
            if (!s.loaded || s.removed || savedRevision == savingRevision) return@withLock
            Milestones.reach("save-begin")
            val snapshot = strokes
            val snapshotPageCount = pageCount
            val snapshotExplicitPages = pagesExplicitlyCreated

            // Encoding compresses every new input batch, so only pay for it when the ink actually
            // moved, and never on the main thread.
            if (inkDirty && inkLoaded) {
                encodedInk = withContext(Dispatchers.Default) { InkCodec.encode(snapshot) }
                inkDirty = strokes !== snapshot
                InkCache.put(noteId, encodedInk, snapshot)
            }
            // Written before the stored ink had arrived: add it to what is stored, so leaving early
            // loses nothing. The full list is encoded once it is here.
            val drawing = if (inkLoaded || snapshot.isEmpty()) encodedInk
                else withContext(Dispatchers.Default) { InkCodec.append(encodedInk, snapshot) }

            // Opening a note is not an edit. The shelf sorts by "last edited", and every leave,
            // stop and screen pop used to rewrite the row — so reading a notebook moved it to the
            // top. Only write, and only bump the timestamp, when something actually differs.
            val saved = withContext(Dispatchers.IO) {
                val checklist = repo.encodeChecklist(s.checklist)
                repo.saveContent(noteId, drawing.takeIf { it != storedInk }) { stored ->
                    stored.copy(
                        title = s.title,
                        body = s.body,
                        type = s.type,
                        checklistJson = checklist,
                        paperStyle = s.paperStyle,
                        colorArgb = s.colorArgb,
                        lineColorArgb = s.lineColorArgb,
                        lineSpacingDp = s.lineSpacingDp,
                        pageFormat = s.page.encode(),
                        appearance = s.appearance,
                        pageCount = snapshotPageCount.coerceAtLeast(1),
                        pagesExplicitlyCreated = snapshotExplicitPages,
                    )
                }
            }
            if (!saved) {
                savedRevision = revision
                reportBusy()
                return@withLock
            }
            storedInk = drawing
            savedRevision = savingRevision
            Milestones.reach("save-end")
            reportBusy()
        }
    }

    override fun onCleared() {
        saveJob?.cancel()
        if (retiredFiles.isNotEmpty()) ServiceLocator.persistenceScope().launch {
            pictureLock.withLock { repo.deleteUnusedFiles(retiredFiles) }
        }
        recordingTicker?.cancel()
        if (recorder.isRecording) recorder.cancel()
        openEditor.edit {
            ServiceLocator.persistenceScope().launch {
                try {
                    saveNow()
                    withContext(Dispatchers.Main.immediate) { publishPictures() }
                } catch (error: Exception) {
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    android.util.Log.e("NotesSave", "Could not save note $noteId", error)
                } finally {
                    withContext(Dispatchers.Main.immediate) { openEditor.close() }
                }
            }
        }
        super.onCleared()
    }

    private companion object {
        const val MAX_UNDO_DEPTH = 60
    }
}
