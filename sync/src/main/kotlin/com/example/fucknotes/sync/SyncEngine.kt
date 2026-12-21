package com.example.fucknotes.sync

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class SyncStatus(
    val phase: Phase = Phase.IDLE,
    val message: String = "",
    val done: Int = 0,
    val total: Int = 0,
    val lastSyncAt: Long = 0,
    /** Locked notes that were never synced; they stay on their device. */
    val heldBack: Int = 0,
) {
    enum class Phase { IDLE, SYNCING, OFFLINE, SIGN_IN, ERROR }
}

/** Stub; the engine lands here. */
class SyncEngine(
    private val local: LocalStore,
    private val remote: RemoteStore,
    private val device: DeviceInfo,
    private val canWrite: Boolean = true,
) {
    val status: StateFlow<SyncStatus> = MutableStateFlow(SyncStatus())
    val devices: StateFlow<List<DeviceInfo>> = MutableStateFlow(emptyList())

    suspend fun syncOnce(): Unit = TODO()
    suspend fun run(): Unit = TODO()
    suspend fun removeDevice(id: String): Unit = TODO()
}
