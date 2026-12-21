package com.example.fucknotes.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YouTubeLinkTest {
    private val id = "ABC-09xyz_X"

    @Test fun parsesCommonLinksAndDropsTrackingParameters() {
        listOf(
            "https://www.youtube.com/watch?list=foo&v=$id&si=a",
            "https://youtu.be/$id?si=shared",
            "https://m.youtube.com/shorts/$id",
            "youtube.com/live/$id",
            "https://www.youtube-nocookie.com/embed/$id",
        ).forEach { assertEquals(it, id, youtubeVideoId(it)) }
    }

    @Test fun rejectsOtherOriginsAndMalformedIds() {
        listOf(
            "https://youtu.be.example.org/$id",
            "https://youtube.com@example.org/watch?v=$id",
            "https://youtu.be/$id/injected",
            "https://youtube.com/watch?v=abc%22",
            "https://youtube.com/watch?v=123",
            "file:///tmp/watch?v=$id",
            "javascript:alert(1)",
            "",
        ).forEach { assertNull(it, youtubeVideoId(it)) }
    }
}
