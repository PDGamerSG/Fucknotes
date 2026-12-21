package com.example.fucknotes.document.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.fucknotes.document.ui.engine.PagePainter
import com.example.fucknotes.document.ui.engine.Shaper
import com.example.fucknotes.document.ui.engine.Typesetter

/** An equation away from the page, drawn exactly as the page draws it. Half-typed source shows as far as it goes. [size] is in dp. */
@Composable
fun EquationView(latex: String, fonts: DocumentFonts, color: Color, size: Float, modifier: Modifier = Modifier) {
    val resolver = LocalFontFamilyResolver.current
    val shaper = remember(resolver, fonts) { Shaper(resolver, fonts) { "" } }
    val painter = remember(shaper) { PagePainter(Typesetter(shaper)) }
    val argb = color.toArgb()
    val box = remember(shaper, latex, size, argb) { shaper.equation(latex, size, argb) }
    Canvas(modifier.size(box.width.dp, box.height.dp).semantics { contentDescription = latex }) {
        scale(density, density, Offset.Zero) { with(painter) { equation(box, 0f, box.ascent, argb) } }
    }
}
