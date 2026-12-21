package com.example.fucknotes.document.ui.engine

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import com.example.fucknotes.document.ui.engine.MathNode.Kind

/** One laid out piece of an equation, in points. */
internal class MathBox(val width: Float, val ascent: Float, val descent: Float, val draw: MathCanvas.(x: Float, baseline: Float) -> Unit) {
    val height: Float get() = ascent + descent
}

/** Where equations are drawn: shaped words, and strokes for bars, roots and tall brackets. */
internal interface MathCanvas {
    fun words(words: ShapedWords, x: Float, baseline: Float)
    fun line(x1: Float, y1: Float, x2: Float, y2: Float, width: Float)
    fun path(path: Path, width: Float)
}

/** Lays equations out in display style, scripts at 70 % and scripts of scripts at half size. */
internal class EquationLayout(private val shape: (text: String, size: Float, italic: Boolean, bold: Boolean) -> ShapedWords) {
    fun layOut(latex: String, size: Float): MathBox = box(EquationParser(latex).parse(), size, 0)

    private fun box(node: MathNode, size: Float, depth: Int): MathBox = when (node) {
        is MathNode.Row -> row(node.items, size, depth)
        is MathNode.Glyph -> words(node.text, size, node.italic, node.bold)
        // A space at the end of \text counts, which the width of a line leaves out unless it cannot break there.
        is MathNode.Words -> words(node.text.replace(' ', '\u00A0'), size, node.italic, node.bold)
        is MathNode.Operator -> operator(node, size)
        is MathNode.Space -> MathBox(node.width * size, 0f, 0f) { _, _ -> }
        is MathNode.Fraction -> fraction(node, size, depth)
        is MathNode.Root -> root(node, size, depth)
        is MathNode.Scripts -> scripts(node, size, depth)
        is MathNode.Matrix -> matrix(node, size, depth)
        is MathNode.Fence -> fenced(node.open, box(node.body, size, depth), node.close, size)
        is MathNode.Accent -> accent(node, size, depth)
    }

    private fun words(text: String, size: Float, italic: Boolean, bold: Boolean): MathBox {
        val shaped = shape(text, size, italic, bold)
        val deep = text.any { it in "gjpqy()[]{}|,;/Qβγζημξρςφϕχψ∫" }
        val high = text.any { !it.isLetter() && it !in ",.;" || it.isUpperCase() || it in "bdfhklitβδζθλξ" }
        return MathBox(shaped.width, size * if (high) 0.72f else 0.5f, size * if (deep) 0.23f else 0.02f) { x, y -> words(shaped, x, y) }
    }

    private fun operator(node: MathNode.Operator, size: Float): MathBox {
        if (!node.large) return words(node.text, size, italic = false, bold = false)
        val shaped = shape(node.text, size * 1.5f, false, false)
        // A big sign stands around the height of a minus, not on the line.
        val axis = size * 0.25f
        val half = size * if (node.text[0] in "∫∬∭∮") 0.85f else 0.7f
        return MathBox(shaped.width, axis + half, half - axis) { x, y -> words(shaped, x, y + size * 0.22f) }
    }

    private fun gap(before: MathNode?, after: MathNode, size: Float, depth: Int): Float {
        fun kind(n: MathNode?): Kind? = when (n) {
            is MathNode.Glyph -> n.kind
            is MathNode.Scripts -> kind(n.base)
            else -> null
        }
        val left = kind(before)
        val right = kind(after)
        val function = before is MathNode.Operator || (before as? MathNode.Scripts)?.base is MathNode.Operator
        return size * when {
            before == null || before is MathNode.Space || after is MathNode.Space -> 0f
            left == Kind.PUNCTUATION -> 0.167f
            depth > 0 -> 0f
            left == Kind.RELATION || right == Kind.RELATION -> 0.278f
            // A minus after another sign belongs to the number behind it.
            left == Kind.BINARY || right == Kind.BINARY && before !is MathNode.Operator && left != Kind.OPEN -> 0.222f
            function && right != Kind.OPEN || after is MathNode.Operator || (after as? MathNode.Scripts)?.base is MathNode.Operator -> 0.167f
            else -> 0f
        }
    }

