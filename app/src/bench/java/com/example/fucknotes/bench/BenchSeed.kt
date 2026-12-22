package com.example.fucknotes.bench

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.util.Base64
import androidx.ink.brush.InputToolType
import androidx.ink.storage.encode
import androidx.ink.strokes.MutableStrokeInputBatch
import com.example.fucknotes.data.db.AppDatabase
import com.example.fucknotes.data.db.AttachmentEntity
import com.example.fucknotes.data.db.FolderEntity
import com.example.fucknotes.data.db.NoteEntity
import com.example.fucknotes.data.db.NoteTagCrossRef
import com.example.fucknotes.data.db.TagEntity
import com.example.fucknotes.data.db.writeTransaction
import com.example.fucknotes.data.ink.PageSpec
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.DocumentCodec
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.Span
import com.example.fucknotes.document.plainText
import com.example.fucknotes.data.model.AttachmentType
import com.example.fucknotes.data.model.ChecklistItem
import com.example.fucknotes.data.model.NoteType
import com.example.fucknotes.data.model.PageAppearance
import com.example.fucknotes.data.model.PaperStyle
import com.example.fucknotes.media.MediaStore
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * A shelf like a heavy user's, made up from a fixed seed so every run and every build meets
 * exactly the same notes. The notes a script opens come first on the shelf and are named "Bench …".
 */
class BenchSeed(private val context: Context) {
    private val random = Random(20261222)
    private val db = AppDatabase.get(context)
    private val spec = PageSpec.Default
    private val start = 1_760_000_000_000L

    suspend fun run(count: Int) {
        val done = File(context.getExternalFilesDir(null), "seeded.txt")
        if (db.noteDao().allNotes().isNotEmpty()) return done.writeText("already seeded")
        val result = runCatching {
            special()
            crowd(count)
        }
        done.writeText(result.exceptionOrNull()?.stackTraceToString() ?: "seeded")
    }

    private suspend fun special() {
        var position = 0L
        suspend fun add(note: NoteEntity) = db.noteDao().insert(
            note.copy(position = position++, createdAt = start, updatedAt = start, appearance = PageAppearance.LIGHT),
        )
        for ((name, strokes) in listOf("small" to 40, "1k" to 1_000, "5k" to 5_000, "10k" to 10_000, "25k" to 25_000)) {
            val pages = (strokes + PER_PAGE - 1) / PER_PAGE
            val id = add(notebook("Bench $name", ink(strokes, pages), pages))
            // A picture under the ink of every fifth page, the way a slide or a photo sits there.
            for (page in 0 until pages step 5) if (strokes > 40) db.attachmentDao().insert(picture(id, page))
        }
        add(NoteEntity(title = "Bench text", type = NoteType.TEXT, body = prose(100_000)))
        add(NoteEntity(title = "Bench list", type = NoteType.CHECKLIST, checklistJson = checklist(1_000)))
        add(NoteEntity(title = "Bench short text", type = NoteType.TEXT, body = prose(600)))
        val document = document(2_000)
        add(NoteEntity(title = "Bench document", type = NoteType.DOCUMENT, body = document.plainText(), documentJson = DocumentCodec.encode(document)))
    }

    private suspend fun crowd(count: Int) {
        val folders = List(40) { i ->
            db.folderDao().insert(FolderEntity(name = "Folder ${i + 1}", parentId = null, createdAt = start))
        }
        val tags = List(12) { i -> db.tagDao().insert(TagEntity(name = "tag${i + 1}")) }
        // Forty different drawings shared by a thousand notebooks: each still has its own row and cover.
        val drawings = List(40) { ink(random.nextInt(20, 400), 2) }
        for (batch in (0 until count).chunked(100)) db.writeTransaction {
            for (i in batch) {
                val base = NoteEntity(
                    title = words(3), folderId = folders.random(random).takeIf { random.nextInt(4) > 0 },
                    position = 1_000L + i, createdAt = start - i * 3_600_000L, updatedAt = start - i * 3_600_000L,
                    appearance = PageAppearance.LIGHT, paperStyle = PaperStyle.entries.random(random),
                )
                val id = db.noteDao().insert(when (random.nextInt(20)) {
                    in 0..8 -> base.copy(type = NoteType.TEXT, body = prose(random.nextInt(200, 4_000)))
                    in 9..11 -> base.copy(type = NoteType.CHECKLIST, checklistJson = checklist(random.nextInt(4, 40)))
                    else -> notebook(base.title, drawings.random(random), 2).copy(
                        folderId = base.folderId, position = base.position,
                        createdAt = base.createdAt, updatedAt = base.updatedAt, appearance = base.appearance,
                    )
                })
                if (random.nextInt(3) == 0) db.tagDao().link(NoteTagCrossRef(id, tags.random(random)))
            }
        }
    }

    // ---- content -------------------------------------------------------------

