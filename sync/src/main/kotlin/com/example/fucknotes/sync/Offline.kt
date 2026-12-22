package com.example.fucknotes.sync

import java.util.Locale

/** The pictures and recordings of one note: how many have yet to come to this device, of how many. */
data class Arrival(val missing: Int, val total: Int) {
    val here: Int get() = total - missing
    val label: String get() = "Downloading, $here of $total here"
}

/**
 * What the user reads about working without internet, the same on every device.
 *
 * [place] is "tablet", "phone", "Mac" or "computer". "All" is only said when [levelWithAccount]:
 * before the first sync of a session the account may hold notes this device has not heard of.
 */
fun offlineLine(notes: Int, waiting: Collection<Arrival>, bytes: Long?, levelWithAccount: Boolean, place: String): String {
    if (waiting.isEmpty()) {
        val size = bytes?.let { ", ${sizeLabel(it)}" }.orEmpty()
        return when {
            notes == 0 -> "Your notes will be kept on this $place, also for when you are offline"
            notes == 1 -> "1 note is on this $place$size"
            levelWithAccount -> "All $notes notes are on this $place$size"
            else -> "$notes notes are on this $place$size"
        }
    }
    val total = waiting.sumOf { it.total }
    val here = waiting.sumOf { it.here }
    val ready = (notes - waiting.size).coerceAtLeast(0)
    return "$ready of $notes notes are complete on this $place. The others are downloading: $here of $total pages and files are here"
}

/**
 * Said instead of writing a file to keep when [missing] pictures or recordings have yet to come: a
 * copy may not quietly lack a page. Null when everything is here.
 */
fun stillDownloading(missing: Int, place: String): String? = when (missing) {
    0 -> null
    1 -> "One page or picture is still downloading. Try again when everything is on this $place."
    else -> "$missing pages or pictures are still downloading. Try again when everything is on this $place."
}

/** "830 KB", "12 MB", "1.2 GB", in the units shops and system settings count in. */
fun sizeLabel(bytes: Long): String = when {
    bytes < 1_000_000 -> "${(bytes + 999) / 1_000} KB"
    bytes < 1_000_000_000 -> "${(bytes + 500_000) / 1_000_000} MB"
    else -> String.format(Locale.ROOT, "%.1f GB", bytes / 1e9)
}
