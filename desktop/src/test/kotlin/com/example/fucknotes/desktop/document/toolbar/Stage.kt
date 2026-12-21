package com.example.fucknotes.desktop.document.toolbar

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.fucknotes.desktop.DesktopTheme
import com.example.fucknotes.desktop.LocalColors
import com.example.fucknotes.document.Align
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.Underline
import com.example.fucknotes.document.baseChar
import com.example.fucknotes.document.resolved
import com.example.fucknotes.document.ui.EditorFrame
import com.example.fucknotes.document.ui.fonts.BundledFonts
import com.example.fucknotes.document.ui.toolbar.EditorUi
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File

/** Loads fonts the way the desktop app is told to, and remembers which files were opened. */
internal val openedFonts: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
internal val testFonts = BundledFonts({ path, weight, style ->
    Font("$path@${weight.weight}", {
        openedFonts += path
        checkNotNull(BundledFonts::class.java.getResourceAsStream("/$path")) { path }.use { it.readBytes() }
    }, weight, style, FontVariation.Settings(weight, style))
})

internal class Stage(val test: ComposeUiTest, val controller: FakeController, val host: FakeHost, val ui: EditorUi)

/** The editor around a drawn sheet, [width] by [height] dp, at twice the pixels so that pictures of it are sharp. */
@OptIn(ExperimentalTestApi::class)
internal fun stage(width: Int, height: Int = 800, dark: Boolean = false, touch: Boolean = false, readOnly: Boolean = false, mac: Boolean = true,
    act: Stage.() -> Unit) = runDesktopComposeUiTest(width * 2, height * 2) {
    val controller = FakeController(sampleDocument(), readOnly).apply { select(INTRO, 0, 12) }
    val host = FakeHost(mac, camera = touch)
    val ui = EditorUi(controller, host)
    setContent {
        CompositionLocalProvider(LocalDensity provides Density(2f)) {
            DesktopTheme(dark) { EditorFrame(ui, touch, Modifier.fillMaxSize()) { Sheet(controller) } }
        }
    }
    waitForIdle()
    controller.focusPage()
    waitForIdle()
    Stage(this, controller, host, ui).act()
}

@OptIn(ExperimentalTestApi::class)
internal fun Stage.shoot(name: String) {
    test.waitForIdle()
    val file = File("build/document-toolbar/$name.png").apply { parentFile.mkdirs() }
    Image.makeFromBitmap(test.onRoot().captureToImage().asSkiaBitmap()).use { image ->
        file.writeBytes(checkNotNull(image.encodeToData(EncodedImageFormat.PNG)).bytes)
    }
}

/** A stand-in for the page, so that the frame is judged around something like a document. */
@Composable
private fun Sheet(c: FakeController) {
    val colors = LocalColors.current
    val paper = if (colors.dark) Color(0xff211E2B) else Color.White
    val document = c.document
    Box(Modifier.fillMaxSize().focusRequester(c.page).focusable().background(colors.desk).clipToBounds(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.padding(top = 24.dp).requiredWidth((document.setup.width * c.zoom * 4 / 3).dp).height(1200.dp).wrapContentHeight(Alignment.Top, unbounded = true)
            .background(paper).padding((56 * c.zoom).dp).height(1000.dp)) {
            for (block in document.blocks) when (block) {
                is Paragraph -> {
                    val format = document.resolved(block)
                    val base = document.baseChar(block)
                    BasicText(AnnotatedString(block.text, block.spans.map { AnnotatedString.Range(style(it.format, c, colors.dark), it.start, it.end) }),
                        Modifier.fillMaxWidth().padding(top = (format.spaceBefore ?: 0f).dp, bottom = (format.spaceAfter ?: 0f).dp),
                        TextStyle(textAlign = when (format.align) { Align.CENTER -> TextAlign.Center; Align.END -> TextAlign.End; Align.JUSTIFY -> TextAlign.Justify; else -> TextAlign.Start })
                            .merge(style(base, c, colors.dark)))
                }
                is TableBlock -> Column(Modifier.padding(vertical = 8.dp)) {
                    for (row in block.rows) Row { for (cell in row.cells) Box(Modifier.width((150 * c.zoom).dp).border(0.5.dp, colors.muted).background(cell.shading?.let(::Color) ?: Color.Transparent).padding(5.dp)) {
                        BasicText(cell.blocks[0].text, style = TextStyle(colors.text, (11 * c.zoom).sp)) } }
                }
                is ImageBlock -> Box(Modifier.align(Alignment.CenterHorizontally).size((block.width * c.zoom).dp, (block.height * c.zoom).dp).background(Color(0xff8FB3C9)).border(2.dp, colors.accent))
                else -> Unit
            }
        }
    }
}

private fun style(char: CharFormat, c: FakeController, dark: Boolean) = SpanStyle(
    color = char.color?.let { if (dark) Color(0xffDAD6E6) else Color(it) } ?: Color.Unspecified,
    fontSize = char.size?.let { (it * c.zoom).sp } ?: androidx.compose.ui.unit.TextUnit.Unspecified,
    fontFamily = char.font?.let(testFonts::family),
    fontWeight = char.bold?.let { if (it) FontWeight.Bold else FontWeight.Normal },
    fontStyle = char.italic?.let { if (it) FontStyle.Italic else FontStyle.Normal },
    background = char.highlight?.let { Color(it).copy(alpha = if (dark) 0.35f else 1f) } ?: Color.Unspecified,
    textDecoration = char.underline?.let { if (it == Underline.NONE) TextDecoration.None else TextDecoration.Underline },
)
