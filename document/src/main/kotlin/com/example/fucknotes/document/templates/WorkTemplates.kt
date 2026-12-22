package com.example.fucknotes.document.templates

import com.example.fucknotes.document.Align
import com.example.fucknotes.document.BuiltInStyles
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.document.PageSetup
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphBorder
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument

internal fun meetingNotes() = RichDocument(
    blocks = buildList {
        add(styled("Title", "[Meeting]"))
        add(table(listOf(1f, 4f), listOf(
            listOf("When", "[Date and time]"),
            listOf("Where", "[Room or link]"),
            listOf("Present", "[Names]"),
            listOf("Away", "[Names]"),
        ), labels = true))
        add(gap())
        add(heading(1, "Agenda"))
        addAll(list(ListKind.NUMBER, "[First point]", "[Second point]", "[Any other business]"))
        add(heading(1, "Discussion"))
        add(text("[What was said that someone who was not there needs to know]"))
        add(heading(1, "Decisions"))
        addAll(list(ListKind.BULLET, "[What was decided]"))
        add(heading(1, "To do"))
        add(table(listOf(3f, 1.4f, 1.2f), listOf(
            listOf("What", "Who", "By when"),
            listOf("[Task]", "[Name]", "[Date]"),
            listOf("", "", ""),
            listOf("", "", ""),
        )))
        add(gap())
        add(runs("Next meeting: " to Bold, "[Date and time]" to CharFormat.Plain))
    },
    footer = listOf(pageNumber()),
)

internal fun resume(): RichDocument {
    val setup = PageSetup(marginTop = 50f, marginBottom = 50f, marginLeft = 58f, marginRight = 58f)
    val normal = BuiltInStyles.normal.let {
        it.copy(char = it.char.copy(size = 10.5f), paragraph = it.paragraph.copy(spaceAfter = 4f, lineSpacing = 1.1f))
    }
    val section = BuiltInStyles.byName.getValue("Heading 1").let {
        it.copy(char = it.char.copy(size = 13f, bold = true),
            paragraph = it.paragraph.copy(spaceBefore = 14f, spaceAfter = 6f, border = ParagraphBorder(0xFF0F4761.toInt(), 0.75f, bottom = true)))
    }
    // The dates go under the place, not at a tab stop: the format has none, and this reads the same everywhere.
    fun entry(role: String, place: String, dates: String): List<Paragraph> = listOf(
        runs(role to Bold, "  ·  $place" to CharFormat.Plain, format = ParagraphFormat(spaceBefore = 4f, spaceAfter = 0f, keepWithNext = true)),
        runs(dates to Quiet, format = ParagraphFormat(spaceAfter = 3f, keepWithNext = true)),
    )
    return RichDocument(
        setup = setup,
        styles = mapOf(normal.name to normal, section.name to section),
        blocks = buildList {
            add(text("[Your name]", ParagraphFormat("Title", align = Align.CENTER, spaceAfter = 2f)))
            add(runs("[City]  ·  [Phone]  ·  [Email]  ·  [Website]" to Quiet, format = ParagraphFormat(align = Align.CENTER, spaceAfter = 8f)))
            add(text("[Two lines on who you are, what you are good at and what you are looking for.]"))
            add(heading(1, "Experience"))
            addAll(entry("[Job title]", "[Company, city]", "[Start] – [End]"))
            addAll(list(ListKind.BULLET, "[What you did and what came of it, with a number if you have one]", "[A second result]"))
            addAll(entry("[Earlier job]", "[Company, city]", "[Start] – [End]"))
            addAll(list(ListKind.BULLET, "[What you did and what came of it]"))
            add(heading(1, "Education"))
            addAll(entry("[Degree or course]", "[School]", "[Start] – [End]"))
            add(heading(1, "Skills"))
            add(runs("Languages: " to Bold, "[English, …]" to CharFormat.Plain))
            add(runs("Tools: " to Bold, "[What you work with]" to CharFormat.Plain))
            add(heading(1, "Projects"))
            addAll(list(ListKind.BULLET, "[Name, what it does, where to see it]"))
        },
    )
}

internal fun letter(): RichDocument {
    val address = ParagraphFormat("No Spacing")
    return RichDocument(
        blocks = buildList {
            val sender = address.copy(align = Align.END)
            add(runs("[Your name]" to Bold, format = sender))
            add(text("[Street and number]", sender))
            add(text("[Postcode and city]", sender))
            add(text("[Phone or email]", sender.copy(spaceAfter = 28f)))
            add(text("[Name of the person]", address))
            add(text("[Company]", address))
            add(text("[Street and number]", address))
            add(text("[Postcode and city]", address.copy(spaceAfter = 28f)))
            add(text("[Date]", ParagraphFormat(spaceAfter = 18f)))
            add(runs("[What the letter is about]" to Bold, format = ParagraphFormat(spaceAfter = 14f)))
            add(text("Dear [name],"))
            add(text("[Why you are writing, in the first sentence.]"))
            add(text("[The details they need.]"))
            add(text("[What you would like them to do, and by when.]"))
            add(text("Kind regards,", ParagraphFormat(spaceBefore = 8f, spaceAfter = 48f, keepWithNext = true)))
            add(text("[Your name]"))
        },
    )
}
