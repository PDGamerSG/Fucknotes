package com.example.fucknotes.document

/** The styles every document has. Names are stored in documents; do not rename them. */
object BuiltInStyles {
    const val NORMAL = "Normal"
    /** Paragraphs of it that follow each other are the lines of one block of code. */
    const val CODE = "Code"
    const val DEFAULT_FONT = "Carlito"

    private const val HEADING = 0xFF0F4761.toInt()
    private const val MUTED = 0xFF595959.toInt()

    val normal = NamedStyle(
        NORMAL,
        char = CharFormat(font = DEFAULT_FONT, size = 11f, color = 0xFF000000.toInt()),
        paragraph = ParagraphFormat(align = Align.START, spaceBefore = 0f, spaceAfter = 8f, lineSpacing = 1.15f,
            indentStart = 0f, indentEnd = 0f, firstLine = 0f),
    )

    private fun heading(level: Int, size: Float, before: Float, after: Float, italic: Boolean? = null) = NamedStyle(
        "Heading $level", level, CharFormat(size = size, color = HEADING, italic = italic),
        ParagraphFormat("Heading $level", spaceBefore = before, spaceAfter = after, keepWithNext = true),
    )

    val all: List<NamedStyle> = listOf(
        normal,
        NamedStyle("No Spacing", paragraph = ParagraphFormat("No Spacing", spaceAfter = 0f, lineSpacing = 1f), next = "No Spacing"),
        NamedStyle("Title", char = CharFormat(size = 28f, letterSpacing = -0.5f), paragraph = ParagraphFormat("Title", spaceAfter = 4f, lineSpacing = 1f)),
        NamedStyle("Subtitle", char = CharFormat(size = 14f, color = MUTED, letterSpacing = 0.75f), paragraph = ParagraphFormat("Subtitle", spaceAfter = 8f)),
        heading(1, 20f, 18f, 4f), heading(2, 16f, 8f, 4f), heading(3, 14f, 8f, 4f),
        heading(4, 11f, 4f, 2f, italic = true), heading(5, 11f, 4f, 2f), heading(6, 11f, 2f, 0f, italic = true),
        NamedStyle("Quote", char = CharFormat(italic = true, color = 0xFF404040.toInt()),
            paragraph = ParagraphFormat("Quote", align = Align.CENTER, spaceBefore = 8f, indentStart = 43f, indentEnd = 43f)),
        NamedStyle("Callout", paragraph = ParagraphFormat("Callout", shading = 0xFFEAF2FB.toInt(), indentStart = 10f, indentEnd = 10f,
            border = ParagraphBorder(0xFF2F6FBF.toInt(), 3f, start = true)), next = "Callout"),
        NamedStyle(CODE, char = CharFormat(font = "Cousine", size = 9.5f),
            paragraph = ParagraphFormat(CODE, spaceAfter = 0f, lineSpacing = 1.25f, shading = 0xFFF3F4F6.toInt(), indentStart = 14f, indentEnd = 14f), next = CODE),
        NamedStyle("Caption", char = CharFormat(size = 9f, italic = true, color = MUTED),
            paragraph = ParagraphFormat("Caption", align = Align.CENTER, spaceAfter = 10f, lineSpacing = 1f)),
    )

    val byName: Map<String, NamedStyle> = all.associateBy { it.name }
}

/** The formatting text of this paragraph has before its spans: Normal, then the paragraph's style. */
fun RichDocument.baseChar(paragraph: Paragraph): CharFormat =
    style(BuiltInStyles.NORMAL).char.with(style(paragraph.format.style).char)

/** Every property resolved: Normal, then the style, then the paragraph itself. */
fun RichDocument.resolved(paragraph: Paragraph): ParagraphFormat =
    style(BuiltInStyles.NORMAL).paragraph.with(style(paragraph.format.style).paragraph).with(paragraph.format)
