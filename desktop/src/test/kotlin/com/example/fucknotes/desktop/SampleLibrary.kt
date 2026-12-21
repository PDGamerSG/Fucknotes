package com.example.fucknotes.desktop

import com.example.fucknotes.document.Align
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.Span
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.TableCell
import com.example.fucknotes.document.TableRow
import com.example.fucknotes.document.ListItem
import com.example.fucknotes.document.ListKind
import com.example.fucknotes.desktop.edit.with
import com.example.fucknotes.sync.FolderDoc
import com.example.fucknotes.sync.MediaRef
import com.example.fucknotes.sync.NoteDoc
import java.awt.Color
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.math.sin

private const val DAY = 86_400_000L

/** A small library with one note of every kind, as a person might keep it. */
internal suspend fun fillSampleLibrary(store: FileLocalStore, now: Long) {
    val picture = MediaRef(store.addMedia(coastPicture()), "png", "IMAGE")
    val folders = listOf(FolderDoc("field", "Fieldwork"), FolderDoc("coast", "Coast surveys", "field"), FolderDoc("studio", "Studio"), FolderDoc("home", "Home"))
    val styles = listOf("DOTTED", "LINED", "GRID", "PLAIN")
    val colors = listOf(0xffF1F5FA, 0xffFBF3DE, 0xffEDF3EC, 0xffFFFFFF)
    val notebooks = listOf("Tide study", "Estuary measurements", "West cove survey", "Shoreline bearings").mapIndexed { i, title ->
        NoteDoc("notebook$i", title = title, type = "NOTEBOOK", drawingJson = desktopJson.encodeToString(StoredInk(strokes = tideStudy(0) + tideStudy(842))),
            folderUid = "coast", paperStyle = styles[i], colorArgb = colors[i].toInt(), lineColorArgb = 0xffA9C8F0.toInt(),
            pageCount = 2, pagesExplicitlyCreated = true, appearance = if (i == 3) "DARK" else "LIGHT", tags = if (i < 2) listOf("tides") else emptyList(),
            pinned = i == 0, position = i.toLong(), createdAt = now - (20 - i) * DAY, updatedAt = now - i * 5 * 3_600_000L)
    }
    val others = listOf(
        NoteDoc("report", "Harbour survey report", type = "DOCUMENT", folderUid = "field", tags = listOf("report"), position = 0, createdAt = now - 9 * DAY, updatedAt = now - 40 * 60_000L)
            .with(sampleReport(), dropPictures = true),
        NoteDoc("typed", "Fieldwork brief", body = "Meet at the east jetty before the morning tide. The harbour gate opens at 06:30.\n\nStart at the painted tide gauge. Record the water level and photograph the same reach from both banks, keeping the tide line in the frame. Repeat each reading after ten minutes.\n\nIf the surf reaches the second marker, move to the observation deck and finish the survey from there.",
            media = listOf(picture), folderUid = "field", tags = listOf("tides"), position = 5, createdAt = now - 12 * DAY, updatedAt = now - 2 * DAY),
        NoteDoc("checklist", "Survey kit", type = "CHECKLIST", checklistJson = """[{"text":"Charge the camera and GPS","checked":true},{"text":"Print the harbour chart","checked":true},
            {"text":"Pack the tape, tide gauge and pencils"},{"text":"Check the boat departure time"},{"text":"Bring a dry bag for the field notebooks"}]""",
            folderUid = "field", position = 6, createdAt = now - 11 * DAY, updatedAt = now - 3 * DAY),
        NoteDoc("bread", "Rye bread", body = "500 g rye flour, 400 ml water, 10 g salt, 100 g starter.\nRest twelve hours. Bake at 230 degrees for fifteen minutes, then at 200 for forty.", folderUid = "home", colorArgb = 0xFFFFF1B8.toInt(), position = 7, createdAt = now - 60 * DAY, updatedAt = now - 40 * DAY),
        NoteDoc("canvas", "Studio plan", type = "DRAWING", drawingJson = desktopJson.encodeToString(StoredInk(strokes = tideStudy(0))), folderUid = "studio", paperStyle = "GRID", colorArgb = 0xffFFFFFF.toInt(), lineColorArgb = 0xffA9C8F0.toInt(), position = 8, createdAt = now - 30 * DAY, updatedAt = now - 8 * DAY),
        NoteDoc("locked", "Private journal", locked = true, body = "Hidden screenshot fixture", folderUid = "studio", position = 9, createdAt = now - 70 * DAY, updatedAt = now - 9 * DAY),
        NoteDoc("old", "Old ferry times", body = "07:10, 09:40, 15:25", deletedAt = now - DAY, position = 10, createdAt = now - 90 * DAY, updatedAt = now - 80 * DAY),
    )
    store.save(folders + notebooks + others, create = true)
}

