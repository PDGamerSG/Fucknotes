package com.example.fucknotes.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class WordCountTest {
    private fun slow(text: String) = text.split(Regex("\\s+")).count { it.isNotBlank() }

    @Test
    fun countsLikeSplittingOnWhitespace() {
        val alphabet = "ab. \n\t\r\u000B\u00A0\u2003é"
        val random = Random(3)
        repeat(5_000) {
            val text = String(CharArray(random.nextInt(24)) { alphabet.random(random) })
            assertEquals("\"$text\"", slow(text), countWords(text))
        }
    }
}
