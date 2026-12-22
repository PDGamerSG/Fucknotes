package com.example.fucknotes.ui.document

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.fucknotes.ServiceLocator
import com.example.fucknotes.data.db.NoteEntity
import com.example.fucknotes.data.db.TagEntity
import com.example.fucknotes.data.document.ReadDocument
import com.example.fucknotes.data.document.isBlank
import com.example.fucknotes.data.model.PageAppearance
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.pictures
import com.example.fucknotes.document.templates.DocumentTemplates
import com.example.fucknotes.document.ui.DocumentCommand
import com.example.fucknotes.export.ExportFormat
import com.example.fucknotes.export.NoteExporter
import com.example.fucknotes.media.DocumentPictures
import com.example.fucknotes.media.ImportRemarks
import com.example.fucknotes.media.MediaStore
import com.example.fucknotes.reminder.ReminderScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

data class DocumentUiState(
    val noteId: Long,
    val loaded: Boolean = false,
    /** The note is gone or in the trash. */
    val removed: Boolean = false,
    val title: String = "",
    val appearance: PageAppearance = PageAppearance.LIGHT,
    val appDark: Boolean = false,
    /** Why the document can only be read; null when it can be edited. */
    val problem: String? = null,
    val pinned: Boolean = false,
    val locked: Boolean = false,
    val folderId: Long? = null,
    val reminderAt: Long? = null,
    val tags: List<TagEntity> = emptyList(),
    /** What a running export is doing. */
    val progress: String? = null,
    val message: String? = null,
) {
    val dark: Boolean get() = appearance.isDark(appDark)
}

/**
 * One open document: loading, saving and everything around the page.
 *
 * Editing itself belongs to the shared editor, which hands every new version to [change]. This
 * class keeps the newest one, writes it down shortly after, and keeps sync away in between.
 */
class DocumentViewModel(app: Application, val noteId: Long) : AndroidViewModel(app) {
    private val repo = ServiceLocator.notes(app)
    private val documents = ServiceLocator.documents(app)
    private val settings = ServiceLocator.settings(app)
    private val exporter = NoteExporter(app, repo)

    private val _state = MutableStateFlow(DocumentUiState(noteId))
    val state: StateFlow<DocumentUiState> = _state.asStateFlow()

    /** What an editor starts from. A new [version] means the note was replaced from outside, and needs a new editor. */
    @Immutable
    class Opened(val version: Long, val document: RichDocument)

    var opened by mutableStateOf<Opened?>(null)
        private set

    /** The newest version, edits not yet saved included. */
    var current: RichDocument = RichDocument()
        private set

    // What the row holds now, to tell a real change from an edit that was undone again.
    private var savedDocument: RichDocument? = null
    private var savedTitle = ""
    private var savedAppearance = PageAppearance.LIGHT

    /** How large the pages are shown; null until an editor has said so. */
    var zoom: Float? = null

    private var version = 0L
    private var revision = 0L
    private var savedRevision = 0L
    private var firstUnsavedAt = 0L
    private var picturesArriving = 0
    /** A picture may have come or gone, so closing has to look for ones nobody names. */
    private var edited = false
    /** Never written in and dropped on the way out: nothing may put the row back. */
    private var discarded = false
    private var saveJob: Job? = null
    private val saveMutex = Mutex()
    private val openEditor = ServiceLocator.openNotes.open(noteId, ::replaced, ::saveNow)

    init {
        viewModelScope.launch {
            val opening = version
            val note = repo.getNote(noteId)
            val appDark = settings.settings.first().darkReader
            val read = note?.takeIf { it.deletedAt == null }?.let { documents.read(it) }
            // A sync can put a newer version in place while the first one is still being read.
            if (opening == version) show(note, read, appDark)
        }
        settings.settings.onEach { s -> _state.value = _state.value.copy(appDark = s.darkReader) }.launchIn(viewModelScope)
        repo.observeTagsForNote(noteId).onEach { _state.value = _state.value.copy(tags = it) }.launchIn(viewModelScope)
        documents.observePlace(noteId).onEach { place ->
            if (place != null) _state.value = _state.value.copy(
                pinned = place.pinned, locked = place.locked, folderId = place.folderId, reminderAt = place.reminderAt,
            )
        }.launchIn(viewModelScope)
    }

