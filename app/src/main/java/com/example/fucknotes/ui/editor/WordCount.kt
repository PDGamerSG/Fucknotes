package com.example.fucknotes.ui.editor

/** Counted on every keystroke, so in one pass and without building the words. */
internal fun countWords(text: String): Int {
    var words = 0
    var inWord = false
    for (c in text) {
        val separates = c == ' ' || c in '\t'..'\r'
        if (separates) inWord = false
        else if (!inWord && !c.isWhitespace()) {
            inWord = true
            words++
        }
    }
    return words
}
