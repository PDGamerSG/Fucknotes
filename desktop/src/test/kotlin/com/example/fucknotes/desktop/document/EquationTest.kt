package com.example.fucknotes.desktop.document

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.text.font.createFontFamilyResolver
import com.example.fucknotes.document.ui.engine.Shaper
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

/** Formulas come from people and from files, so anything can be in them. */
class EquationTest {
    private val layout by lazy {
        ImageComposeScene(1, 1).close()
        Shaper(createFontFamilyResolver(), FolderFonts) { "" }
    }
    private fun box(latex: String) = layout.equation(latex, 11f, Shaper.BLACK)

    @Test fun commandsTakeTheirShape() {
        assertTrue(box("\\frac{a}{b}").let { it.ascent + it.descent } > box("ab").let { it.ascent + it.descent } * 1.4f)
        assertTrue(box("x^2").ascent > box("x").ascent)
        assertTrue(box("x_i").descent > box("x").descent)
        assertTrue(box("\\begin{pmatrix}1 & 2\\\\3 & 4\\end{pmatrix}").width > box("12").width)
    }

    @Test fun anUnknownCommandShowsItsName() = assertTrue(box("\\madeup").width > box("made").width)

    @Test fun brokenFormulasAreDrawnAsFarAsTheyGo() {
        val pieces = listOf("\\frac", "{", "}", "^", "_", "\\left(", "\\right)", "\\sqrt", "[", "]", "&", "\\\\", "\\begin{matrix}", "\\end{matrix}", "x", "\\sum", "\\", " ", "\\text{a", "é", "2")
        val random = Random(3)
        repeat(1500) {
            val latex = List(random.nextInt(1, 14)) { pieces[random.nextInt(pieces.size)] }.joinToString("")
            val box = box(latex)
            assertTrue(latex, box.width.isFinite() && box.width >= 0 && box.ascent.isFinite() && box.descent.isFinite())
        }
        assertTrue(box("{".repeat(20_000)).width.isFinite())
        assertTrue(box("\\sqrt{".repeat(5_000) + "x").width.isFinite())
    }
}
