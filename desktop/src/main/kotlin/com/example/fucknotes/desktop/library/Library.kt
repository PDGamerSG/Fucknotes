package com.example.fucknotes.desktop.library

import com.example.fucknotes.desktop.FileLocalStore
import com.example.fucknotes.desktop.LibraryIndex
import com.example.fucknotes.desktop.NoteHead
import com.example.fucknotes.sync.FolderDoc
import com.example.fucknotes.sync.Kind
import com.example.fucknotes.sync.MediaRef
import com.example.fucknotes.sync.NoteDoc
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** What a new note starts as. Zero and null leave a choice to the kind of note, as on Android. */
internal data class NoteDraft(
    val type: String,
    val title: String = "",
    val folderUid: String? = null,
    val paperStyle: String? = null,
    val paperColor: Int = 0,
    val lineColor: Int = 0,
    val lineSpacing: Int = 0,
    val pageFormat: String = "A4",
    val pageCount: Int = 1,
    val media: List<MediaRef> = emptyList(),
    val body: String = "",
    val documentJson: String = "",
    val tags: List<String> = emptyList(),
)

/** Every change the user can make to the library, whether or not the note is open. */
internal class Library(val store: FileLocalStore, private val now: () -> Long = System::currentTimeMillis) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sessions = ConcurrentHashMap<String, NoteSession>()
    /** How many editors show each open note. */
    private val users = ConcurrentHashMap<String, Int>()
    private val lock = Mutex()
    val index: StateFlow<LibraryIndex> get() = store.index

    // ---- open notes ------------------------------------------------------------------------------

    /** The session of a note, opened if need be. Null when there is no such note any more. Every open takes one [close]. */
    suspend fun open(uid: String): NoteSession? = lock.withLock {
        sessions[uid]?.takeUnless { it.gone.value }?.let { session -> users.merge(uid, 1, Int::plus); return@withLock session }
        sessions.remove(uid)?.close()
        users.remove(uid)
        val note = store.load(Kind.NOTE, uid)?.doc as? NoteDoc ?: return@withLock null
        NoteSession(note, store, scope, now).also { session ->
            sessions[uid] = session
            users[uid] = 1
            // A version that arrived between reading the file and taking hold of the note.
            val newest = store.load(Kind.NOTE, uid)?.doc as? NoteDoc
            if (newest != null && newest != note) session.replace(newest) {}
        }
    }

    suspend fun close(uid: String) {
        lock.withLock {
            val left = (users[uid] ?: return) - 1
            users[uid] = left
            if (left > 0) return
        }
        while (true) {
            val session = sessions[uid] ?: return
            session.flush()
            lock.withLock {
                // Opened again while its last words were being written.
                if ((users[uid] ?: 0) > 0) return
                if (session.close()) { sessions.remove(uid, session); users.remove(uid); return }
            }
        }
    }

    fun session(uid: String): NoteSession? = sessions[uid]

    /** Writes everything that is only in memory. */
    suspend fun flush() = lock.withLock { sessions.values.toList() }.forEach { if (!it.gone.value) it.flush() }

    /** The note as it is on screen, for exporting and copying. */
    suspend fun read(uid: String): NoteDoc? {
        lock.withLock { sessions[uid] }?.let { if (!it.gone.value) { it.flush(); return it.note.value } }
        return store.load(Kind.NOTE, uid)?.doc as? NoteDoc
    }

    suspend fun shutDown() {
        flush()
        lock.withLock { sessions.keys.toList() }.forEach { users[it] = 1; close(it) }
        scope.cancel()
        store.close()
    }

    // ---- notes -----------------------------------------------------------------------------------

    suspend fun create(draft: NoteDraft): String {
        val time = now()
        val ink = draft.type == "NOTEBOOK" || draft.type == "DRAWING"
        val note = NoteDoc(
            uid = UUID.randomUUID().toString(), title = draft.title.trim(), type = draft.type, body = draft.body,
            checklistJson = if (draft.type == "CHECKLIST") "[]" else "",
            paperStyle = draft.paperStyle ?: if (ink) "DOTTED" else "PLAIN",
            colorArgb = draft.paperColor, lineColorArgb = draft.lineColor, lineSpacingDp = draft.lineSpacing,
            pageFormat = draft.pageFormat, pageCount = if (draft.type == "NOTEBOOK") draft.pageCount.coerceIn(1, MAX_PAGES) else 1,
            pagesExplicitlyCreated = draft.type == "NOTEBOOK", appearance = if (ink) "LIGHT" else "FOLLOW", media = draft.media,
            documentJson = draft.documentJson, folderUid = draft.folderUid, tags = draft.tags,
            position = time, createdAt = time, updatedAt = time,
        )
        store.save(note, create = true)
        return note.uid
    }

    /** [touch]: the change is an edit, so the note's date moves. */
    suspend fun change(uids: Collection<String>, touch: Boolean = true, change: (NoteDoc) -> NoteDoc) {
        val open = lock.withLock { uids.mapNotNull { uid -> sessions[uid]?.takeUnless { it.gone.value } } }
        for (session in open) {
            session.edit(touch = touch, change = change)
            session.flush()
        }
        val closed = uids - open.mapTo(HashSet()) { it.uid }
        if (closed.isNotEmpty()) store.edit(closed) { note ->
            val next = change(note)
            if (touch && next != note) next.copy(updatedAt = maxOf(now(), note.updatedAt + 1)) else next
        }
    }

    suspend fun rename(uid: String, title: String) = change(listOf(uid)) { it.copy(title = title.trim()) }
    suspend fun setPinned(uids: Collection<String>, pinned: Boolean) = change(uids) { it.copy(pinned = pinned) }
    suspend fun setArchived(uids: Collection<String>, archived: Boolean) = change(uids) { it.copy(archived = archived) }
    suspend fun setLocked(uids: Collection<String>, locked: Boolean) = change(uids) { it.copy(locked = locked) }
    suspend fun setColor(uids: Collection<String>, color: Int) = change(uids) { it.copy(colorArgb = color) }
    suspend fun move(uids: Collection<String>, folderUid: String?) = change(uids) { it.copy(folderUid = folderUid) }

    /** Puts each note back where it was, for undo. */
    suspend fun restorePlaces(before: List<NoteHead>) {
        val byUid = before.associateBy { it.uid }
        change(byUid.keys) { note ->
            val was = byUid.getValue(note.uid)
            note.copy(folderUid = was.folderUid, archived = was.archived, deletedAt = was.deletedAt, pinned = was.pinned)
        }
    }

    suspend fun trash(uids: Collection<String>) = now().let { time -> change(uids, touch = false) { it.copy(deletedAt = it.deletedAt ?: time) } }
    suspend fun restore(uids: Collection<String>) = change(uids) { it.copy(deletedAt = null) }

    /** Cannot be undone, here or on any other device. */
    suspend fun deleteForever(uids: Collection<String>) {
        store.remove(Kind.NOTE, uids)
        for (session in lock.withLock { uids.mapNotNull { sessions.remove(it) } }) {
            session.discard()
        }
    }

    suspend fun emptyTrash() = deleteForever(index.value.notes.filter { it.deletedAt != null }.map { it.uid })

    suspend fun duplicate(uid: String): String? {
        val source = read(uid) ?: return null
        val time = now()
        val copy = source.copy(uid = UUID.randomUUID().toString(), title = "${source.title} (copy)".trim(), createdAt = time,
            updatedAt = time, position = time, deletedAt = null)
        store.save(copy, create = true)
        return copy.uid
    }

    suspend fun addTag(uids: Collection<String>, name: String) {
        val clean = name.trim().removePrefix("#").trim()
        if (clean.isEmpty()) return
        // One spelling for one tag, whatever was typed this time.
        val known = index.value.notes.firstNotNullOfOrNull { note -> note.tags.firstOrNull { it.equals(clean, ignoreCase = true) } } ?: clean
        change(uids) { note -> if (note.tags.any { it.equals(known, ignoreCase = true) }) note else note.copy(tags = note.tags + known) }
    }

    suspend fun removeTag(uids: Collection<String>, name: String) =
        change(uids) { note -> note.copy(tags = note.tags.filterNot { it.equals(name, ignoreCase = true) }) }

    suspend fun renameTag(old: String, new: String) {
        val clean = new.trim().removePrefix("#").trim()
        if (clean.isEmpty() || clean == old) return
        change(index.value.notes.filter { note -> note.tags.any { it.equals(old, ignoreCase = true) } }.map { it.uid }) { note ->
            note.copy(tags = note.tags.map { if (it.equals(old, ignoreCase = true)) clean else it }.distinctBy { it.lowercase() })
        }
    }

    suspend fun deleteTag(name: String) =
        removeTag(index.value.notes.filter { note -> note.tags.any { it.equals(name, ignoreCase = true) } }.map { it.uid }, name)

    // ---- the manual order ------------------------------------------------------------------------

    /**
     * Puts [uid] in front of [before], or last when that is null, in the list [shown] on screen. If
     * that list was sorted some other way ([manual] false), its order becomes the manual one first.
     */
    suspend fun reorder(uid: String, before: String?, shown: List<NoteHead>, manual: Boolean) {
        val moving = shown.firstOrNull { it.uid == uid } ?: return
        val rest = shown.filter { it.uid != uid }
        val at = before?.let { b -> rest.indexOfFirst { it.uid == b } }?.takeIf { it >= 0 } ?: rest.size
        val target = if (manual) NotePositions.between(
            rest.getOrNull(at - 1)?.takeIf { it.pinned == moving.pinned }?.position,
            rest.getOrNull(at)?.takeIf { it.pinned == moving.pinned }?.position,
        ) else null
        if (target != null) return change(listOf(uid), touch = false) { it.copy(position = target) }
        val order = rest.toMutableList().apply { add(at, moving) }
        // Pinned notes have a shelf of their own above the others.
        val moved = order.groupBy { it.pinned }.values.fold(emptyMap<String, Long>()) { all, notes ->
            all + NotePositions.inOrder(notes.map { it.position }).mapKeys { notes[it.key].uid }
        }
        change(moved.keys, touch = false) { it.copy(position = moved.getValue(it.uid)) }
    }

    // ---- folders ---------------------------------------------------------------------------------

    /** Null when the parent is already as deep as folders go. */
    suspend fun createFolder(name: String, parentUid: String?, color: Int = 0): String? {
        if (name.isBlank() || folderDepth(index.value.folders, parentUid) >= MAX_FOLDER_DEPTH) return null
        val time = now()
        val folder = FolderDoc(UUID.randomUUID().toString(), name.trim(), parentUid, color, time, time)
        store.save(folder, create = true)
        return folder.uid
    }

    suspend fun changeFolder(uid: String, change: (FolderDoc) -> FolderDoc) {
        val folder = index.value.folders.firstOrNull { it.uid == uid } ?: return
        val next = change(folder)
        if (next != folder) store.save(next.copy(updatedAt = maxOf(now(), folder.updatedAt + 1)))
    }

    suspend fun renameFolder(uid: String, name: String) { if (name.isNotBlank()) changeFolder(uid) { it.copy(name = name.trim()) } }

    fun canMoveFolder(uid: String, parentUid: String?): Boolean {
        val folders = index.value.folders
        val tree = folderTree(folders, uid)
        if (parentUid in tree) return false
        val height = tree.maxOf { folderDepth(folders, it) } - folderDepth(folders, uid) + 1
        return folderDepth(folders, parentUid) + height <= MAX_FOLDER_DEPTH
    }

    suspend fun moveFolder(uid: String, parentUid: String?) { if (canMoveFolder(uid, parentUid)) changeFolder(uid) { it.copy(parentUid = parentUid) } }

    /**
     * Deletes a folder and the ones in it. Their notes stay and are then in no folder: a folder uid
     * nobody knows means none, so the notes themselves need no new version.
     */
    suspend fun deleteFolder(uid: String) = store.remove(Kind.FOLDER, folderTree(index.value.folders, uid))

    companion object {
        const val MAX_FOLDER_DEPTH = 3
        const val MAX_PAGES = 500
    }
}
