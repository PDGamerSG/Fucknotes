package com.example.fucknotes.sync

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** What a synced thing is. The names are stored in remote file names; do not rename them. */
enum class Kind(val key: String) { FOLDER("folder"), NOTE("note") }

/** The two halves of an item's state, hashed apart so a shelf move never clashes with writing. */
@Serializable
data class StateHash(val content: String, val meta: String)

/** A folder or a note as every device sees it: no local ids, no local paths. */
sealed interface Doc {
    val uid: String
    /** When the user last changed it, by the clock of the device that did. */
    val updatedAt: Long
    fun hash(): StateHash
}

@Serializable
data class FolderDoc(
    override val uid: String,
    val name: String,
    val parentUid: String? = null,
    val colorArgb: Int = 0,
    val createdAt: Long = 0,
    override val updatedAt: Long = 0,
) : Doc {
    override fun hash() = StateHash("", sha256(syncJson.encodeToString(copy(updatedAt = 0))))
}

/** Enum-like fields hold the Android enum constant names; readers fall back on unknown values. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class NoteDoc(
    override val uid: String,
    val title: String = "",
    /** TEXT, CHECKLIST, DRAWING (endless canvas), NOTEBOOK or DOCUMENT. */
    val type: String = "TEXT",
    val body: String = "",
    val checklistJson: String = "",
    val drawingJson: String = "",
    val paperStyle: String = "PLAIN",
    val colorArgb: Int = 0,
    val lineColorArgb: Int = 0,
    val lineSpacingDp: Int = 0,
    val pageFormat: String = "A4",
    val pageCount: Int = 1,
    val pagesExplicitlyCreated: Boolean = false,
    val appearance: String = "FOLLOW",
    val media: List<MediaRef> = emptyList(),
    /**
     * A DOCUMENT's `RichDocument`; its words are also in [body]. Left out of the JSON while blank,
     * so every other note keeps the hash it had before documents existed.
     */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val documentJson: String = "",
    // From here on: where the note sits, not what is written in it.
    val folderUid: String? = null,
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val locked: Boolean = false,
    /** Epoch millis the note went to the trash, or null while it is live. */
    val deletedAt: Long? = null,
    val reminderAt: Long? = null,
    val position: Long = 0,
    val tags: List<String> = emptyList(),
    val createdAt: Long = 0,
    override val updatedAt: Long = 0,
) : Doc {
    /** The same note with [other]'s place on the shelf. */
    fun withMetaOf(other: NoteDoc) = copy(
        folderUid = other.folderUid, pinned = other.pinned, archived = other.archived, locked = other.locked,
        deletedAt = other.deletedAt, reminderAt = other.reminderAt, position = other.position, tags = other.tags,
    )

    override fun hash(): StateHash {
        val blank = NoteDoc(uid = "")
        val content = withMetaOf(blank).copy(uid = "", createdAt = 0, updatedAt = 0)
        val meta = blank.withMetaOf(this).copy(tags = tags.sortedBy { it.lowercase() })
        return StateHash(sha256(syncJson.encodeToString(content)), sha256(syncJson.encodeToString(meta)))
    }
}

/** One picture or recording. Its bytes live in a blob named by their own SHA-256. */
@Serializable
data class MediaRef(
    val sha256: String,
    /** File extension without the dot. */
    val extension: String,
    /** IMAGE or AUDIO. */
    val type: String,
    val durationMs: Long = 0,
    val createdAt: Long = 0,
    /** Null for a loose attachment, otherwise a picture under that page's ink. */
    val pageIndex: Int? = null,
    val x: Float = 0f,
    val y: Float = 0f,
    val width: Float = 0f,
    val height: Float = 0f,
)

/** One of the account's devices, as the Devices list shows it. */
@Serializable
data class DeviceInfo(
    val id: String,
    /** "Xiaomi Pad 7", "Pallab's MacBook Air". */
    val name: String,
    /** android, macos, windows or linux. */
    val platform: String,
    val appVersion: String = "",
    /** Last contact, by the server's clock. */
    val lastSeenAt: Long = 0,
) {
    fun isOnline(now: Long): Boolean = now - lastSeenAt < ONLINE_WINDOW_MS

    companion object { const val ONLINE_WINDOW_MS = 150_000L }
}

/** An earlier version, with its state, so a merge can tell which side changed what. */
@Serializable
data class Ancestor(val rev: String, val hash: StateHash)

/**
 * One immutable version of an item, as stored remotely. A change is a new file whose [ancestors]
 * name what it replaces, newest first; nothing is ever overwritten, so two devices writing at the
 * same moment leave two files behind instead of one lost edit.
 */
@Serializable
data class Revision(
    val format: Int = FORMAT,
    val rev: String,
    val ancestors: List<Ancestor> = emptyList(),
    /** Name of the device that wrote it. */
    val device: String = "",
    val hash: StateHash = StateHash("", ""),
    /** Both null: the item was deleted for good. */
    val note: NoteDoc? = null,
    val folder: FolderDoc? = null,
) {
    /** The bytes arrived but do not make a version this build can use. */
    class Damaged(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

    val doc: Doc? get() = note ?: folder

    /** Builds from before documents would open one as its bare words and save it back that way. */
    private val needs: Int get() = if (note?.type == "DOCUMENT") FORMAT else 1

    fun encode(): ByteArray = ByteArrayOutputStream().also { out ->
        GZIPOutputStream(out).use { it.write(syncJson.encodeToString(copy(format = needs)).toByteArray()) }
    }.toByteArray()

    companion object {
        const val FORMAT = 2
        const val MAX_ANCESTORS = 40

        fun decode(bytes: ByteArray): Revision {
            val revision = try {
                GZIPInputStream(ByteArrayInputStream(bytes)).use { syncJson.decodeFromString<Revision>(it.readBytes().decodeToString()) }
            } catch (error: Exception) {
                throw Damaged("a saved version cannot be read", error)
            }
            if (revision.format > FORMAT) throw Damaged("it was saved by a newer version of the app. Update to open it.")
            return revision
        }
    }
}

internal val syncJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

fun sha256(text: String): String = sha256(text.toByteArray())

fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
