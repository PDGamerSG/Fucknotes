package com.example.fucknotes.desktop.edit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import com.example.fucknotes.desktop.Glyph
import com.example.fucknotes.desktop.GlyphIcon
import com.example.fucknotes.desktop.LocalColors
import com.example.fucknotes.desktop.ReaderAssets
import com.example.fucknotes.desktop.ReaderZoom
import com.example.fucknotes.desktop.Type
import com.example.fucknotes.desktop.rules
import com.example.fucknotes.desktop.ui.IconButton
import com.example.fucknotes.desktop.ui.pressable
import com.example.fucknotes.desktop.ui.quietScrollbar
import com.example.fucknotes.sync.MediaRef
import com.example.fucknotes.sync.NoteDoc
import kotlin.math.exp

/** Written notes lie on a dark grey sheet at night, which is easier on the eyes; black is there for who asked for it. */
internal fun nightPaper(appearance: String) = if (appearance == "PITCH_BLACK") Color.Black else Color(0xff222229)

/** The colours a text note or a checklist is written in. */
internal class SheetColors(note: NoteDoc, night: Boolean) {
    val ink = if (night) Color(0xffE8E8EF) else Color(0xff1B1B1F)
    val paper = if (night) nightPaper(note.appearance) else Color(note.colorArgb.takeIf { it != 0 } ?: 0xffFFFFFF.toInt())
    val rule = if (night) Color(0xff4A5566) else Color(note.lineColorArgb.takeIf { it != 0 } ?: 0xffD5DBE4.toInt())
}

/**
 * The sheet typed notes lie on: paper, rules, whatever was drawn over the words on a tablet, and the
 * pictures and recordings attached below. A click on empty paper goes to [onEmptyClick].
 */
@Composable
internal fun Sheet(
    note: NoteDoc, night: Boolean, assets: ReaderAssets, zoom: ReaderZoom, actions: AttachmentActions?,
    onEmptyClick: () -> Unit = {}, content: @Composable ColumnScope.() -> Unit,
) {
    val c = LocalColors.current
    val colors = remember(note.colorArgb, note.lineColorArgb, night) { SheetColors(note, night) }
    val scroll = rememberScrollState()
    val annotation = if (note.drawingJson.isNotBlank()) assets.inkPage(note) else null
    var viewport by remember { mutableIntStateOf(0) }
    Box(Modifier.fillMaxSize().onSizeChanged { viewport = it.height }.pointerInput(zoom) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Scroll && (event.keyboardModifiers.isCtrlPressed || event.keyboardModifiers.isMetaPressed)) {
                    val change = event.changes.first()
                    zoom.change(exp(-change.scrollDelta.y * 0.12f))
                    change.consume()
                }
            }
        }
    }) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 24.dp, vertical = 22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val minimum = maxOf(viewport / androidx.compose.ui.platform.LocalDensity.current.density - 44f, (annotation?.annotationBottom ?: 0f) * zoom.value + 20f).coerceIn(420f, 40_000f)
            Box(Modifier.widthIn(max = 760.dp).fillMaxWidth().heightIn(min = minimum.dp)
                .shadow(2.dp, RoundedCornerShape(4.dp), ambientColor = c.shadow, spotColor = c.shadow).background(colors.paper, RoundedCornerShape(4.dp))
                .then(if (c.dark) Modifier.border(1.dp, c.line, RoundedCornerShape(4.dp)) else Modifier)
                .pointerInput(Unit) { detectTapGestures { onEmptyClick() } }) {
                @Composable fun drawn(paint: androidx.compose.ui.graphics.drawscope.DrawScope.(Rect, Float) -> Unit) = Canvas(Modifier.matchParentSize()) {
                    val factor = density * zoom.value
                    val top = ((scroll.value - 22.dp.toPx()) / factor).coerceAtLeast(0f)
                    val view = Rect(0f, top, size.width / factor, minOf(size.height / factor, top + viewport / factor))
                    clipRect { withTransform({ scale(factor, factor, Offset.Zero) }) { paint(view, factor) } }
                }
                drawn { view, factor -> rules(note, view, Offset.Zero, 0f, factor, colors.rule) }
                Column(Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 34.dp)) {
                    content()
                    Attachments(note.media, assets, colors.ink, actions)
                }
                if (annotation != null) drawn { view, _ -> with(annotation) { paintAnnotation(view, night) } }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(4.dp), style = quietScrollbar())
    }
}

/** Null where the note can only be read. */
internal interface AttachmentActions {
    fun remove(ref: MediaRef)
    fun play(ref: MediaRef)
}

@Composable
private fun Attachments(refs: List<MediaRef>, assets: ReaderAssets, ink: Color, actions: AttachmentActions?) {
    if (refs.isEmpty()) return
    val images = assets.images(refs.filter { it.type == "IMAGE" }.distinctBy { it.sha256 })
    Column(Modifier.padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        for ((index, ref) in refs.withIndex()) {
            val source = remember { MutableInteractionSource() }
            val hovered by source.collectIsHoveredAsState()
            Box(Modifier.hoverable(source)) {
                if (ref.type == "IMAGE") {
                    val photo = images[ref.sha256]
                    if (photo != null) Image(photo, "Picture ${index + 1}", Modifier.heightIn(max = 460.dp).clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Inside)
                    else Text("A picture that has not arrived on this computer yet", color = ink.copy(alpha = 0.6f), style = Type.small)
                } else if (ref.type == "AUDIO") Row(
                    Modifier.background(ink.copy(alpha = 0.06f), RoundedCornerShape(8.dp)).pressable(RoundedCornerShape(8.dp), enabled = actions != null) { actions?.play(ref) }
                        .padding(horizontal = 14.dp, vertical = 10.dp).padding(end = 26.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlyphIcon(Glyph.HEADPHONES, ink, size = 16.dp)
                    val seconds = ref.durationMs / 1000
                    Text("Recording" + if (seconds > 0) "  ${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}" else "", color = ink, style = Type.body)
                }
                if (hovered && actions != null) Box(Modifier.align(Alignment.TopEnd).padding(5.dp).background(LocalColors.current.chrome, RoundedCornerShape(7.dp))) {
                    IconButton(Glyph.TRASH, "Remove", size = 26.dp, icon = 14.dp) { actions.remove(ref) }
                }
            }
        }
    }
}
