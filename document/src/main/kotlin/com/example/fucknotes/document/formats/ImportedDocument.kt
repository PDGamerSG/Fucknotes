package com.example.fucknotes.document.formats

import com.example.fucknotes.document.RichDocument
import java.io.IOException
import java.security.MessageDigest

/** A document read from a file or the clipboard, with the pictures it needs. */
class ImportedDocument(
    val document: RichDocument,
    /** By the SHA-256 the document names them with. */
    val media: Map<String, MediaBytes>,
    val title: String?,
    /** Plain sentences for the user: what this app could not show the way the file has it. */
    val warnings: List<String>,
)

class MediaBytes(val extension: String, val bytes: ByteArray)

/** The file cannot be opened at all. The message is a sentence for the user. */
class UnreadableFile(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Pictures and warnings gathered while a file is read; each of either is kept once. */
internal class ImportNotes {
    val media = LinkedHashMap<String, MediaBytes>()
    private val warned = LinkedHashSet<String>()
    private var mediaSize = 0L

    val warnings: List<String> get() = warned.toList()

    fun warn(message: String) {
        // A hostile file must not turn the list into a second document.
        if (warned.size < MAX_WARNINGS) warned += message
    }

    /** Stores the picture and returns its name, or null when the bytes are no picture the apps can draw. */
    fun picture(bytes: ByteArray): StoredPicture? {
        val info = PictureInfo.of(bytes) ?: return null
        val sha = sha256(bytes)
        if (sha !in media) {
            if (mediaSize + bytes.size > MAX_MEDIA) {
                warn("The file holds more pictures than fit in a document. Some were left out.")
                return null
            }
            mediaSize += bytes.size
            media[sha] = MediaBytes(info.extension, bytes)
        }
        return StoredPicture(sha, info)
    }

    companion object {
        const val MAX_MEDIA = 200L * 1024 * 1024
        private const val MAX_WARNINGS = 40
    }
}

internal class StoredPicture(val sha256: String, val info: PictureInfo)

internal fun sha256(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    val hex = "0123456789abcdef"
    return buildString(64) { for (b in digest) { append(hex[b.toInt() shr 4 and 15]); append(hex[b.toInt() and 15]) } }
}
