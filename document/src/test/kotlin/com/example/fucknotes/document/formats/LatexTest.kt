package com.example.fucknotes.document.formats

import com.example.fucknotes.document.formats.latex.LatexParser
import com.example.fucknotes.document.formats.latex.Omml
import com.example.fucknotes.document.formats.latex.UnsupportedMath
import org.junit.Assert.*
import org.junit.Test

class LatexTest {
    private val formulas = listOf(
        """E = mc^2""", """x = \frac{-b \pm \sqrt{b^2 - 4ac}}{2a}""", """\sum_{i=1}^{n} i^2 = \frac{n(n+1)(2n+1)}{6}""", """\int_0^\infty e^{-x^2}\,dx = \frac{\sqrt{\pi}}{2}""",
        """\lim_{x \to 0} \frac{\sin x}{x} = 1""", """\begin{pmatrix} a & b \\ c & d \end{pmatrix}""", """f(x) = \begin{cases} 1 & x > 0 \\ 0 & \text{otherwise} \end{cases}""",
        """\left( \frac{1}{2} \right)^n""", """\binom{n}{k}""", """\vec{v} \cdot \hat{n} = \overline{AB}""", """\sqrt[3]{x+y}""", """\mathbb{R}^n \to \mathcal{L}""", """x_1, x_2, \ldots, x_n""",
        """\alpha \beta \Gamma \leq \neq \infty \in \emptyset""", """a''+b'""", """\underbrace{a+b}_{n}""", """\left| x \right|""", """\iint f \, dA""", """\begin{aligned} a &= b \\ c &= d \end{aligned}""",
        """\mathbf{F} = m\mathbf{a}""", """\operatorname{rank}(A)""", """{x^2}^3""", """\max_{x} f(x)""", """\left\{ x \mid x > 0 \right\}""", """50\% \$ \#""", """\overset{!}{=}""", """\int\int f""", """a \ b""",
        """\log_2 n""", """\left\langle u, v \right\rangle""", """\underset{x}{\overset{y}{z}}""", """\frac12""",
    )

    @Test fun formulasComeBackFromWord() {
        for (source in formulas) {
            val spelled = spelled(source)
            assertEquals(source, spelled, spelled(spelled))
            val omml = Omml.write(source) ?: throw AssertionError("not written: $source")
            val xml = omml.replaceFirst("<m:oMath>", "<m:oMath xmlns:m=\"http://schemas.openxmlformats.org/officeDocument/2006/math\" xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">")
            assertEquals(source, spelled, Omml.read(Xml.parse(xml.byteInputStream()).root))
        }
    }

    @Test fun theSpellingIsReadable() {
        assertEquals("""x=\frac{-b\pm \sqrt{b^{2}-4ac}}{2a}""", spelled(formulas[1]))
        assertEquals("""\sum_{i=1}^{n} i^{2}""", spelled("""\sum_{i=1}^n i^2"""))
        assertEquals("""\sin x""", spelled("""\sin  x"""))
    }

    @Test fun whatWordCannotShowIsRefused() {
        for (bad in listOf("""\foo""", """\frac{1}""", """{""", """}""", """\left( x""", """\begin{tikz}\end{tikz}""", """x^2^3""", "\\", """\begin{matrix} a""", "{".repeat(5000))) {
            assertThrows(bad.take(20), UnsupportedMath::class.java) { LatexParser(bad).parse() }
            assertNull(Omml.write(bad))
        }
        assertNull(Omml.write("  "))
    }
}
