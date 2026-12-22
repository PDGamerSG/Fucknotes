package com.example.fucknotes.document.templates

import com.example.fucknotes.document.Align
import com.example.fucknotes.document.BuiltInStyles
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ContentsBlock
import com.example.fucknotes.document.Field
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.PageBreakBlock
import com.example.fucknotes.document.PageSetup
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument

internal fun lectureNotes() = RichDocument(
    blocks = buildList {
        add(styled("Title", "[Lecture title]"))
        add(styled("Subtitle", "[Course]  ·  [Lecturer]  ·  [Date]"))
        add(runs("The question of today: " to Bold, "[What this lecture answers, in one line]" to CharFormat.Plain,
            format = ParagraphFormat("Callout")))
        add(heading(1, "Notes"))
        add(table(listOf(1f, 2.6f), listOf(
            listOf("Cue", "Notes"),
            listOf("[Key term]", "[What it means, in your own words]"),
            listOf("[Question]", ""),
            listOf("", ""),
            listOf("", ""),
        )))
        add(gap())
        add(heading(1, "Examples"))
        addAll(list(ListKind.NUMBER, "[Worked example]", ""))
        add(heading(1, "To follow up"))
        addAll(list(ListKind.CHECK, "[Reading before next time]", "[Question to ask]"))
        add(heading(1, "Summary"))
        add(text("[Three sentences you could revise from]"))
    },
    footer = listOf(pageNumber()),
)

internal fun report(): RichDocument {
    val setup = PageSetup(differentFirstPage = true)
    // Coursework is usually asked for in one and a half line spacing; one change to Normal gives it everywhere.
    val normal = BuiltInStyles.normal.let { it.copy(paragraph = it.paragraph.copy(lineSpacing = 1.5f)) }
    val cover = ParagraphFormat(align = Align.CENTER)
    return RichDocument(
        setup = setup,
        styles = mapOf(normal.name to normal),
        header = listOf(runs(CharFormat.OBJECT.toString() to Quiet.copy(size = 9f, field = Field.TITLE),
            format = ParagraphFormat(align = Align.END, spaceAfter = 0f))),
        footer = listOf(pageNumber()),
        blocks = buildList {
            add(text("[School or university]", cover.copy(spaceBefore = 120f, spaceAfter = 60f)))
            add(text("[Title of the assignment]", ParagraphFormat("Title", align = Align.CENTER)))
            add(text("[Course name and code]", ParagraphFormat("Subtitle", align = Align.CENTER, spaceAfter = 90f)))
            add(table(listOf(1f, 2f), listOf(
                listOf("Name", "[Your name]"),
                listOf("Student number", "[Number]"),
                listOf("Teacher", "[Name]"),
                listOf("Handed in", "[Date]"),
            ), setup, labels = true).copy(align = Align.CENTER))
            add(PageBreakBlock())
            add(ContentsBlock())
            add(PageBreakBlock())
            add(heading(1, "Introduction"))
            add(text("[What the question is, why it matters, and how this report answers it.]"))
            add(heading(1, "Background"))
            add(text("[What is already known. Name your sources.]"))
            add(heading(1, "Method"))
            add(text("[What you did, so that someone else could do it again.]"))
            add(heading(1, "Results"))
            add(text("[What you found. Put figures and tables next to the text that uses them.]"))
            add(heading(2, "[First finding]"))
            add(text(""))
            add(heading(1, "Discussion"))
            add(text("[What the results mean, and what they do not show.]"))
            add(heading(1, "Conclusion"))
            add(text("[The answer to the question from the introduction.]"))
            add(heading(1, "References"))
            addAll(list(ListKind.NUMBER, "[Author, title, year, where to find it]"))
        },
    )
}
