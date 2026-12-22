package com.example.fucknotes.data.document

import com.example.fucknotes.data.db.AppDatabase
import com.example.fucknotes.data.db.AttachmentEntity
import com.example.fucknotes.data.db.NoteEntity
import com.example.fucknotes.data.db.SyncBlobEntity
import com.example.fucknotes.data.db.SyncNoteStamp
import com.example.fucknotes.data.db.writeTransaction
import com.example.fucknotes.data.model.AttachmentType
import com.example.fucknotes.data.model.NoteType
import com.example.fucknotes.data.model.PageAppearance
import com.example.fucknotes.document.DocumentCodec
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.NewerDocument
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.pictures
import com.example.fucknotes.document.plainText
import com.example.fucknotes.sync.fileHash
import com.example.fucknotes.sync.mediaFile
import com.example.fucknotes.sync.mediaHash
import com.example.fucknotes.sync.mediaPlace
import com.example.fucknotes.sync.pruneMedia
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import java.io.File

/** A document as it is stored: its JSON, and its words for search, the shelf and older builds. */
class StoredDocument(val json: String, val words: String)

/** What a note's JSON turned out to be. */
class ReadDocument(
    val document: RichDocument,
    /** Why it can only be read here; null for a document that can be edited. */
    val problem: String? = null,
)

/**
 * Documents and their pictures in the database.
 *
 * A document names a picture by the hash of its bytes. Here that name leads to an attachment row
 * of the same note, which is what makes sync, backup and export carry the picture along.
 */
class DocumentRepository(private val db: AppDatabase) {
    private val notes = db.noteDao()
    private val attachments = db.attachmentDao()
    private val sync = db.syncDao()

    /** A new note holding [document]. [pictures] are files in the media folder with their extensions. */
    suspend fun create(folderId: Long?, title: String, document: RichDocument, pictures: List<Pair<File, String>> = emptyList()): Long {
        val stored = encode(document)
        val now = System.currentTimeMillis()
        val hashes = withContext(Dispatchers.IO) { pictures.map { fileHash(it.first) } }
        return db.writeTransaction {
            val id = notes.insert(NoteEntity(
                title = title.trim(), type = NoteType.DOCUMENT, folderId = folderId, createdAt = now, updatedAt = now, position = now,
                body = stored.words, documentJson = stored.json,
                // Like every new note: light, whatever the app is set to.
                appearance = PageAppearance.LIGHT,
            ))
            pictures.forEachIndexed { i, (file, extension) -> file(id, file, extension, hashes[i]) }
            link(id, document.pictures())
            id
        }
    }

    /** What [note] holds. One this build cannot read is shown as its bare words, and never written back. */
    suspend fun read(note: NoteEntity): ReadDocument = withContext(Dispatchers.Default) { readNow(note) }

    fun readNow(note: NoteEntity): ReadDocument = try {
        ReadDocument(DocumentCodec.decode(note.documentJson))
    } catch (_: NewerDocument) {
        ReadDocument(documentOfWords(note.body), "This document was made with a newer version of the app. " +
            "Update the app to edit it. Until then you see its words, and nothing in it is changed.")
    } catch (_: SerializationException) {
        ReadDocument(documentOfWords(note.body), "This document could not be read. " +
            "You see its words, and what is stored is left as it is.")
    }

    suspend fun encode(document: RichDocument): StoredDocument = withContext(Dispatchers.Default) {
        StoredDocument(DocumentCodec.encode(document), document.plainText())
    }

    /** Null [stored] keeps the content as it is and saves only what stands around it. */
    suspend fun save(id: Long, title: String, appearance: PageAppearance, stored: StoredDocument?, pictures: List<ImageBlock> = emptyList()) =
        db.writeTransaction {
            val now = System.currentTimeMillis()
            if (stored == null) notes.saveHeading(id, title, appearance, now)
            else {
                notes.saveDocument(id, title, stored.words, stored.json, appearance, now)
                link(id, pictures)
            }
        }

