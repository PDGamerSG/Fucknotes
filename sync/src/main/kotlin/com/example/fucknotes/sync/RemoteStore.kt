package com.example.fucknotes.sync

import java.io.File

/** A flat set of small named files that every device of one account can reach. */
interface RemoteStore {
    data class RemoteFile(val id: String, val name: String, val description: String = "")
    data class Listing(val files: List<RemoteFile>, val cursor: String)
    data class Delta(val changed: List<RemoteFile>, val removedIds: List<String>, val cursor: String)
    data class Account(val email: String, val name: String)

    /** Thrown when the account has to sign in again before anything works. */
    class SignInRequired(message: String, cause: Throwable? = null) : Exception(message, cause)

    /** Thrown by [read] when the file is gone. */
    class Missing(id: String) : Exception("Remote file $id is gone")

    suspend fun account(): Account

    /** Everything there is. The cursor is taken before the listing, so no change falls between. */
    suspend fun list(): Listing

    /** What changed since [cursor]; one cheap request when nothing did. */
    suspend fun changesSince(cursor: String): Delta

    suspend fun create(name: String, content: ByteArray, description: String = ""): RemoteFile
    suspend fun create(name: String, content: File): RemoteFile
    suspend fun describe(id: String, description: String)
    suspend fun read(id: String): ByteArray
    suspend fun read(id: String, to: File)

    /** Deleting a file that is already gone is not an error. */
    suspend fun delete(id: String)

    /** The server's clock, from its latest answer; the device's own before the first one. */
    fun serverNow(): Long
}
