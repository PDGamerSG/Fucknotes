package com.example.fucknotes.document.formats.docx

import com.example.fucknotes.document.Comment
import com.example.fucknotes.document.formats.XmlNode
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** Comments by Word's id. Replies are joined to the comment they answer. */
internal class DocxComments(zip: DocxPackage) {
    private val byId = LinkedHashMap<String, Comment>()
    /** Comments that some of the text is marked with. */
    val placed = LinkedHashSet<String>()

    init {
        val extra = HashMap<String, XmlNode>()
        zip.related("commentsExtended")?.xml?.each("w15:commentEx") { node -> node.attr("w15:paraId")?.let { extra[it] = node } }
        val idOfParagraph = HashMap<String, String>()
        zip.related("comments")?.xml?.each("w:comment") { node ->
            val id = node.attr("w:id") ?: return@each
            val paragraphs = node.descendants().filter { it.name == "w:p" }.toList()
            val text = paragraphs.joinToString("\n") { p -> text(p) }.trim()
            paragraphs.forEach { p -> p.attr("w14:paraId")?.let { idOfParagraph[it] = id } }
            val more = paragraphs.lastOrNull()?.attr("w14:paraId")?.let(extra::get)
            val parent = more?.attr("w15:paraIdParent")?.let(idOfParagraph::get)
            val author = node.attr("w:author").orEmpty()
            if (parent != null && parent in byId) {
                byId[parent] = byId.getValue(parent).let { it.copy(text = "${it.text}\n$author: $text") }
            } else {
                byId[id] = Comment(author, text, time(node.attr("w:date")), more?.attr("w15:done").let { it == "1" || it == "true" })
            }
        }
    }

    private fun text(p: XmlNode): String = buildString {
        for (node in p.descendants()) when (node.name) { "w:t" -> append(node.text); "w:tab" -> append('\t'); "w:br", "w:cr" -> append('\n') }
    }

    operator fun contains(id: String) = id in byId

    fun placedOnly(): Map<String, Comment> = byId.filterKeys { it in placed }
    /** Those the text does not show, such as ones on nothing or on something left out. */
    fun lost(): List<Comment> = byId.filterKeys { it !in placed }.values.filter { it.text.isNotBlank() }

    private fun time(text: String?): Long = text?.let {
        runCatching { Instant.parse(it).toEpochMilli() }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { LocalDateTime.parse(it).toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull()
    } ?: 0L
}
