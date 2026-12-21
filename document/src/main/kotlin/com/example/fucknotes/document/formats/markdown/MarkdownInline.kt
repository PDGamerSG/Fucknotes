package com.example.fucknotes.document.formats.markdown

import com.example.fucknotes.document.CharFormat
import com.example.fucknotes.document.Script
import com.example.fucknotes.document.Underline
import com.example.fucknotes.document.formats.html.HtmlEntities

/** A picture in a line of text, or a stretch of text with its formatting. */
internal sealed interface Inline {
    class Text(val text: String, val format: CharFormat) : Inline
    class Picture(val source: String, val alt: String) : Inline
}

/** Reads the text of one block: emphasis, code, links, pictures, formulas and the few HTML tags people use. */
internal class MarkdownInline(private val source: String, private val references: Map<String, String>, private val footnotes: Set<String>) {
    private class Piece(var text: String, var format: CharFormat, val sign: Char = '\u0000', val opens: Boolean = false, val closes: Boolean = false, val picture: Inline.Picture? = null) {
        /** For a run of emphasis signs: how many are left, and how many there were. */
        var count = text.length
        val whole = text.length
    }

    private val pieces = ArrayList<Piece>()
    private val plain = StringBuilder()
    /** HTML tags open at this point with what they mean. */
    private val tags = ArrayList<Pair<String, CharFormat>>()
    /** Opening brackets that may become links, by their place in [pieces]. */
    private val brackets = ArrayList<Int>()
    private var at = 0

    fun read(): List<Inline> {
        while (at < source.length) step()
        flush()
        emphasis(0)
        val out = ArrayList<Inline>()
        for (piece in pieces) {
            if (piece.picture != null) { out += piece.picture; continue }
            val text = if (piece.sign != '\u0000') piece.sign.toString().repeat(piece.count) else piece.text
            if (text.isEmpty()) continue
            val last = out.lastOrNull()
            if (last is Inline.Text && last.format == piece.format && last.format.equation == null && last.format.footnote == null) out[out.lastIndex] = Inline.Text(last.text + text, last.format)
            else out += Inline.Text(text, piece.format)
        }
        return out
    }

    private fun format(): CharFormat = tags.fold(CharFormat.Plain) { all, tag -> all.with(tag.second) }

    private fun flush() {
        if (plain.length == 0) return
        pieces += Piece(plain.toString(), format())
        plain.setLength(0)
    }

    private fun put(piece: Piece) { flush(); pieces += piece }

    private fun step() {
        val c = source[at]
        when (c) {
            '\\' -> {
                val next = source.getOrNull(at + 1)
                when {
                    next == '\n' -> { lineBreak(); at += 2; skipIndent() }
                    next != null && next in PUNCTUATION -> { plain.append(next); at += 2 }
                    else -> { plain.append(c); at++ }
                }
            }
            '\n' -> {
                // Two spaces at the end of a line break it; otherwise the text runs on.
                val spaces = plain.length - plain.trimEnd(' ').length
                if (spaces > 0) plain.setLength(plain.length - spaces)
                if (spaces >= 2) lineBreak() else plain.append(' ')
                at++
                skipIndent()
            }
            '`' -> code()
            '*', '_', '~' -> signs(c)
            '!' -> if (source.getOrNull(at + 1) == '[') { flush(); brackets += pieces.size; pieces += Piece("![", format()); at += 2 } else { plain.append(c); at++ }
            '[' -> if (!footnote()) { flush(); brackets += pieces.size; pieces += Piece("[", format()); at++ }
            ']' -> closeBracket()
            '<' -> tag()
            '&' -> at = HtmlEntities.decode(source, at, plain)
            '$' -> formula()
            CharFormat.OBJECT -> at++
            else -> if ((c == 'h' || c == 'w') && address()) Unit else { plain.append(c); at++ }
        }
    }

    private fun lineBreak() { plain.append('\n') }
    private fun skipIndent() { while (at < source.length && source[at] == ' ') at++ }

    private fun code() {
        var ticks = 0
        while (source.getOrNull(at + ticks) == '`') ticks++
        var end = at + ticks
        while (end < source.length) {
            if (source[end] != '`') { end++; continue }
            var run = 0
            while (source.getOrNull(end + run) == '`') run++
            if (run == ticks) {
                var text = source.substring(at + ticks, end).replace('\n', ' ')
                if (text.length > 2 && text.startsWith(' ') && text.endsWith(' ') && text.isNotBlank()) text = text.substring(1, text.length - 1)
                put(Piece(text, format().with(CharFormat(font = CODE_FONT))))
                at = end + ticks
                return
            }
            end += run
        }
        plain.append("`".repeat(ticks))
        at += ticks
    }

