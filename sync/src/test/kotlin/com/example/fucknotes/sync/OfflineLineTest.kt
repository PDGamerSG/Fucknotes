package com.example.fucknotes.sync

import org.junit.Assert.assertEquals
import org.junit.Test

class OfflineLineTest {
    @Test fun `everything here`() {
        assertEquals("All 124 notes are on this tablet, 1.2 GB", offlineLine(124, emptyList(), 1_234_000_000, true, "tablet"))
        assertEquals("All 2 notes are on this Mac", offlineLine(2, emptyList(), null, true, "Mac"))
        assertEquals("1 note is on this phone, 12 MB", offlineLine(1, emptyList(), 12_300_000, true, "phone"))
    }

    @Test fun `all is only said after a sync`() =
        assertEquals("7 notes are on this computer, 1 KB", offlineLine(7, emptyList(), 300, false, "computer"))

    @Test fun `some still coming`() = assertEquals(
        "3 of 5 notes are complete on this tablet. The others are downloading: 40 of 84 pages and files are here",
        offlineLine(5, listOf(Arrival(30, 60), Arrival(14, 24)), 5_000_000, true, "tablet"),
    )

    @Test fun `nothing yet`() =
        assertEquals("Your notes will be kept on this tablet, also for when you are offline", offlineLine(0, emptyList(), 0, false, "tablet"))
}
