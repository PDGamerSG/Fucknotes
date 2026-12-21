package com.example.fucknotes.desktop.library

import com.example.fucknotes.desktop.LibraryIndex
import com.example.fucknotes.desktop.NoteHead
import com.example.fucknotes.sync.FolderDoc
import kotlinx.serialization.Serializable

/** What the list shows. */
@Serializable
internal sealed interface Place {
    @Serializable data object All : Place
    @Serializable data object Unfiled : Place
    @Serializable data object Archive : Place
    @Serializable data object Trash : Place
    @Serializable data class Folder(val uid: String) : Place
    @Serializable data class Tag(val name: String) : Place
}

/** The same orders, under the same names, as on Android. */
internal enum class SortOrder(val label: String) {
    MANUAL("Manual order"), UPDATED_DESC("Last edited"), UPDATED_ASC("Least recently edited"),
    CREATED_DESC("Newest first"), CREATED_ASC("Oldest first"), TITLE_ASC("Title A to Z"), TITLE_DESC("Title Z to A"),
}

/** The notes of [place] in the order the Android shelf has: pinned first, then [sort], then the last edited. */
internal fun LibraryIndex.shelf(place: Place, sort: SortOrder): List<NoteHead> {
    val known = folders.mapTo(HashSet()) { it.uid }
    val shown = notes.filter { note ->
        when (place) {
            Place.All -> note.deletedAt == null && !note.archived
            // A folder that was deleted leaves its notes behind: they are in none.
            Place.Unfiled -> note.deletedAt == null && !note.archived && note.folderUid !in known
            Place.Archive -> note.deletedAt == null && note.archived
            Place.Trash -> note.deletedAt != null
            is Place.Folder -> note.deletedAt == null && !note.archived && note.folderUid == place.uid
            is Place.Tag -> note.deletedAt == null && note.tags.any { it.equals(place.name, ignoreCase = true) }
        }
    }
    return shown.sortedWith(
        when (place) {
            Place.Trash -> compareByDescending<NoteHead> { it.deletedAt }.thenBy { it.uid }
            is Place.Tag -> order(SortOrder.UPDATED_DESC)
            else -> order(sort)
        },
    )
}

private fun order(sort: SortOrder): Comparator<NoteHead> {
    val byTitle = compareBy(String.CASE_INSENSITIVE_ORDER, NoteHead::title)
    val key: Comparator<NoteHead> = when (sort) {
        SortOrder.MANUAL -> compareBy { it.position }
        SortOrder.UPDATED_DESC -> compareByDescending { it.updatedAt }
        SortOrder.UPDATED_ASC -> compareBy { it.updatedAt }
        SortOrder.CREATED_DESC -> compareByDescending { it.createdAt }
        SortOrder.CREATED_ASC -> compareBy { it.createdAt }
        SortOrder.TITLE_ASC -> byTitle
        SortOrder.TITLE_DESC -> byTitle.reversed()
    }
    return compareByDescending<NoteHead> { it.pinned }.then(key).thenByDescending { it.updatedAt }.thenBy { it.uid }
}

/** Titles and words, wherever the note is; the trash only when it is what is shown. */
internal fun LibraryIndex.search(query: String, inTrash: Boolean, inWords: (NoteHead) -> Boolean): List<NoteHead> =
    notes.filter { note ->
        (note.deletedAt != null) == inTrash &&
            (note.title.contains(query, ignoreCase = true) || note.tags.any { it.contains(query, ignoreCase = true) } || (!note.locked && inWords(note)))
    }.sortedWith(
        // A title that starts with the words is most likely the note that is meant.
        compareByDescending<NoteHead> { it.title.startsWith(query, ignoreCase = true) }
            .thenByDescending { it.title.contains(query, ignoreCase = true) }.thenByDescending { it.updatedAt },
    )

internal data class FolderRow(val folder: FolderDoc, val depth: Int, val hasChildren: Boolean)

/** Folders as rows, children under their parent, names in order. Collapsed ones hide what is in them. */
internal fun folderRows(folders: List<FolderDoc>, collapsed: Set<String>): List<FolderRow> {
    val known = folders.mapTo(HashSet()) { it.uid }
    val children = folders.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }).groupBy { it.parentUid?.takeIf(known::contains) }
    val visited = HashSet<String>()
    return buildList {
        fun visit(folder: FolderDoc, depth: Int, hidden: Boolean) {
            if (!visited.add(folder.uid)) return
            val nested = children[folder.uid].orEmpty()
            if (!hidden) add(FolderRow(folder, depth, nested.isNotEmpty()))
            for (child in nested) visit(child, depth + 1, hidden || folder.uid in collapsed)
        }
        for (folder in children[null].orEmpty()) visit(folder, 0, false)
        // Folders that hold each other have no way in from the top.
        for (folder in folders) if (folder.uid !in visited) visit(folder, 0, false)
    }
}

/** [uid] and every folder under it. */
internal fun folderTree(folders: List<FolderDoc>, uid: String): Set<String> {
    val tree = linkedSetOf(uid)
    do { val more = folders.filter { it.parentUid in tree && it.uid !in tree } } while (tree.addAll(more.map { it.uid }))
    return tree
}

/** How many folders lie above and including [uid]; 0 for none. */
internal fun folderDepth(folders: List<FolderDoc>, uid: String?): Int {
    val byUid = folders.associateBy { it.uid }
    var depth = 0
    var at = uid?.let(byUid::get)
    while (at != null && depth < 64) { depth++; at = at.parentUid?.let(byUid::get) }
    return depth
}

/** Names from the top down, for "Coast / Surveys". */
internal fun folderPath(folders: List<FolderDoc>, uid: String?): List<String> {
    val byUid = folders.associateBy { it.uid }
    val path = ArrayDeque<String>()
    var at = uid?.let(byUid::get)
    while (at != null && path.size < 64) { path.addFirst(at.name); at = at.parentUid?.let(byUid::get) }
    return path.toList()
}