    private fun signs(c: Char) {
        var end = at
        while (end < source.length && source[end] == c) end++
        val before = source.getOrNull(at - 1) ?: ' '
        val after = source.getOrNull(end) ?: ' '
        val spaceBefore = before.isWhitespace() || before == '\u00A0'
        val spaceAfter = after.isWhitespace() || after == '\u00A0'
        val left = !spaceAfter && (!isSign(after) || spaceBefore || isSign(before))
        val right = !spaceBefore && (!isSign(before) || spaceAfter || isSign(after))
        val opens = if (c == '_') left && (!right || isSign(before)) else left
        val closes = if (c == '_') right && (!left || isSign(after)) else right
        if (c == '~' && end - at > 2) { plain.append(source, at, end); at = end; return }
        put(Piece(source.substring(at, end), format(), c, opens, closes))
        at = end
    }

    private fun isSign(c: Char): Boolean = c in PUNCTUATION || !c.isLetterOrDigit() && !c.isWhitespace() && !c.isSurrogate()

    /** Pairs up emphasis signs from [from] on, by the rules of CommonMark. */
    private fun emphasis(from: Int) {
        var i = from
        while (i < pieces.size) {
            val closer = pieces[i]
            if (closer.sign == '\u0000' || !closer.closes || closer.count == 0) { i++; continue }
            var j = i - 1
            while (j >= from) {
                val opener = pieces[j]
                val fits = opener.sign == closer.sign && opener.opens && opener.count > 0 &&
                    (closer.sign != '~' || opener.whole == closer.whole) &&
                    // Signs that could go either way must not pair up across lengths, or "**a*b**" would break apart.
                    !((opener.closes || closer.opens) && (opener.whole + closer.whole) % 3 == 0 && (opener.whole % 3 != 0 || closer.whole % 3 != 0) && closer.sign != '~')
                if (fits) break
                j--
            }
            if (j < from) { i++; continue }
            val opener = pieces[j]
            val used = if (closer.sign == '~') closer.count else if (opener.count >= 2 && closer.count >= 2) 2 else 1
            val look = if (closer.sign == '~') CharFormat(strike = true) else if (used == 2) CharFormat(bold = true) else CharFormat(italic = true)
            for (k in j + 1 until i) {
                val piece = pieces[k]
                piece.format = piece.format.with(look)
                // Signs left between a pair have lost their partner.
                if (piece.sign != '\u0000' && piece.count > 0) { piece.text = piece.sign.toString().repeat(piece.count); pieces[k] = Piece(piece.text, piece.format) }
            }
            opener.count -= used
            closer.count -= used
            if (closer.count == 0) i++
        }
    }

    // Links

    private fun closeBracket() {
        flush()
        val open = brackets.removeLastOrNullCompat()
        if (open == null) { plain.append(']'); at++; return }
        val piece = pieces[open]
        val label = source.substring(0, at)
        val target: String?
        var end = at + 1
        if (source.getOrNull(end) == '(') {
            val (address, stop) = destination(end + 1) ?: (null to end)
            target = address
            if (address != null) end = stop
        } else if (source.getOrNull(end) == '[') {
            val stop = source.indexOf(']', end)
            val name = if (stop > end + 1) source.substring(end + 1, stop) else textFrom(open + 1)
            target = references[name.lowercase().trim()]
            if (target != null) end = stop + 1
        } else {
            target = references[textFrom(open + 1).lowercase().trim()]
        }
        if (target == null || label.isEmpty()) {
            pieces[open] = Piece(piece.text, piece.format)
            plain.append(']')
            at++
            return
        }
        at = end
        if (piece.text == "![") {
            emphasis(open + 1)
            val alt = textFrom(open + 1)
            while (pieces.size > open) pieces.removeAt(pieces.lastIndex)
            pieces += Piece("", format(), picture = Inline.Picture(target, alt))
            return
        }
        emphasis(open + 1)
        for (k in open + 1 until pieces.size) {
            val inner = pieces[k]
            pieces[k] = Piece(if (inner.sign != '\u0000') inner.sign.toString().repeat(inner.count) else inner.text, inner.format.copy(link = target), picture = inner.picture)
        }
        pieces[open] = Piece("", piece.format)
        // Links do not nest.
        for (k in brackets.indices.reversed()) if (pieces[brackets[k]].text == "[") brackets.removeAt(k)
    }

    private fun MutableList<Int>.removeLastOrNullCompat(): Int? = if (isEmpty()) null else removeAt(lastIndex)

    private fun textFrom(piece: Int): String = pieces.subList(piece, pieces.size).joinToString("") { if (it.sign != '\u0000') it.sign.toString().repeat(it.count) else it.text }

    /** The address in `(address "title")`, and where the bracket ends. */
    private fun destination(from: Int): Pair<String, Int>? {
        var i = from
        fun space() { while (i < source.length && source[i].isWhitespace()) i++ }
        space()
        val out = StringBuilder()
        if (source.getOrNull(i) == '<') {
            i++
            while (i < source.length && source[i] != '>') { if (source[i] == '\n') return null; if (source[i] == '\\' && source.getOrNull(i + 1) in PUNCTUATION_OR_NULL) i++; out.append(source[i++]) }
            i++
        } else {
            var depth = 0
            while (i < source.length && !source[i].isWhitespace()) {
                val c = source[i]
                if (c == '\\' && source.getOrNull(i + 1) in PUNCTUATION_OR_NULL) { out.append(source[i + 1]); i += 2; continue }
                if (c == '(') depth++
                if (c == ')' && depth-- == 0) break
                out.append(c)
                i++
            }
        }
        space()
        val quote = source.getOrNull(i)
        if (quote == '"' || quote == '\'') {
            i = source.indexOf(quote, i + 1).let { if (it < 0) return null else it + 1 }
            space()
        }
        return if (source.getOrNull(i) == ')') HtmlEntities.decode(out.toString()) to i + 1 else null
    }

