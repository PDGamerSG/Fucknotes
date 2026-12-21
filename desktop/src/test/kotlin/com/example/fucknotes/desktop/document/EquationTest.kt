package com.example.fucknotes.desktop.document

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.text.font.createFontFamilyResolver
import com.example.fucknotes.desktop.document.toolbar.testFonts
import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.formats.Docx
import com.example.fucknotes.document.formats.latex.MathSymbols
import com.example.fucknotes.document.ui.engine.EquationParser
import com.example.fucknotes.document.ui.engine.MathNode
import com.example.fucknotes.document.ui.engine.Shaper
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import kotlin.random.Random
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Formulas come from people and from files, so anything can be in them. */
class EquationTest {
    private val layout by lazy {
        ImageComposeScene(1, 1).close()
        Shaper(createFontFamilyResolver(), testFonts) { "" }
    }
    private fun box(latex: String) = layout.equation(latex, 11f, Shaper.BLACK)

    @Test fun commandsTakeTheirShape() {
        assertTrue(box("\\frac{a}{b}").let { it.ascent + it.descent } > box("ab").let { it.ascent + it.descent } * 1.4f)
        assertTrue(box("x^2").ascent > box("x").ascent)
        assertTrue(box("x_i").descent > box("x").descent)
        assertTrue(box("\\begin{pmatrix}1 & 2\\\\3 & 4\\end{pmatrix}").width > box("12").width)
    }

    /** What one side knows the other has to know, or an equation would look right here and arrive in Word as source. */
    @Test fun thePageAndWordFilesKnowTheSameCommands() {
        val x = "{x}"
        val taking = MathSymbols.accents.keys + MathSymbols.bars + MathSymbols.faces + listOf("sqrt", "text", "textrm", "textnormal", "textbf", "textit", "mbox", "overrightarrow", "bm")
        val formulas = (MathSymbols.byCommand.keys + MathSymbols.big.keys + MathSymbols.functions + listOf("lbrace", "rbrace", "quad", "qquad", "displaystyle", "nonumber")).map { "a \\$it b" } +
            taking.map { "\\$it$x" } + listOf("frac", "dfrac", "tfrac", "cfrac", "binom", "dbinom", "tbinom", "overset", "underset", "stackrel").map { "\\$it$x{y}" } +
            MathSymbols.grids.keys.map { "\\begin{$it}${if (it == "array") "{cc}" else ""}a & b\\\\ c & d\\end{$it}" } +
            listOf("\\genfrac{(}{)}{0pt}{}{a}{b}", "a \\over b", "\\sum\\limits_a^b", "\\left\\lbrace a \\right\\rbrace", "\\left\\lfloor a \\right.", "\\int\\nolimits_a^b", "\\sqrt[3]{x}", "f'^2", "a % remark")
        val document = RichDocument(blocks = formulas.map { rich("\uFFFC" to CharFormat(equation = it)) })
        val out = ByteArrayOutputStream()
        Docx.write(document, "", "", { null }, out)
        val xml = ZipInputStream(out.toByteArray().inputStream()).use { zip -> generateSequence { zip.nextEntry }.first { it.name == "word/document.xml" }; zip.readBytes().decodeToString() }
        val paragraphs = xml.split("<w:p>", "<w:p ").drop(1)
        for ((i, formula) in formulas.withIndex()) {
            assertTrue("Word: $formula", "<m:oMath" in paragraphs[i])
            assertFalse("page: $formula", shown(EquationParser(formula).parse()).any { '\\' in it && "backslash" !in formula })
        }
    }

    private fun shown(node: MathNode?): List<String> = when (node) {
        null, is MathNode.Space -> emptyList()
        is MathNode.Row -> node.items.flatMap(::shown)
        is MathNode.Glyph -> listOf(node.text)
        is MathNode.Words -> listOf(node.text)
        is MathNode.Operator -> listOf(node.text)
        is MathNode.Fraction -> shown(node.top) + shown(node.bottom)
        is MathNode.Root -> shown(node.body) + shown(node.index)
        is MathNode.Scripts -> shown(node.base) + shown(node.above) + shown(node.below)
        is MathNode.Matrix -> node.rows.flatten().flatMap(::shown)
        is MathNode.Fence -> shown(node.body)
        is MathNode.Accent -> shown(node.body)
    }

    @Test fun anUnknownCommandShowsItsName() = assertTrue(box("\\madeup").width > box("made").width)

    @Test fun brokenFormulasAreDrawnAsFarAsTheyGo() {
        val pieces = listOf("\\frac", "{", "}", "^", "_", "\\left(", "\\right)", "\\sqrt", "[", "]", "&", "\\\\", "\\begin{matrix}", "\\end{matrix}", "x", "\\sum", "\\", " ", "\\text{a", "é", "2", "\\over", "\\limits", "\\overset", "\\underbrace", "\\mathbb", "%", "\\genfrac")
        val random = Random(3)
        repeat(1500) {
            val latex = List(random.nextInt(1, 14)) { pieces[random.nextInt(pieces.size)] }.joinToString("")
            val box = box(latex)
            assertTrue(latex, box.width.isFinite() && box.width >= 0 && box.ascent.isFinite() && box.descent.isFinite())
        }
        assertTrue(box("{".repeat(20_000)).width.isFinite())
        assertTrue(box("a\\over ".repeat(20_000)).width.isFinite())
        assertTrue(box("\\sqrt{".repeat(5_000) + "x").width.isFinite())
    }
}