    private fun row(items: List<MathNode>, size: Float, depth: Int): MathBox {
        if (items.size == 1) return box(items[0], size, depth)
        if (items.isEmpty()) return MathBox(0f, size * 0.5f, 0f) { _, _ -> }
        val boxes = items.map { box(it, size, depth) }
        val at = FloatArray(items.size)
        var x = 0f
        var signed = true
        for (i in items.indices) {
            val glyph = items[i] as? MathNode.Glyph
            val before = items.getOrNull(i - 1)
            // "-x", "=-x" and "(-x": the sign has no room of its own.
            val unary = (before as? MathNode.Glyph)?.kind == Kind.BINARY && signed
            if (!unary && !(glyph?.kind == Kind.BINARY && (before == null || (before as? MathNode.Glyph)?.kind == Kind.OPEN))) x += gap(before, items[i], size, depth)
            if (glyph?.kind == Kind.BINARY) signed = before == null || (before as? MathNode.Glyph)?.kind.let { it == Kind.OPEN || it == Kind.RELATION || it == Kind.BINARY }
            at[i] = x
            x += boxes[i].width
        }
        return MathBox(x, boxes.maxOf { it.ascent }, boxes.maxOf { it.descent }) { left, y -> boxes.forEachIndexed { i, b -> b.draw(this, left + at[i], y) } }
    }

    private fun smaller(size: Float, depth: Int) = size * if (depth == 0) 0.7f else if (depth == 1) 0.75f else 1f

    private fun fraction(node: MathNode.Fraction, size: Float, depth: Int): MathBox {
        val inner = if (depth == 0) size * 0.9f else size * 0.8f
        val top = box(node.top, inner, depth)
        val bottom = box(node.bottom, inner, depth)
        val axis = size * 0.27f
        val pad = size * 0.12f
        val width = maxOf(top.width, bottom.width) + size * 0.2f
        val rule = size * 0.05f
        return MathBox(width + size * 0.12f, axis + pad + top.height, bottom.height + pad - axis) { x, y ->
            val left = x + size * 0.06f
            top.draw(this, left + (width - top.width) / 2, y - axis - pad - top.descent)
            bottom.draw(this, left + (width - bottom.width) / 2, y - axis + pad + bottom.ascent)
            if (node.bar) line(left, y - axis, left + width, y - axis, rule)
        }
    }

    private fun root(node: MathNode.Root, size: Float, depth: Int): MathBox {
        val body = box(node.body, size, depth)
        val index = node.index?.let { box(it, size * 0.55f, depth + 2) }
        val sign = size * 0.55f
        val lead = maxOf(0f, (index?.width ?: 0f) - sign * 0.45f)
        val top = maxOf(body.ascent, size * 0.6f) + size * 0.14f
        val rule = size * 0.05f
        return MathBox(lead + sign + body.width + size * 0.08f, top + size * 0.05f, body.descent + size * 0.04f) { x, y ->
            val left = x + lead
            val low = y + body.descent
            val path = Path()
            path.moveTo(left, y - top * 0.35f)
            path.lineTo(left + sign * 0.2f, y - top * 0.45f)
            path.lineTo(left + sign * 0.48f, low)
            path.lineTo(left + sign * 0.92f, y - top)
            path.lineTo(left + sign + body.width + size * 0.06f, y - top)
            path(path, rule)
            body.draw(this, left + sign, y)
            index?.draw(this, x, y - top * 0.5f)
        }
    }

    private fun scripts(node: MathNode.Scripts, size: Float, depth: Int): MathBox {
        val base = box(node.base, size, depth)
        val small = smaller(size, depth)
        val above = node.above?.let { box(it, small, depth + 1) }
        val below = node.below?.let { box(it, small, depth + 1) }
        val operator = node.base as? MathNode.Operator
        if (operator?.stacked == true || node.stacked) {
            val width = maxOf(base.width, above?.width ?: 0f, below?.width ?: 0f)
            val pad = size * 0.12f
            val ascent = base.ascent + (above?.let { it.height + pad } ?: 0f)
            val descent = base.descent + (below?.let { it.height + pad } ?: 0f)
            return MathBox(width, ascent, descent) { x, y ->
                base.draw(this, x + (width - base.width) / 2, y)
                above?.draw(this, x + (width - above.width) / 2, y - base.ascent - pad - above.descent)
                below?.draw(this, x + (width - below.width) / 2, y + base.descent + pad + below.ascent)
            }
        }
        val integral = operator?.large == true
        val rise = if (integral) base.ascent - (above?.ascent ?: 0f) * 0.6f else maxOf(size * 0.36f, base.ascent - small * 0.35f)
        var drop = if (integral) base.descent + (below?.ascent ?: 0f) * 0.3f else maxOf(size * 0.18f, base.descent + small * 0.12f)
        if (above != null && below != null) drop = maxOf(drop, below.ascent + above.descent + size * 0.1f - rise)
        val kern = size * 0.05f
        val lowKern = if (integral) -size * 0.12f else kern
        val width = base.width + maxOf(above?.let { it.width + kern } ?: 0f, below?.let { it.width + lowKern } ?: 0f)
        return MathBox(width + size * 0.03f, maxOf(base.ascent, above?.let { rise + it.ascent } ?: 0f), maxOf(base.descent, below?.let { drop + it.descent } ?: 0f)) { x, y ->
            base.draw(this, x, y)
            above?.draw(this, x + base.width + kern, y - rise)
            below?.draw(this, x + base.width + lowKern, y + drop)
        }
    }

