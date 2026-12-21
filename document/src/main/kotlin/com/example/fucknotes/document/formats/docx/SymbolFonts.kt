package com.example.fucknotes.document.formats.docx

/** Characters of Word's picture fonts, which mean nothing without the font, as real Unicode ones. */
internal object SymbolFonts {
    private val wingdings = mapOf(
        0x6C to '\u25CF', 0x6D to '\u274D', 0x6E to '\u25A0', 0x6F to '\u25A1', 0x71 to '\u2751', 0x72 to '\u2752',
        0x74 to '\u29EB', 0x75 to '\u25C6', 0x76 to '\u2756', 0x9F to '\u2022', 0xA7 to '\u25AA', 0xA8 to '\u25FB',
        0xD8 to '\u27A2', 0xE0 to '\u2192', 0xDF to '\u2190', 0xE1 to '\u2191', 0xE2 to '\u2193', 0xE8 to '\u2794',
        0xF0 to '\u21E8', 0xFB to '\u2718', 0xFC to '\u2714', 0xFD to '\u2612', 0xFE to '\u2611', 0x4A to '\u263A',
        0x4C to '\u2639', 0x46 to '\u261E', 0x28 to '\u260E', 0x2A to '\u2709', 0xAB to '\u2605',
    )
    private const val GREEK_FROM = 0x41
    private const val GREEK_UPPER = "ΑΒΧΔΕΦΓΗΙϑΚΛΜΝΟΠΘΡΣΤΥςΩΞΨΖ"
    private const val GREEK_LOWER = "αβχδεφγηιϕκλμνοπθρστυϖωξψζ"
    private val symbol = mapOf(
        0xB7 to '\u2022', 0xB0 to '\u00B0', 0xB1 to '\u00B1', 0xB3 to '\u2265', 0xA3 to '\u2264', 0xB4 to '\u00D7', 0xB8 to '\u00F7',
        0xB9 to '\u2260', 0xBA to '\u2261', 0xBB to '\u2248', 0xA5 to '\u221E', 0xAE to '\u2192', 0xAC to '\u2190', 0xAD to '\u2191',
        0xAF to '\u2193', 0xAB to '\u2194', 0xDE to '\u21D2', 0xDB to '\u21D4', 0xC7 to '\u2229', 0xC8 to '\u222A', 0xCE to '\u2208',
        0xCF to '\u2209', 0xCC to '\u2282', 0xCD to '\u2286', 0xD1 to '\u2207', 0xD6 to '\u221A', 0xE5 to '\u2211', 0xF2 to '\u222B',
        0xD5 to '\u220F', 0xB6 to '\u2202', 0x22 to '\u2200', 0x24 to '\u2203', 0xD8 to '\u00AC', 0xD9 to '\u2227', 0xDA to '\u2228',
        0x2D to '\u2212', 0xC6 to '\u2205', 0xD0 to '\u2220', 0xB5 to '\u221D', 0x5E to '\u22A5', 0x27 to '\u220B', 0x40 to '\u2245',
    )

    /** [c] may be the plain code or the one Word moves into the private range at F000. */
    fun unicode(font: String?, c: Char): Char {
        val code = if (c.code in 0xF000..0xF0FF) c.code - 0xF000 else c.code
        val name = font?.lowercase().orEmpty()
        return when {
            name == "wingdings" -> wingdings[code]
            name == "symbol" || c.code in 0xF000..0xF0FF && name.isEmpty() -> symbol[code]
                ?: GREEK_UPPER.getOrNull(code - GREEK_FROM) ?: GREEK_LOWER.getOrNull(code - GREEK_FROM - 32)
            else -> null
        } ?: if (code in 0x20..0x7E) code.toChar() else if (c.code in 0xE000..0xF8FF) '\u2022' else c
    }
}
