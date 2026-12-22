package com.example.fucknotes.ui.common

/**
 * Moments a user can see, such as "the page is on screen", named so that they can be timed.
 *
 * The app only announces them. The bench build (`app/src/bench`) is the one that listens, so a
 * release pays for a null check and nothing else.
 */
object Milestones {
    @Volatile var listener: ((String) -> Unit)? = null

    fun reach(name: String) {
        listener?.invoke(name)
    }
}