    /** Gives a page of a document its colour, from the shelf's colour picker; 0 takes it away. */
    suspend fun setPageColor(note: NoteEntity, color: Int) {
        val read = read(note)
        if (read.problem != null) return
        val document = read.document
        save(note.id, note.title, note.appearance, encode(document.copy(setup = document.setup.copy(pageColor = color))), document.pictures())
    }

    // ---- pictures ----------------------------------------------------------

    /** Where a picture is, whichever note brought it; null when it has not arrived on this device. */
    suspend fun pictureFile(sha256: String): File? = withContext(Dispatchers.IO) { db.mediaFile(sha256) }

    /** Waits for a picture that the account still has to send. False when nothing here is waiting for it. */
    suspend fun awaitPicture(sha256: String): Boolean {
        val path = sync.blobs(sha256).firstOrNull { it.size < 0 }?.path ?: return false
        sync.observeAwaitedPaths().first { path !in it }
        return true
    }

    /** Files a picture under a note and returns its name. [file] is taken over, or deleted if it was here before. */
    suspend fun addPicture(noteId: Long, file: File, extension: String): String {
        val hash = withContext(Dispatchers.IO) { fileHash(file) }
        db.writeTransaction { file(noteId, file, extension, hash) }
        return hash
    }

    private suspend fun file(noteId: Long, file: File, extension: String, hash: String) {
        val known = db.mediaFile(hash)
        if (known == null) sync.putBlob(SyncBlobEntity(file.path, hash, file.length()))
        else if (known != file) file.delete()
        if (hash !in rowsByHash(noteId)) attach(noteId, known ?: file, extension)
    }

    private suspend fun attach(noteId: Long, file: File, extension: String) = attachments.insert(
        AttachmentEntity(noteId = noteId, path = file.path, type = AttachmentType.IMAGE, syncExtension = extension)
    )

    /**
     * Every picture the document names gets a row of this note. One pasted from another note, or
     * brought back by undo, has its bytes on the device, or on their way to it, but no row here yet.
     */
    private suspend fun link(noteId: Long, pictures: List<ImageBlock>) {
        if (pictures.isEmpty()) return
        val here = rowsByHash(noteId).keys
        pictures.filter { it.sha256 !in here }.forEach { picture ->
            db.mediaPlace(picture.sha256)?.let { attach(noteId, it, picture.extension) }
        }
    }

    /**
     * Drops the pictures the stored document no longer names. Called when its editor closes: until
     * then undo can bring one back. The document is read again here, because a sync may have
     * replaced it since the editor last saw it.
     */
    suspend fun prunePictures(noteId: Long) {
        val unused = db.writeTransaction {
            val note = notes.getNote(noteId)?.takeIf { it.type == NoteType.DOCUMENT } ?: return@writeTransaction emptyList()
            val read = readNow(note)
            if (read.problem != null) return@writeTransaction emptyList()
            val named = read.document.pictures().mapTo(HashSet()) { it.sha256 }
            val gone = rowsByHash(noteId).filterKeys { it !in named }.values.flatten()
            gone.forEach { attachments.delete(it.id) }
            if (gone.isNotEmpty()) notes.touch(noteId, System.currentTimeMillis())
            gone.map { it.path }
        }
        db.pruneMedia(unused)
    }

    private suspend fun rowsByHash(noteId: Long): Map<String, List<AttachmentEntity>> =
        attachments.forNote(noteId).filter { it.type == AttachmentType.IMAGE }
            .mapNotNull { row -> db.mediaHash(row.path)?.let { it.sha256 to row } }
            .groupBy({ it.first }, { it.second })

    // ---- around the document -----------------------------------------------

    /** Pin, lock, folder and reminder, without reading the content on every keystroke's save. */
    fun observePlace(id: Long): Flow<SyncNoteStamp?> = sync.observeNote(id).distinctUntilChanged()
}
