package com.example.fucknotes.input

import com.example.fucknotes.data.model.PenButton

/** One press and release across the Focus Pen's paired HID, keyboard and motion endpoints. */
internal class PenPresses {
    private class Held(val sinceMs: Long, val identities: MutableSet<Long>)
    private class Released(val held: Held, val atMs: Long)

    private val held = mutableMapOf<PenButton, Held>()
    private val released = mutableMapOf<PenButton, Released>()
    private val lastTapAt = mutableMapOf<PenButton, Long>()

    fun keyDown(button: PenButton, identity: Long, nowMs: Long, repeat: Boolean = false): PenButtonEvent? =
        if (repeat) null else press(button, identity, nowMs, key = true)

    fun keyUp(button: PenButton, identity: Long, nowMs: Long, cancelled: Boolean = false): PenButtonEvent? =
        release(button, identity, nowMs) ?: if (cancelled) null else tap(button, nowMs, identity)

    fun keyMultiple(button: PenButton, nowMs: Long): PenButtonEvent? =
        if (button in held) null else tap(button, nowMs)

    fun motionPress(button: PenButton, identity: Long, nowMs: Long): PenButtonEvent? =
        press(button, identity, nowMs, key = false)

    fun motionRelease(button: PenButton, identity: Long, nowMs: Long): PenButtonEvent? =
        release(button, identity, nowMs)

    fun reset(nowMs: Long) {
        // A key-up for an interrupted hold can still reach the window after focus returns.
        held.forEach { (button, press) -> released[button] = Released(press, nowMs) }
        held.clear()
        lastTapAt.clear()
    }

    private fun press(button: PenButton, identity: Long, nowMs: Long, key: Boolean): PenButtonEvent? {
        val current = held[button]
        if (current != null) {
            // A fresh, non-repeat DOWN from a known key endpoint can recover a missing UP. Time
            // alone never ends a hold, and motion may first report the switch after a long delay.
            val replacesLostRelease = key && identity in current.identities && nowMs - current.sinceMs > STALE_AFTER_MS
            if (!replacesLostRelease) {
                current.identities += identity
                return null
            }
        }
        val recent = released[button]
        if (recent != null && identity !in recent.held.identities && nowMs - recent.held.sinceMs < DUPLICATE_WINDOW_MS) {
            recent.held.identities += identity
            return null
        }
        if (lastTapAt[button]?.let { nowMs - it < DUPLICATE_WINDOW_MS } == true) return null
        released.remove(button)
        held[button] = Held(nowMs, mutableSetOf(identity))
        return PenButtonEvent.Pressed(button)
    }

    private fun release(button: PenButton, identity: Long, nowMs: Long): PenButtonEvent.Released? {
        val press = held.remove(button) ?: return null
        // A matching release can arrive on a different endpoint from any of the down packets.
        press.identities += identity
        released[button] = Released(press, nowMs)
        return PenButtonEvent.Released(button)
    }

    private fun tap(button: PenButton, nowMs: Long, identity: Long? = null): PenButtonEvent.Tapped? {
        val recent = released[button]
        if (recent != null) {
            val elapsed = nowMs - recent.atMs
            if (elapsed < RELEASE_GRACE_MS || (identity in recent.held.identities && elapsed < STALE_AFTER_MS)) return null
        }
        if (lastTapAt[button]?.let { nowMs - it < DUPLICATE_WINDOW_MS } == true) return null
        lastTapAt[button] = nowMs
        return PenButtonEvent.Tapped(button)
    }

    companion object {
        const val STALE_AFTER_MS = 1_500L
        private const val DUPLICATE_WINDOW_MS = 120L
        private const val RELEASE_GRACE_MS = 300L
    }
}

/** Translates the Focus Pen relay's edge packets into the same logical events as Android keys. */
internal class PenRelayEvents(private val presses: PenPresses) {
    fun down(button: PenButton, identity: Long, nowMs: Long): PenButtonEvent? =
        presses.keyDown(button, identity, nowMs)

    fun up(button: PenButton, identity: Long, nowMs: Long): PenButtonEvent? =
        // A relay can lose the down edge while the app changes focus. Keep an up-only click
        // actionable, just like the direct key path does for an uncancelled key-up.
        presses.keyUp(button, identity, nowMs, cancelled = false)
}
