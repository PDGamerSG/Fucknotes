package com.example.fucknotes.desktop.document

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.ImageBlock
import com.example.fucknotes.document.PageSetup
import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.edit.DocPosition
import com.example.fucknotes.document.edit.DocSelection
import com.example.fucknotes.document.edit.selectBlock
import com.example.fucknotes.document.ui.DocumentCommand
import com.example.fucknotes.document.ui.DocumentPages
import com.example.fucknotes.document.ui.SelectionInfo
import com.example.fucknotes.document.ui.layOutPages
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

/** Renders the pages of the rich sample and the editor in use to PNG files, by day and by night, to be looked at. */
fun main(args: Array<String>): Unit = runBlocking {
    val output = Files.createDirectories(Path.of(args[0]))
    // Starts the graphics library before anything is drawn.
    ImageComposeScene(1, 1).close()
    val pages = layOutPages(richSample(), TestHost(), createFontFamilyResolver())
    for (night in listOf(false, true)) for (index in 0 until pages.count) save(output.resolve("page-${index + 1}${if (night) "-night" else ""}.png"), pages, index, night)
    val equations = layOutPages(equationSheet(), TestHost(), createFontFamilyResolver())
    save(output.resolve("equations.png"), equations, 0, night = false)
    val code = layOutPages(codeSample(), TestHost(), createFontFamilyResolver())
    for (night in listOf(false, true)) for (index in 0 until code.count) save(output.resolve("code-${index + 1}${if (night) "-night" else ""}.png"), code, index, night)
    codeShots(output)
    editorShots(output)
}

/** One formula for every construct, to see that each takes its shape. */
private fun equationSheet() = RichDocument(blocks = listOf(
    "\\hat a \\tilde b \\bar c \\vec d \\dot e \\ddot f \\dddot g \\check h \\breve i \\acute j \\grave k \\mathring l \\overline{mn} \\underline{op}",
    "\\overbrace{a+b+c}^{n} + \\underbrace{x+y+z}_{m}", "\\binom{n}{k} \\quad \\genfrac{[}{]}{0pt}{}{a}{b} \\quad {a+1 \\over b-1} \\quad \\sqrt[3]{\\frac{x}{y}}",
    "\\overset{!}{=} \\quad \\underset{x \\to 0}{L} \\quad \\stackrel{def}{=} \\quad \\lim_{x \\to \\infty} f(x) \\quad \\int\\limits_a^b x\\,dx \\quad \\int_a^b x\\,dx",
    "\\mathbb{RNZQC} \\quad \\mathcal{ABL} \\quad \\mathfrak{ABg} \\quad \\mathbf{Ax} \\quad \\mathrm{kg} \\quad \\boldsymbol{\\alpha x} \\quad \\operatorname{rank} A \\quad \\text{where } n > 0",
    "\\begin{aligned} a + b &= c \\\\ x &= y + z \\end{aligned} \\quad f(x) = \\begin{cases} 1 & x > 0 \\\\ 0 & \\text{else} \\end{cases} \\quad \\begin{bmatrix} 1 & 2 \\\\ 3 & 4 \\end{bmatrix}",
    "\\bigcup_{i \\in I} A_i \\subseteq B \\setminus C \\quad \\left\\lfloor \\frac{n}{2} \\right\\rfloor \\quad \\left\\| v \\right\\| \\quad A \\Rightarrow B \\iff \\neg C \\quad f''(x)",
).map { rich("\uFFFC" to CharFormat(equation = it, size = 15f)) })

/** Writing code: the tools on a block, their menu, and a phone. */
private fun codeShots(output: Path) {
    fun Desk.shot(name: String) = save(output.resolve("desk-code-$name.png"), page.captureToImage())
    val sample = codeSample()
    val line = sample.blocks.first { it is Paragraph && it.text.startsWith("cliproxyapi") }.id
    for (night in listOf(false, true)) desk(sample, 1100, 850, night = night) {
        editing.select(DocSelection(DocPosition(line, 5))); rest(); shot(if (night) "night" else "day")
        ui.onNodeWithText("Bash", substring = true).performClick(); rest()
        save(output.resolve("desk-code-menu${if (night) "-night" else ""}.png"), ui.onAllNodes(isRoot())[1].captureToImage())
    }
    desk(sample, 412, 850) {
        val word = at(line, 9)
        page.performTouchInput { down(word); up() }
        rest(); shot("phone")
    }
}

/** The desk as a user has it in front of them, in several states. */
private fun editorShots(output: Path) {
    fun Desk.shot(name: String) = save(output.resolve("desk-$name.png"), page.captureToImage())
    val sample = richSample()
    fun paragraph(start: String) = sample.blocks.first { it is Paragraph && it.text.startsWith(start) }.id
    desk(sample, 1100, 850) {
        shot("open")
        editing.select(DocSelection(DocPosition(paragraph("Every"), 20), DocPosition(paragraph("Before you"), 6)))
        rest(); shot("selection")
        val at = at(paragraph("Every"), 40)
        page.performMouseInput { rightClick(at) }
        rest()
        save(output.resolve("desk-menu.png"), ui.onAllNodes(isRoot())[1].captureToImage())
        ui.onNodeWithText("Copy").performClick()
        editing.goTo(paragraph("From the west"))
        val picture = sample.blocks.first { it is ImageBlock }
        editing.select(editing.state.selectBlock(picture)); rest(); shot("picture")
        val table = sample.blocks.first { it is TableBlock } as TableBlock
        editing.select(DocSelection(DocPosition(table.rows[1].cells[1].blocks[0].id, 0), DocPosition(table.rows[2].cells[1].blocks[0].id, 1))); rest(); shot("cells")
        editing.perform(DocumentCommand.Find("reading")); rest(); shot("find")
        editing.perform(DocumentCommand.EditArea(SelectionInfo.Area.HEADER)); rest(); shot("header")
    }
    desk(sample, 1100, 850, night = true) { editing.select(DocSelection(DocPosition(paragraph("Every"), 20), DocPosition(paragraph("The harbour"), 60))); rest(); shot("night") }
    desk(sample, 412, 850) {
        shot("phone")
        val word = at(paragraph("Every"), 9)
        page.performTouchInput { down(word); advanceEventTime(700); move(); up() }
        rest(); shot("phone-selection")
        page.performTouchInput { down(word) ; up() }; rest(); editing.setZoom(0.25f); rest(); shot("phone-small")
    }
}

internal fun save(file: Path, pages: DocumentPages, index: Int, night: Boolean, scale: Float = 1.6f) {
    save(file, draw(pages, index, night, scale))
}

private fun save(file: Path, bitmap: ImageBitmap) {
    Image.makeFromBitmap(bitmap.asSkiaBitmap()).use { image -> Files.write(file, checkNotNull(image.encodeToData(EncodedImageFormat.PNG)).bytes) }
}

internal fun draw(pages: DocumentPages, index: Int, night: Boolean, scale: Float): ImageBitmap {
    val width = (PageSetup.A4_WIDTH * scale).toInt()
    val height = (PageSetup.A4_HEIGHT * scale).toInt()
    val bitmap = ImageBitmap(width, height)
    androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(Density(1f), androidx.compose.ui.unit.LayoutDirection.Ltr, Canvas(bitmap), Size(width.toFloat(), height.toFloat())) {
        withTransform({ scale(scale, scale, Offset.Zero) }) { with(pages) { drawPage(index, night) } }
    }
    return bitmap
}
