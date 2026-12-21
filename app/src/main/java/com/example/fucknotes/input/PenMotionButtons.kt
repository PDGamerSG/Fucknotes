package com.example.fucknotes.input

/** Tracks physical switches independently of pen-tip contact and repeated hover packets. */
internal class PenMotionButtons {
    data class Transitions(val pressed: Int, val released: Int)

    private val heldByDevice = mutableMapOf<Int, Int>()

    fun update(
        deviceId: Int,
        buttons: Int,
        pressButton: Int = 0,
        releaseButton: Int = 0,
        cancelled: Boolean = false,
        preserveUnreported: Boolean = false,
    ): Transitions? {
        val previous = heldByDevice[deviceId] ?: 0
        val current = when {
            cancelled -> 0
            // Explicit transitions take priority over delayed buttonState.
            releaseButton != 0 -> (previous or buttons) and releaseButton.inv()
            pressButton != 0 -> previous or buttons or pressButton
            preserveUnreported -> previous or buttons
            else -> buttons
        }
        if (current == 0) heldByDevice.remove(deviceId) else heldByDevice[deviceId] = current
        val pressed = current and previous.inv()
        // Also forward an explicit release whose press was seen only by the key stream.
        val released = (previous and current.inv()) or releaseButton
        return if (pressed == 0 && released == 0) null else Transitions(pressed, released)
    }

    fun clear() = heldByDevice.clear()
}