    private fun matrix(node: MathNode.Matrix, size: Float, depth: Int): MathBox {
        val rows = node.rows.map { row -> row.map { box(it, size, depth) } }
        val columns = rows.maxOfOrNull { it.size } ?: 0
        val widths = FloatArray(columns) { c -> rows.maxOf { it.getOrNull(c)?.width ?: 0f } }
        // Nothing between the two halves of an aligned line but what its sign needs.
        fun after(c: Int) = if (c == columns - 1) 0f else if (node.columns == MathNode.Columns.PAIRS && c % 2 == 0) size * 0.28f else size * 0.8f
        val lead = size * 0.3f
        val tops = rows.map { row -> maxOf(size * 0.7f, row.maxOfOrNull { it.ascent } ?: 0f) }
        val deeps = rows.map { row -> maxOf(size * 0.25f, row.maxOfOrNull { it.descent } ?: 0f) }
        val height = tops.sum() + deeps.sum() + lead * (rows.size - 1)
        val axis = size * 0.27f
        val body = MathBox(widths.sum() + (0 until columns).sumOf { after(it).toDouble() }.toFloat(), height / 2 + axis, height / 2 - axis) { x, y ->
            var top = y - height / 2 - axis
            rows.forEachIndexed { r, row ->
                var left = x
                row.forEachIndexed { c, cell ->
                    val room = widths[c] - cell.width
                    cell.draw(this, left + when (node.columns) {
                        MathNode.Columns.CENTERED -> room / 2
                        MathNode.Columns.LEFT -> 0f
                        MathNode.Columns.PAIRS -> if (c % 2 == 0) room else 0f
                    }, top + tops[r])
                    left += widths[c] + after(c)
                }
                top += tops[r] + deeps[r] + lead
            }
        }
        return if (node.open.isEmpty() && node.close.isEmpty()) body else fenced(node.open, body, node.close, size)
    }

    private fun fenced(open: String, body: MathBox, close: String, size: Float): MathBox {
        val axis = size * 0.27f
        val half = maxOf(body.ascent - axis, body.descent + axis, size * 0.45f) + size * 0.06f
        val wide = size * 0.36f
        val left = if (open.isEmpty()) 0f else wide
        val right = if (close.isEmpty()) 0f else wide
        return MathBox(left + body.width + right, half + axis, half - axis) { x, y ->
            if (open.isNotEmpty()) path(bracket(open, x + wide * 0.15f, y - axis - half, wide * 0.65f, half * 2), size * 0.06f)
            body.draw(this, x + left, y)
            if (close.isNotEmpty()) path(bracket(close, x + left + body.width + wide * 0.2f, y - axis - half, wide * 0.65f, half * 2), size * 0.06f)
        }
    }

    private fun bracket(sign: String, x: Float, top: Float, width: Float, height: Float): Path {
        val path = Path()
        val low = top + height
        val right = x + width
        val middle = top + height / 2
        when (sign) {
            "(" -> { path.moveTo(right, top); path.quadraticTo(x - width * 0.3f, middle, right, low) }
            ")" -> { path.moveTo(x, top); path.quadraticTo(right + width * 0.3f, middle, x, low) }
            "[" -> { path.moveTo(right, top); path.lineTo(x, top); path.lineTo(x, low); path.lineTo(right, low) }
            "]" -> { path.moveTo(x, top); path.lineTo(right, top); path.lineTo(right, low); path.lineTo(x, low) }
            "\u230A" -> { path.moveTo(x, top); path.lineTo(x, low); path.lineTo(right, low) }
            "\u230B" -> { path.moveTo(right, top); path.lineTo(right, low); path.lineTo(x, low) }
            "\u2308" -> { path.moveTo(right, top); path.lineTo(x, top); path.lineTo(x, low) }
            "\u2309" -> { path.moveTo(x, top); path.lineTo(right, top); path.lineTo(right, low) }
            "\u27E8", "<" -> { path.moveTo(right, top); path.lineTo(x, middle); path.lineTo(right, low) }
            "\u27E9", ">" -> { path.moveTo(x, top); path.lineTo(right, middle); path.lineTo(x, low) }
            "{", "}" -> {
                val from = if (sign == "{") right else x
                val spine = x + width / 2
                val tip = if (sign == "{") x else right
                val bend = minOf(width, height / 6)
                path.moveTo(from, top)
                path.quadraticTo(spine, top, spine, top + bend)
                path.lineTo(spine, middle - bend)
                path.quadraticTo(spine, middle, tip, middle)
                path.quadraticTo(spine, middle, spine, middle + bend)
                path.lineTo(spine, low - bend)
                path.quadraticTo(spine, low, from, low)
            }
            "\u2016" -> { path.moveTo(x + width * 0.3f, top); path.lineTo(x + width * 0.3f, low); path.moveTo(x + width * 0.8f, top); path.lineTo(x + width * 0.8f, low) }
            else -> { path.moveTo(x + width / 2, top); path.lineTo(x + width / 2, low) }
        }
        return path
    }