    private fun show(note: NoteEntity?, read: ReadDocument?, appDark: Boolean) {
        if (note == null || note.deletedAt != null || read == null) {
            version++
            _state.value = _state.value.copy(removed = true)
            return
        }
        savedTitle = note.title
        savedAppearance = note.appearance
        _state.value = _state.value.copy(
            loaded = true, title = note.title, appearance = note.appearance, appDark = appDark, problem = read.problem,
            pinned = note.pinned, locked = note.locked, folderId = note.folderId, reminderAt = note.reminderAt,
        )
        // A change to the title alone leaves the page, its undo steps and the caret alone.
        if (opened != null && read.document == savedDocument) return
        ImportRemarks.take(noteId)?.let(::tell)
        savedDocument = read.document
        current = read.document
        version++
        opened = Opened(version, read.document)
    }

    /** A sync wrote this note while nothing here was unsaved. */
    private fun replaced(note: NoteEntity?) {
        saveJob?.cancel()
        // The row is handed over on the main thread and has to be on screen before queued edits
        // run, so this one read is not sent to the background. Sync replaces a note rarely.
        show(note, note?.takeIf { it.deletedAt == null }?.let(documents::readNow), _state.value.appDark)
    }

    // ---- edits -------------------------------------------------------------

    /** Every version the editor makes. [from] is the one it was opened with: a late call from an editor that was replaced is ignored. */
    fun change(from: Long, document: RichDocument) = edit {
        if (from != version || _state.value.problem != null) return@edit
        current = document
        edited = true
        markChanged()
    }

    fun setTitle(title: String) = edit {
        _state.value = _state.value.copy(title = title.replace('\n', ' '))
        markChanged()
    }

    fun toggleDark() = edit {
        val s = _state.value
        _state.value = s.copy(appearance = PageAppearance.of(!s.dark))
        markChanged()
    }

    private fun edit(action: () -> Unit) = openEditor.edit {
        if (_state.value.loaded && !_state.value.removed && !discarded) action()
    }

    private fun markChanged() {
        val now = System.currentTimeMillis()
        if (revision == savedRevision) firstUnsavedAt = now
        revision++
        reportBusy()
        saveJob?.cancel()
        // Shortly after the last change; someone who never pauses is still saved every few seconds.
        val wait = minOf(SAVE_AFTER, firstUnsavedAt + SAVE_AT_LATEST - now).coerceAtLeast(0)
        saveJob = viewModelScope.launch {
            delay(wait)
            try { saveNow() } catch (error: Exception) {
                if (error is CancellationException) throw error
                Log.e(TAG, "Could not save document $noteId", error)
                tell("The last changes could not be saved: ${error.message}")
            }
        }
    }

    private fun reportBusy() {
        openEditor.busy = revision != savedRevision || picturesArriving > 0
    }

    // ---- saving ------------------------------------------------------------

    suspend fun saveNow(): Unit = withContext(NonCancellable + Dispatchers.Main.immediate) {
        saveMutex.withLock {
            val s = _state.value
            val saving = revision
            if (!s.loaded || s.removed || discarded || saving == savedRevision) return@withLock
            val document = current
            // Structure is shared between versions, so this compares only what an edit has touched.
            val same = withContext(Dispatchers.Default) { document == savedDocument }
            if (!same || s.title != savedTitle || s.appearance != savedAppearance) {
                val stored = if (same) null else documents.encode(document)
                documents.save(noteId, s.title, s.appearance, stored, document.pictures())
                savedDocument = document
                savedTitle = s.title
                savedAppearance = s.appearance
            }
            savedRevision = saving
            firstUnsavedAt = System.currentTimeMillis()
            reportBusy()
        }
    }

    /** For leaving the screen or the app: outlives both. */
    fun flushPendingSave() {
        saveJob?.cancel()
        ServiceLocator.persistenceScope().launch {
            runCatching { saveNow() }.onFailure { Log.e(TAG, "Could not save document $noteId", it) }
        }
    }

