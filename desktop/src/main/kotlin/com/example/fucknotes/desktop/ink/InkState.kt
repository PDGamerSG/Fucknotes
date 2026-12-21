package com.example.fucknotes.desktop.ink

import androidx.compose.ui.geometry.Rect
import com.example.fucknotes.desktop.union
import com.example.fucknotes.sync.MediaRef
import com.example.fucknotes.sync.NoteDoc
import java.util.Collections
import java.util.IdentityHashMap

/** Everything about a page that is not ink or pictures, by the note's own field names. */
internal data class PaperSettings(
    val paperStyle: String,
    val colorArgb: Int,
    val lineColorArgb: Int,
    val lineSpacingDp: Int,
    val pageFormat: String,
    val pageCount: Int,
    val pagesExplicitlyCreated: Boolean,
    val appearance: String,
) {
    companion object {
        fun of(doc: NoteDoc) = PaperSettings(doc.paperStyle, doc.colorArgb, doc.lineColorArgb, doc.lineSpacingDp,
            doc.pageFormat, doc.pageCount, doc.pagesExplicitlyCreated, doc.appearance)
    }

    fun on(doc: NoteDoc): NoteDoc = doc.copy(paperStyle = paperStyle, colorArgb = colorArgb, lineColorArgb = lineColorArgb,
        lineSpacingDp = lineSpacingDp, pageFormat = pageFormat, pageCount = pageCount,
        pagesExplicitlyCreated = pagesExplicitlyCreated, appearance = appearance)

    /** What two editors made of [base], field by field: this one's change where it made one, else theirs. */
    fun mergedWith(theirs: PaperSettings, base: PaperSettings): PaperSettings {
        fun <T> pick(of: PaperSettings.() -> T): T = if (of() != base.of()) of() else theirs.of()
        return PaperSettings(pick { paperStyle }, pick { colorArgb }, pick { lineColorArgb }, pick { lineSpacingDp },
            pick { pageFormat }, pick { pageCount }, pick { pagesExplicitlyCreated }, pick { appearance })
    }
}

/**
 * The open note at one moment. It never changes: every edit makes the next one, and undo is going
 * back to an earlier one. Two states share all the strokes they have in common.
 */
internal data class InkState(
    val notebook: Boolean,
    val strokes: List<InkStroke>,
    /** Pictures on pages and loose attachments alike, in the order they lie on each other. */
    val media: List<MediaRef>,
    val paper: PaperSettings,
) {
    val spec: PageSpec = PageSpec.decode(paper.pageFormat)
    val pageCount: Int get() = paper.pageCount.coerceIn(1, MAX_PAGES)
    val sheet: Sheet = Sheet(spec, notebook, pageCount)
    val pictures: List<MediaRef> = media.filter { it.isPicture }

    /** What there is to scroll over: the pages, or on a canvas the first screenful and everything written. */
    val bounds: Rect by lazy {
        if (notebook) Rect(0f, 0f, spec.width, pageCount * spec.height)
        else {
            var box = Rect(0f, 0f, spec.width, spec.height)
            for (stroke in strokes) stroke.bounds?.let { box = box.union(it) }
            for (picture in pictures) box = box.union(PictureGeometry.rectOf(picture, sheet))
            box
        }
    }

    /** The page a stroke belongs to: the one its middle is on. */
    fun pageOf(stroke: InkStroke): Int = stroke.bounds?.let { sheet.pageAt(it.center.y) } ?: 0

    /** Null when the notebook cannot be changed this way. */
    fun edited(edit: PageEdit): InkState? {
        if (!notebook) return null
        val count = edit.newCount(pageCount) ?: return null
        val height = spec.height
        val written = ArrayList<InkStroke>(strokes.size)
        for (stroke in strokes) {
            val box = stroke.bounds
            if (box == null) { written.add(stroke); continue }
            val from = spec.indexAt(box.center.y)
            val to = edit.destination(from) ?: continue
            written.add(if (to == from) stroke else stroke.moved(0f, (to - from) * height))
        }
        val moved = media.mapNotNull { ref ->
            if (!ref.isPicture) return@mapNotNull ref
            val to = edit.destination(ref.pageIndex!!) ?: return@mapNotNull null
            if (to == ref.pageIndex) ref else ref.copy(pageIndex = to)
        }
        return copy(strokes = written, media = moved, paper = paper.copy(pageCount = count, pagesExplicitlyCreated = true))
    }

    /** A copy of page [index] right after it. */
    fun withPageDoubled(index: Int, now: Long): InkState? {
        val wider = edited(PageEdit.Insert(index + 1)) ?: return null
        val ink = wider.strokes.filter { it.bounds != null && wider.pageOf(it) == index }.map { it.moved(0f, spec.height) }
        val copies = wider.pictures.filter { it.pageIndex == index }
            .mapIndexed { i, ref -> ref.copy(pageIndex = index + 1, createdAt = now + i) }
        return wider.copy(strokes = wider.strokes + ink, media = wider.media + copies)
    }

    companion object {
        /** Reads the ink on all cores: decoding is most of the time a large notebook takes to open. */
        fun of(doc: NoteDoc, drawing: DrawingText, known: Map<String, InkStroke> = emptyMap()): InkState {
            val texts = drawing.strokes
            val read = arrayOfNulls<InkStroke>(texts.size)
            java.util.stream.IntStream.range(0, texts.size).parallel().forEach { read[it] = known[texts[it]] ?: InkStroke.stored(texts[it]) }
            return InkState(doc.type == "NOTEBOOK", read.asList().map { it!! }, inOrder(doc.media), PaperSettings.of(doc))
        }

        /** Pictures lie on each other in the order they were added, as on the tablet. */
        fun inOrder(media: List<MediaRef>): List<MediaRef> =
            if (media.zipWithNext().all { (a, b) -> a.createdAt <= b.createdAt }) media else media.sortedBy { it.createdAt }
    }
}

internal val MediaRef.isPicture: Boolean
    get() = type == "IMAGE" && pageIndex != null && pageIndex!! >= 0 && width > 0f && height > 0f &&
        x.isFinite() && y.isFinite() && width.isFinite() && height.isFinite()

internal fun identitySet(strokes: Collection<InkStroke>): Set<InkStroke> =
    Collections.newSetFromMap(IdentityHashMap<InkStroke, Boolean>(strokes.size * 2)).apply { addAll(strokes) }