    private fun accent(node: MathNode.Accent, size: Float, depth: Int): MathBox {
        val body = box(node.body, size, depth)
        val rule = size * 0.05f
        if (node.mark == MathNode.Mark.UNDERLINE) return MathBox(body.width, body.ascent, body.descent + size * 0.12f) { x, y ->
            body.draw(this, x, y)
            line(x, y + body.descent + size * 0.07f, x + body.width, y + body.descent + size * 0.07f, rule)
        }
        if (node.mark == MathNode.Mark.OVERBRACE || node.mark == MathNode.Mark.UNDERBRACE) {
            val over = node.mark == MathNode.Mark.OVERBRACE
            val room = size * 0.35f
            return MathBox(body.width, body.ascent + if (over) room else 0f, body.descent + if (over) 0f else room) { x, y ->
                body.draw(this, x, y)
                // From the ends towards the letters, with the tip away from them.
                val tip = if (over) y - body.ascent - room * 0.9f else y + body.descent + room * 0.9f
                val feet = if (over) y - body.ascent - room * 0.15f else y + body.descent + room * 0.15f
                val spine = (tip + feet) / 2
                val bend = minOf(room * 0.4f, body.width / 6)
                val middle = x + body.width / 2
                path(Path().apply {
                    moveTo(x, feet)
                    quadraticTo(x, spine, x + bend, spine)
                    lineTo(middle - bend, spine)
                    quadraticTo(middle, spine, middle, tip)
                    quadraticTo(middle, spine, middle + bend, spine)
                    lineTo(x + body.width - bend, spine)
                    quadraticTo(x + body.width, spine, x + body.width, feet)
                }, rule)
            }
        }
        return MathBox(body.width, body.ascent + size * 0.2f, body.descent) { x, y ->
            body.draw(this, x, y)
            val top = y - body.ascent - size * 0.08f
            val middle = x + body.width / 2
            val reach = maxOf(size * 0.14f, minOf(body.width * 0.4f, size * 0.6f))
            when (node.mark) {
                MathNode.Mark.BAR -> line(x, top, x + body.width, top, rule)
                MathNode.Mark.DOT -> line(middle - rule, top, middle + rule, top, rule * 2)
                MathNode.Mark.DOUBLE_DOT -> { line(middle - rule * 3, top, middle - rule, top, rule * 2); line(middle + rule, top, middle + rule * 3, top, rule * 2) }
                MathNode.Mark.TRIPLE_DOT -> for (at in -2..2 step 2) line(middle + rule * (at * 1.6f - 1), top, middle + rule * (at * 1.6f + 1), top, rule * 2)
                MathNode.Mark.CHECK -> path(Path().apply { moveTo(middle - reach, top - size * 0.12f); lineTo(middle, top); lineTo(middle + reach, top - size * 0.12f) }, rule)
                MathNode.Mark.BREVE -> path(Path().apply { moveTo(middle - size * 0.15f, top - size * 0.12f); quadraticTo(middle, top + size * 0.1f, middle + size * 0.15f, top - size * 0.12f) }, rule)
                MathNode.Mark.ACUTE -> line(middle - size * 0.05f, top, middle + size * 0.1f, top - size * 0.14f, rule)
                MathNode.Mark.GRAVE -> line(middle + size * 0.05f, top, middle - size * 0.1f, top - size * 0.14f, rule)
                MathNode.Mark.RING -> path(Path().apply { addOval(Rect(middle - size * 0.08f, top - size * 0.13f, middle + size * 0.08f, top + size * 0.03f)) }, rule)
                MathNode.Mark.HAT -> path(Path().apply { moveTo(middle - reach, top); lineTo(middle, top - size * 0.12f); lineTo(middle + reach, top) }, rule)
                MathNode.Mark.TILDE -> path(Path().apply { moveTo(middle - reach, top); cubicTo(middle - reach / 2, top - size * 0.16f, middle + reach / 2, top + size * 0.08f, middle + reach, top - size * 0.08f) }, rule)
                else -> path(Path().apply {
                    val end = maxOf(x + body.width, middle + reach)
                    moveTo(minOf(x, middle - reach), top); lineTo(end, top)
                    moveTo(end - size * 0.1f, top - size * 0.07f); lineTo(end, top); lineTo(end - size * 0.1f, top + size * 0.07f)
                }, rule)
            }
        }
    }
}
