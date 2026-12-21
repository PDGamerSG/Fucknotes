package com.example.fucknotes.sync

import java.io.File

/** Stub; the Drive client lands here. */
class DriveRemote(
    private val tokens: Tokens,
    private val baseUrl: String = "https://www.googleapis.com",
) : RemoteStore {
    fun interface Tokens { suspend fun token(forceRefresh: Boolean): String }

    override suspend fun account(): RemoteStore.Account = TODO()
    override suspend fun list(): RemoteStore.Listing = TODO()
    override suspend fun changesSince(cursor: String): RemoteStore.Delta = TODO()
    override suspend fun create(name: String, content: ByteArray, description: String): RemoteStore.RemoteFile = TODO()
    override suspend fun create(name: String, content: File): RemoteStore.RemoteFile = TODO()
    override suspend fun describe(id: String, description: String): Unit = TODO()
    override suspend fun read(id: String): ByteArray = TODO()
    override suspend fun read(id: String, to: File): Unit = TODO()
    override suspend fun delete(id: String): Unit = TODO()
    override fun serverNow(): Long = System.currentTimeMillis()
}
