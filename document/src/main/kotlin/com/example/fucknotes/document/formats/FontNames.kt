package com.example.fucknotes.document.formats

/** The bundled fonts that stand in for Word's, and the names a Word file must say instead. */
internal object FontNames {
    private val twins = mapOf(
        "carlito" to "Calibri", "caladea" to "Cambria", "arimo" to "Arial",
        "tinos" to "Times New Roman", "cousine" to "Courier New", "gelasio" to "Georgia",
        "comic relief" to "Comic Sans MS",
    )

    /** The name other programs know the font by. */
    fun outside(name: String): String = twins[name.trim().lowercase()] ?: name

    fun same(a: String?, b: String?): Boolean =
        a == b || (a != null && b != null && outside(a).equals(outside(b), ignoreCase = true))

    /** For CSS: something like it where the font is not installed. */
    fun generic(name: String): String = when (outside(name).lowercase()) {
        "courier new", "consolas", "menlo", "jetbrains mono", "monaco" -> "monospace"
        "cambria", "times new roman", "georgia", "lora", "playfair display", "noto serif devanagari", "garamond" -> "serif"
        "comic sans ms", "caveat", "patrick hand", "kalam", "dancing script" -> "cursive"
        else -> "sans-serif"
    }
}
