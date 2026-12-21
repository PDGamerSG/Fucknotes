package com.example.fucknotes.media

/**
 * What an incoming file is, from the little a sender tells us.
 *
 * A VIEW or SEND intent may carry the right type, a legacy PowerPoint type for a modern deck, an
 * `application/octet-stream` from a download, or nothing at all; the file name is the second
 * witness. Pure Kotlin so the rules are checked on the JVM.
 */
object DocumentType {
    const val MIME_DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    const val MIME_PDF = "application/pdf"
    const val MIME_PPTX = "application/vnd.openxmlformats-officedocument.presentationml.presentation"
    const val MIME_PPT = "application/vnd.ms-powerpoint"

    /** Every type seen in the wild for a PowerPoint deck, modern or legacy. */
    val slideTypes: Set<String> = setOf(
        MIME_PPTX,
        MIME_PPT,
        "application/mspowerpoint",
        "application/x-mspowerpoint",
        "application/powerpoint",
    )

    val pdfTypes: Set<String> = setOf(MIME_PDF, "application/x-pdf")

    const val MIME_TEXT = "text/plain"
    val markdownTypes: Set<String> = setOf("text/markdown", "text/x-markdown")
    val webTypes: Set<String> = setOf("text/html", "application/xhtml+xml")

    /** What the picker for editable files offers. Many file apps know Markdown only as a file of no type. */
    val editableTypes: Array<String> = arrayOf(MIME_DOCX, "text/*", "application/octet-stream")

    enum class Kind(val label: String) {
        PDF("PDF"), SLIDES("presentation"), DOCX("Word document"),
        MARKDOWN("Markdown file"), HTML("web page"), TEXT("text file"),
    }

    /** Returns null for unsupported files. */
    fun kindOf(type: String?, name: String?): Kind? {
        val mime = type.orEmpty().substringBefore(';').trim().lowercase()
        val file = name.orEmpty().trim().lowercase()
        return when {
            mime == MIME_DOCX || file.endsWith(".docx") -> Kind.DOCX
            mime in slideTypes || file.endsWith(".pptx") || file.endsWith(".ppt") -> Kind.SLIDES
            mime in pdfTypes || file.endsWith(".pdf") -> Kind.PDF
            // Any of these may be sent as plain text, so the name is asked before the type.
            file.endsWith(".md") || file.endsWith(".markdown") || mime in markdownTypes -> Kind.MARKDOWN
            file.endsWith(".html") || file.endsWith(".htm") || mime in webTypes -> Kind.HTML
            file.endsWith(".txt") || mime == MIME_TEXT -> Kind.TEXT
            else -> null
        }
    }
}