    private val vocabulary = List(1_500) { buildString { repeat(random.nextInt(2, 10)) { append('a' + random.nextInt(26)) } } }

    private fun words(n: Int) = List(n) { vocabulary.random(random) }.joinToString(" ").replaceFirstChar(Char::uppercase)

    private fun prose(length: Int) = buildString {
        while (this.length < length) {
            append(words(random.nextInt(5, 16))).append(". ")
            if (random.nextInt(6) == 0) append("\n\n")
        }
    }

    private fun checklist(n: Int) = Json { encodeDefaults = true }
        .encodeToString(List(n) { ChecklistItem("item$it", words(random.nextInt(2, 7)), random.nextInt(3) == 0) })

    /** Headings, bold words and a list between plain paragraphs, some eighty printed pages. */
    private fun document(paragraphs: Int) = RichDocument(blocks = List(paragraphs) { i ->
        if (i % 20 == 0) Paragraph("p$i", words(4), format = ParagraphFormat(style = "Heading 1"))
        else words(random.nextInt(8, 60)).let { text ->
            Paragraph("p$i", text, spans = if (i % 3 == 0) listOf(Span(0, 6, CharFormat(bold = true))) else emptyList())
        }
    })

    private fun notebook(title: String, drawing: String, pages: Int) = NoteEntity(
        title = title, type = NoteType.NOTEBOOK, pageCount = pages, pagesExplicitlyCreated = true,
        paperStyle = PaperStyle.DOTTED, pageFormat = spec.encode(), drawingJson = drawing,
    )

    /** Rows of looping, joined-up shapes with a pen's sample rate and pressure, in the stored form. */
    private fun ink(strokes: Int, pages: Int): String {
        val json = StringBuilder("""{"strokes":[""")
        val perPage = (strokes + pages - 1) / pages
        for (i in 0 until strokes) {
            val slot = i % perPage
            val left = 34f + (slot % COLUMNS) * (spec.widthDp - 60f) / COLUMNS + random.nextFloat() * 5f
            val top = i / perPage * spec.heightDp + 46f + (slot / COLUMNS) * (spec.heightDp - 90f) / ((PER_PAGE + COLUMNS - 1) / COLUMNS)
            val highlighter = random.nextInt(60) == 0
            val batch = MutableStrokeInputBatch()
            val points = if (highlighter) 24 else random.nextInt(18, 70)
            val turns = 1.5f + random.nextFloat() * 2.5f
            val tall = 5f + random.nextFloat() * 6f
            for (p in 0 until points) {
                val along = p / (points - 1f)
                val angle = along * turns * 2 * PI.toFloat()
                batch.add(
                    type = InputToolType.STYLUS,
                    x = left + along * 26f + if (highlighter) 0f else 3f * sin(angle),
                    y = top + if (highlighter) 0f else tall * (1 - cos(angle)) / 2,
                    elapsedTimeMillis = p * 4L,
                    pressure = 0.25f + 0.5f * sin(along * PI.toFloat()),
                )
            }
            val bytes = ByteArrayOutputStream().also { batch.toImmutable().encode(it) }.toByteArray()
            if (i > 0) json.append(',')
            json.append("""{"inputs":"""").append(Base64.encodeToString(bytes, Base64.NO_WRAP)).append("\",")
            if (highlighter) json.append(""""tool":"HIGHLIGHTER","colorArgb":1090510659,"size":18.0,"epsilon":0.036363635}""")
            else json.append(""""tool":"PEN","colorArgb":${INKS[i / 40 % INKS.size]},"size":2.5,"epsilon":0.036363635}""")
        }
        return json.append("]}").toString()
    }

    private fun picture(noteId: Long, page: Int): AttachmentEntity {
        val bitmap = Bitmap.createBitmap(1_600, 1_100, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint()
        paint.shader = LinearGradient(0f, 0f, 1_600f, 1_100f, Color.rgb(200, 220, 240), Color.rgb(250, 235, 215), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, 1_600f, 1_100f, paint)
        paint.shader = null
        repeat(400) {
            paint.color = Color.rgb(random.nextInt(256), random.nextInt(256), random.nextInt(256))
            canvas.drawCircle(random.nextFloat() * 1_600, random.nextFloat() * 1_100, 8f + random.nextFloat() * 60, paint)
        }
        val file = MediaStore.newFile(context, "jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bitmap.recycle()
        return AttachmentEntity(
            noteId = noteId, path = file.absolutePath, type = AttachmentType.IMAGE, createdAt = start,
            pageIndex = page, pageX = 60f, pageY = 300f, pageWidth = spec.widthDp - 120f, pageHeight = (spec.widthDp - 120f) * 1_100 / 1_600,
        )
    }

    private companion object {
        const val PER_PAGE = 250
        const val COLUMNS = 14
        val INKS = listOf(0xFF171B23.toInt(), 0xFF2386DC.toInt(), 0xFFE84158.toInt(), 0xFF171B23.toInt())
    }
}