    private fun footnote(): Boolean {
        if (source.getOrNull(at + 1) != '^') return false
        val end = source.indexOf(']', at)
        val id = if (end > at + 2) source.substring(at + 2, end) else return false
        if (id !in footnotes) return false
        put(Piece(CharFormat.OBJECT.toString(), format().with(CharFormat(footnote = id))))
        at = end + 1
        return true
    }

    /** A bare web address. */
    private fun address(): Boolean {
        val scheme = listOf("https://", "http://", "www.").firstOrNull { source.startsWith(it, at) } ?: return false
        val before = source.getOrNull(at - 1)
        if (before != null && (before.isLetterOrDigit() || before == '/' || before == '@') || brackets.isNotEmpty()) return false
        var end = at + scheme.length
        while (end < source.length && !source[end].isWhitespace() && source[end] != '<' && source[end] != '|') end++
        while (end > at && (source[end - 1] in "?!.,:*_~'\";" || source[end - 1] == ')' && source.substring(at, end).let { s -> s.count { it == ')' } > s.count { it == '(' } })) end--
        if (end <= at + scheme.length) return false
        val text = source.substring(at, end)
        put(Piece(text, format().copy(link = if (scheme == "www.") "http://$text" else text)))
        at = end
        return true
    }

    // HTML and formulas

    private fun tag() {
        val end = source.indexOf('>', at)
        if (end < 0) { plain.append('<'); at++; return }
        val inside = source.substring(at + 1, end)
        val name = inside.removePrefix("/").takeWhile { it.isLetterOrDigit() }.lowercase()
        when {
            source.startsWith("<!--", at) -> at = source.indexOf("-->", at).let { if (it < 0) source.length else it + 3 }
            (inside.startsWith("http://") || inside.startsWith("https://") || inside.startsWith("mailto:")) && inside.none { it.isWhitespace() } -> {
                put(Piece(inside.removePrefix("mailto:"), format().copy(link = inside)))
                at = end + 1
            }
            '@' in inside && inside.none { it.isWhitespace() || it == '/' || it == '=' } -> { put(Piece(inside, format().copy(link = "mailto:$inside"))); at = end + 1 }
            name == "br" -> { lineBreak(); at = end + 1; if (source.getOrNull(at) == '\n') at++ }
            name in TAGS -> {
                flush()
                if (inside.startsWith("/")) { val open = tags.indexOfLast { it.first == name }; if (open >= 0) tags.removeAt(open) }
                else if (!inside.endsWith("/")) tags += name to TAGS.getValue(name)
                at = end + 1
            }
            name.isNotEmpty() && (inside[0].isLetter() || inside[0] == '/') -> at = end + 1
            else -> { plain.append('<'); at++ }
        }
    }

    /** `$x$`, but not "$5 and $6". */
    private fun formula() {
        val double = source.getOrNull(at + 1) == '$'
        val mark = if (double) "$$" else "$"
        val from = at + mark.length
        var end = source.indexOf(mark, from)
        while (end > 0 && source[end - 1] == '\\') end = source.indexOf(mark, end + 1)
        val body = if (end > from) source.substring(from, end) else ""
        val fits = body.isNotBlank() && '\n' !in body && (double || !body.first().isWhitespace() && !body.last().isWhitespace() && source.getOrNull(end + 1)?.isDigit() != true)
        if (!fits) { plain.append(mark); at = from; return }
        put(Piece(CharFormat.OBJECT.toString(), format().with(CharFormat(equation = body.trim()))))
        at = end + mark.length
    }

    companion object {
        const val CODE_FONT = "Cousine"
        const val PUNCTUATION = "!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~"
        private val PUNCTUATION_OR_NULL: Set<Char?> = PUNCTUATION.toSet()

        private val TAGS = mapOf(
            "b" to CharFormat(bold = true), "strong" to CharFormat(bold = true), "i" to CharFormat(italic = true), "em" to CharFormat(italic = true),
            "u" to CharFormat(underline = Underline.SINGLE), "ins" to CharFormat(underline = Underline.SINGLE), "s" to CharFormat(strike = true), "del" to CharFormat(strike = true),
            "sup" to CharFormat(script = Script.SUPER), "sub" to CharFormat(script = Script.SUB), "mark" to CharFormat(highlight = 0xFFFFFF00.toInt()),
            "code" to CharFormat(font = CODE_FONT), "kbd" to CharFormat(font = CODE_FONT),
        )
    }
}