    /**
     * Drops a document that was opened and never written in. One that could not be read is never
     * empty, whatever it looks like here. True when the note is gone.
     */
    suspend fun discardIfEmpty(): Boolean {
        saveNow()
        val s = _state.value
        val empty = s.loaded && !s.removed && !discarded && s.problem == null && picturesArriving == 0 &&
            s.title.isBlank() && current.isBlank() && revision == savedRevision
        if (empty) {
            discarded = true
            repo.deleteForever(listOf(noteId))
        }
        return empty
    }

    override fun onCleared() {
        saveJob?.cancel()
        openEditor.edit {
            ServiceLocator.persistenceScope().launch {
                try {
                    saveNow()
                    if (edited) documents.prunePictures(noteId)
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    Log.e(TAG, "Could not close document $noteId", error)
                } finally {
                    withContext(Dispatchers.Main.immediate) { openEditor.close() }
                }
            }
        }
        super.onCleared()
    }

    // ---- pictures ----------------------------------------------------------

    /** Brings pictures into the note, one after the other, and hands each to [insert] on the main thread. */
    fun addPictures(sources: List<Uri>, insert: (DocumentCommand.InsertImage) -> Unit) = addPictures(sources.size, insert) {
        DocumentPictures.prepare(getApplication(), sources[it])
    }

    /** A photo the camera wrote to [file], which is taken over. */
    fun addPhoto(file: File, insert: (DocumentCommand.InsertImage) -> Unit) = addPictures(1, insert) {
        withContext(Dispatchers.IO) { DocumentPictures.prepare(getApplication(), file).also { file.delete() } }
    }

    private fun addPictures(count: Int, insert: (DocumentCommand.InsertImage) -> Unit, prepare: suspend (Int) -> DocumentPictures.Prepared?) = edit {
        if (_state.value.problem != null) return@edit
        picturesArriving++
        reportBusy()
        viewModelScope.launch {
            try {
                var failed = 0
                repeat(count) { index ->
                    val picture = prepare(index)?.let { file(it) }
                    if (picture == null) failed++ else insert(picture)
                }
                if (failed > 0) tell(if (failed == 1) "A picture could not be read" else "$failed pictures could not be read")
            } finally { picturesSettled() }
        }
    }

    /** A picture from the clipboard. The caller puts it in the document itself, so sync waits a moment for that. */
    suspend fun pastePicture(source: Uri): DocumentCommand.InsertImage? = withContext(Dispatchers.Main.immediate) {
        if (_state.value.problem != null || !_state.value.loaded) return@withContext null
        picturesArriving++
        reportBusy()
        try { DocumentPictures.prepare(getApplication(), source)?.let { file(it) } } finally {
            viewModelScope.launch { delay(PASTE_GRACE); picturesSettled() }
        }
    }

    /** Pictures that came inside pasted content, already in a form a document can hold. */
    internal suspend fun keepPictures(pictures: Collection<DocumentBridge.Picture>) {
        edited = true
        pictures.forEach { picture ->
            val file = withContext(Dispatchers.IO) {
                MediaStore.newFile(getApplication(), picture.extension).also { it.writeBytes(picture.bytes) }
            }
            documents.addPicture(noteId, file, picture.extension)
        }
    }

    private suspend fun file(picture: DocumentPictures.Prepared): DocumentCommand.InsertImage {
        edited = true
        val sha = documents.addPicture(noteId, picture.file, picture.extension)
        return DocumentCommand.InsertImage(sha, picture.extension, picture.width, picture.height)
    }

    private fun picturesSettled() {
        picturesArriving--
        reportBusy()
    }

    // ---- around the page ---------------------------------------------------

    fun togglePinned() = viewModelScope.launch { repo.setPinned(listOf(noteId), !_state.value.pinned) }

    fun setLocked(locked: Boolean) = viewModelScope.launch {
        saveNow()
        repo.setLocked(listOf(noteId), locked)
    }

    fun moveTo(folderId: Long?) = viewModelScope.launch { repo.moveToFolder(listOf(noteId), folderId) }

    fun addTag(name: String) = viewModelScope.launch { repo.addTagToNote(noteId, name) }

    fun removeTag(tagId: Long) = viewModelScope.launch { repo.removeTagFromNote(noteId, tagId) }

    val folders = repo.observeFolders()