internal fun sampleReport(): RichDocument {
    fun text(text: String, style: String = "Normal", format: ParagraphFormat = ParagraphFormat(style = style), spans: List<Span> = emptyList()) = Paragraph(text = text, format = format, spans = spans)
    val body = "The survey ran over three mornings in the week of the spring tide. High water came forty minutes later than the table says, and the gauge at the east jetty reads eleven centimetres low."
    fun row(vararg cells: String, bold: Boolean = false) = TableRow(cells.map { TableCell(blocks = listOf(text(it, spans = if (bold) listOf(Span(0, it.length, CharFormat(bold = true))) else emptyList()))) })
    return RichDocument(blocks = listOf(
        text("Harbour survey report", "Title"),
        text("West shore, spring tide", "Subtitle"),
        text("What we found", "Heading 1"),
        text(body, spans = listOf(Span(56, 67, CharFormat(bold = true)), Span(body.indexOf("eleven"), body.indexOf(" low"), CharFormat(highlight = 0xFFFFF1B8.toInt())))),
        text("Readings", "Heading 2"),
        TableBlock(columns = listOf(150f, 150f, 150f), rows = listOf(row("Station", "High water", "Level", bold = true), row("East jetty", "09:12", "4.31 m"), row("West cove", "09:20", "4.44 m"), row("Lock gate", "09:31", "4.40 m"))),
        text("Next steps", "Heading 2"),
        text("Move the painted gauge by eleven centimetres.", format = ParagraphFormat(list = ListItem(ListKind.NUMBER))),
        text("Repeat the readings at the next neap tide.", format = ParagraphFormat(list = ListItem(ListKind.NUMBER))),
        text("Send the corrected table to the harbour office.", format = ParagraphFormat(list = ListItem(ListKind.NUMBER))),
        text("Measured with a steel tape and a clock set by radio.", format = ParagraphFormat(align = Align.CENTER)),
    ))
}

/** A painted sea, so that the samples have a picture without shipping one. */
internal fun coastPicture(width: Int = 960, height: Int = 600): ByteArray {
    val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
    image.createGraphics().run {
        setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        paint = GradientPaint(0f, 0f, Color(0xF7D9B8), 0f, height * 0.6f, Color(0xB9D7E8)); fillRect(0, 0, width, height)
        color = Color(0xFFF4DC); fillOval((width * 0.68).toInt(), (height * 0.2).toInt(), height / 7, height / 7)
        for (i in 0 until 6) {
            val y = height * (0.55 + i * 0.075)
            color = Color.getHSBColor(0.55f, 0.35f + i * 0.08f, 0.75f - i * 0.08f)
            fill(Path2D.Double().apply {
                moveTo(0.0, height.toDouble()); lineTo(0.0, y)
                for (x in 0..width step 8) lineTo(x.toDouble(), y + 9 * sin(x / 70.0 + i * 1.9))
                lineTo(width.toDouble(), height.toDouble()); closePath()
            })
        }
        dispose()
    }
    return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
}