    /** Null takes the reminder away. */
    fun setReminder(at: Long?) = viewModelScope.launch {
        repo.setReminder(noteId, at)
        if (at == null) ReminderScheduler.cancel(getApplication(), noteId)
        else ReminderScheduler.schedule(getApplication(), noteId, _state.value.title, at)
    }

    fun duplicate(onDone: (Long) -> Unit) = viewModelScope.launch {
        saveNow()
        repo.duplicate(noteId)?.let(onDone)
    }

    /** What the tab bar's plus makes from here: another blank document beside this one. */
    fun newDocument(onDone: (Long) -> Unit) = viewModelScope.launch {
        saveNow()
        onDone(documents.create(_state.value.folderId, "", DocumentTemplates.blank.create()))
    }

    fun trash(onDone: () -> Unit) = viewModelScope.launch {
        saveNow()
        ReminderScheduler.cancel(getApplication(), noteId)
        repo.trash(listOf(noteId))
        onDone()
    }

    // ---- files -------------------------------------------------------------

    /** One at a time: a second tap while a file is being made does nothing. */
    fun export(format: ExportFormat, onReady: (File, String) -> Unit) = viewModelScope.launch {
        if (_state.value.progress != null) return@launch
        _state.value = _state.value.copy(progress = "Preparing ${format.label}…")
        try {
            saveNow()
            val note = repo.getNote(noteId) ?: return@launch
            val editable = format == ExportFormat.PDF && settings.settings.first().editablePdfExports
            val file = exporter.export(note, format, _state.value.dark, editable) { stage ->
                viewModelScope.launch { if (_state.value.progress != null) _state.value = _state.value.copy(progress = stage) }
            }
            _state.value = _state.value.copy(progress = null)
            onReady(file, format.mime)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            tell("Export failed: ${error.message}")
        } finally {
            _state.value = _state.value.copy(progress = null)
        }
    }

    /** Says so when a page has yet to come, and otherwise hands the title to [askWhere]. */
    fun savePdf(askWhere: (String) -> Unit) = viewModelScope.launch {
        saveNow()
        val missing = exporter.stillDownloading(listOf(noteId))
        if (missing != null) tell(missing) else askWhere(repo.getNote(noteId)?.title.orEmpty())
    }
    /** Writes the document as it is set to the place the user chose. */
    fun writePdf(target: android.net.Uri) = viewModelScope.launch {
        if (_state.value.progress != null) return@launch
        _state.value = _state.value.copy(progress = "Preparing PDF…")
        try {
            saveNow()
            val note = repo.getNote(noteId) ?: return@launch
            exporter.savePdf(note, target, _state.value.dark, settings.settings.first().editablePdfExports) { stage ->
                viewModelScope.launch { if (_state.value.progress != null) _state.value = _state.value.copy(progress = stage) }
            }
            tell("Saved as PDF")
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            tell("The PDF was not saved: ${error.message}")
        } finally {
            _state.value = _state.value.copy(progress = null)
        }
    }

    /** Paper is white, so a document in night colours still prints in its day colours. */
    fun print(onReady: (File) -> Unit) = viewModelScope.launch {
        if (_state.value.progress != null) return@launch
        _state.value = _state.value.copy(progress = "Preparing pages to print…")
        try {
            saveNow()
            val note = repo.getNote(noteId) ?: return@launch
            val file = exporter.export(note, ExportFormat.PDF, darkStyle = false)
            _state.value = _state.value.copy(progress = null)
            onReady(file)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            tell("Cannot print: ${error.message}")
        } finally {
            _state.value = _state.value.copy(progress = null)
        }
    }

    fun shareIntent(file: File, mime: String) = exporter.shareIntent(file, mime)

    fun shareAsText(onReady: (String) -> Unit) = viewModelScope.launch {
        saveNow()
        val note = repo.getNote(noteId) ?: return@launch
        onReady(listOf(note.title, note.body).filter { it.isNotBlank() }.joinToString("\n\n"))
    }

    fun tell(message: String) { _state.value = _state.value.copy(message = message) }
    fun messageShown() { _state.value = _state.value.copy(message = null) }

    private companion object {
        const val TAG = "DocumentSave"
        const val SAVE_AFTER = 500L
        const val SAVE_AT_LATEST = 5_000L
        const val PASTE_GRACE = 2_000L
    }
}
