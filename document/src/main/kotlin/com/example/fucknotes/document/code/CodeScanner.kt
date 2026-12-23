package com.example.fucknotes.document.code

import com.example.fucknotes.document.code.CodeToken.COMMENT
import com.example.fucknotes.document.code.CodeToken.FUNCTION
import com.example.fucknotes.document.code.CodeToken.KEYWORD
import com.example.fucknotes.document.code.CodeToken.NAME
import com.example.fucknotes.document.code.CodeToken.NUMBER
import com.example.fucknotes.document.code.CodeToken.OPERATOR
import com.example.fucknotes.document.code.CodeToken.STRING

fun interface TokenSink {
    fun token(start: Int, end: Int, kind: CodeToken)
}

/**
 * Finds the coloured parts of [text], in order and never overlapping. [state] is what the line before
 * left open, and 0 at the start of a block; the result is what this line leaves open for the next.
 *
 * It knows the shape of a language, not its grammar: good enough to read by, and it never fails.
 */
fun CodeLanguage.scan(text: String, state: Int, sink: TokenSink): Int = when (grammar) {
    Grammar.PLAIN -> 0
    Grammar.DIFF -> diff(text, sink)
    Grammar.MARKDOWN -> markdown(text, state, sink)
    else -> CodeScanner(this, text, sink).run(state)
}

/** Inside `<tag …`, where names are attributes. Lower states count the open one of [CodeLanguage.enclosed] from 1. */
private const val IN_TAG = 100

private val LITERALS = setOf("true", "false", "null", "nil", "None", "True", "False", "undefined", "NaN", "Infinity", "nullptr", "NULL")
private const val OPERATORS = "=+-*/<>!&|?%^~"

private class CodeScanner(private val language: CodeLanguage, private val text: String, private val sink: TokenSink) {
    private var at = 0
    private val end = text.length

    fun run(state: Int): Int {
        var open = 0
        if (state in 1..language.enclosed.size) {
            open = finish(language.enclosed[state - 1], 0, 0, state)
            if (open != 0) return open
        }
        if (language.grammar == Grammar.MARKUP) return markup(state == IN_TAG)
        while (at < end) {
            open = step()
            if (open != 0) return open
        }
        return 0
    }

    private fun step(): Int {
        val c = text[at]
        if (c.isWhitespace()) { at++; return 0 }
        for (i in language.enclosed.indices) {
            val it = language.enclosed[i]
            if (text.startsWith(it.open, at)) return finish(it, at, at + it.open.length, i + 1)
        }
        if (commentStarts()) { val from = at; at = lineEnd(at); emit(from, at, COMMENT); return 0 }
        if (c in language.quotes && quote(c)) return 0
        when (language.grammar) {
            Grammar.SHELL -> shell(c)
            Grammar.STYLES -> styles(c)
            Grammar.SETTINGS -> settings(c)
            else -> words(c)
        }
        return 0
    }

    private fun emit(from: Int, to: Int, kind: CodeToken) { if (to > from) sink.token(from, to, kind) }

    private fun lineEnd(from: Int) = text.indexOf('\n', from).let { if (it < 0) end else it }
    private fun lineStart(from: Int) = text.lastIndexOf('\n', from - 1) + 1
    private fun firstOnLine() = (lineStart(at) until at).all { text[it].isWhitespace() }

    /** Colours up to the closing mark; the number of what stays open when there is none. */
    private fun finish(what: Enclosed, from: Int, search: Int, number: Int): Int {
        var i = search
        while (i < end) {
            if (what.escapes && text[i] == '\\') { i += 2; continue }
            if (text.startsWith(what.close, i)) {
                at = i + what.close.length
                emit(from, at, what.token)
                return 0
            }
            i++
        }
        at = end
        emit(from, end, what.token)
        return number
    }

    private fun commentStarts(): Boolean {
        val mark = language.lineComments.firstOrNull { text.startsWith(it, at) } ?: return false
        // In a shell, in YAML and the like, "a#b" is one word.
        val apart = language.grammar == Grammar.SHELL || language.grammar == Grammar.SETTINGS
        if (apart && at > 0 && !text[at - 1].isWhitespace()) return false
        return mark != ";" || firstOnLine()
    }

    /** A string that ends on its line. False when the mark is not one: "it's", `'a` in Rust. */
    private fun quote(mark: Char): Boolean {
        if (mark == '\'') {
            if (at > 0 && text[at - 1].isLetterOrDigit() && language.grammar != Grammar.WORDS) return false
            if (language.letterQuote) {
                val length = when {
                    text.getOrNull(at + 1) == '\\' -> text.indexOf('\'', at + 3) - at + 1
                    text.getOrNull(at + 2) == '\'' -> 3
                    // A letter outside the first plane is two.
                    text.getOrNull(at + 3) == '\'' && text[at + 1].isHighSurrogate() -> 4
                    else -> 0
                }
                if (length !in 3..12) return false
                emit(at, at + length, STRING)
                at += length
                return true
            }
        }
        val from = at
        val stop = lineEnd(at)
        var i = at + 1
        while (i < stop && text[i] != mark) i += if (text[i] == '\\' && language.grammar != Grammar.SETTINGS) 2 else 1
        at = minOf(i + 1, stop)
        emit(from, at, if (isKey(at)) NAME else STRING)
        return true
    }

    /** `"name": …` in JSON and YAML. */
    private fun isKey(after: Int): Boolean {
        if (language.id != "json" && language.id != "yaml") return false
        var i = after
        while (i < end && (text[i] == ' ' || text[i] == '\t')) i++
        return i < end && text[i] == ':'
    }

    private fun words(c: Char) {
        val from = at
        when {
            c.isDigit() -> number()
            c.isLetter() || c == '_' || c in language.nameMarks && isNameStart(at + 1) -> {
                at++
                while (at < end && (text[at].isLetterOrDigit() || text[at] == '_' || text[at] == '$')) at++
                // "defined?" in Ruby, "vec!" in Rust.
                val word = text.substring(from, at)
                val key = if (language.anyCase) word.lowercase() else word
                when {
                    from > 0 && text[from - 1] == '.' && text.getOrNull(from - 2) != '.' -> if (called()) emit(from, at, FUNCTION)
                    key in language.keywords -> emit(from, at, KEYWORD)
                    word in LITERALS -> emit(from, at, NUMBER)
                    c in language.nameMarks -> emit(from, at, NAME)
                    called() -> emit(from, at, FUNCTION)
                }
            }
            c in OPERATORS -> operator()
            else -> at++
        }
    }

    private fun isNameStart(i: Int) = i < end && (text[i].isLetter() || text[i] == '_')

    private fun called() = at < end && (text[at] == '(' || language.id == "rust" && text[at] == '!' && text.getOrNull(at + 1).let { it == '(' || it == '[' || it == '{' })

    private fun operator() {
        val from = at
        do at++ while (at < end && text[at] in OPERATORS && !commentStarts() && language.enclosed.none { text.startsWith(it.open, at) })
        emit(from, at, OPERATOR)
    }

    private fun number() {
        val from = at
        while (at < end) {
            val c = text[at]
            val inside = c.isLetterOrDigit() || c == '_' || c == '.' && text.getOrNull(at + 1)?.isDigit() == true ||
                (c == '-' || c == '+') && text[at - 1].let { it == 'e' || it == 'E' } && text.getOrNull(at + 1)?.isDigit() == true && !text.startsWith("0x", from)
            if (!inside) break
            at++
        }
        emit(from, at, NUMBER)
    }

    private fun shell(c: Char) {
        val from = at
        if (c == '$') {
            val close = when (text.getOrNull(at + 1)) { '{' -> '}'; else -> null }
            if (close != null) {
                at = text.indexOf(close, at).let { if (it < 0 || it > lineEnd(from)) lineEnd(from) else it + 1 }
            } else {
                at++
                while (at < end && (text[at].isLetterOrDigit() || text[at] == '_')) at++
                if (at == from + 1 && at < end && text[at] in "?#@*!$") at++
            }
            if (at > from + 1) emit(from, at, NAME)
            return
        }
        if (c in "|&<>;") {
            while (at < end && text[at] in "|&<>;") at++
            emit(from, at, OPERATOR)
            return
        }
        if (c in "(){}[]=,") { at++; return }
        while (at < end && !text[at].isWhitespace() && text[at] !in "|&<>;(){}[]=,$\"'") at++
        if (at == from) { at++; return }
        val word = text.substring(from, at)
        val key = if (language.anyCase) word.lowercase() else word
        val apart = from == 0 || text[from - 1].isWhitespace() || text[from - 1] in "(;"
        when {
            c == '-' && apart && word.length > 1 -> emit(from, at, OPERATOR)
            apart && key in language.keywords && text.getOrNull(at) != '=' -> emit(from, at, KEYWORD)
            text.getOrNull(at) == '=' && apart && word.all { it.isLetterOrDigit() || it == '_' } -> emit(from, at, NAME)
            word.all { it.isDigit() || it == '.' } && word[0].isDigit() -> emit(from, at, NUMBER)
        }
    }

    private fun styles(c: Char) {
        val from = at
        when {
            c == '#' && !beforeBrace() && at + 1 < end && text[at + 1].isLetterOrDigit() -> { at++; while (at < end && text[at].isLetterOrDigit()) at++; emit(from, at, NUMBER) }
            c.isDigit() -> { number(); if (at < end && text[at] == '%') { at++; sink.token(at - 1, at, NUMBER) } }
            c.isLetter() || c in "-_.#@$" && text.getOrNull(at + 1)?.let { it.isLetter() || it == '-' || it == '_' } == true -> {
                at++
                while (at < end && (text[at].isLetterOrDigit() || text[at] == '-' || text[at] == '_')) at++
                when {
                    c == '@' -> emit(from, at, KEYWORD)
                    c == '$' || text.startsWith("--", from) -> emit(from, at, NAME)
                    beforeBrace() -> emit(from, at, FUNCTION)
                    at < end && text[at] == ':' -> emit(from, at, NAME)
                    at < end && text[at] == '(' -> emit(from, at, FUNCTION)
                    from > 0 && text[from - 1] == '!' -> emit(from, at, KEYWORD)
                }
            }
            else -> at++
        }
    }

    /** Whether this is the name of what a brace further on opens. */
    private fun beforeBrace(): Boolean {
        for (i in at until end) when (text[i]) { '{' -> return true; '}', ';', '\n' -> return false }
        return false
    }

    /** Lines of `key: value`, `key = value` and `[section]`. */
    private fun settings(c: Char) {
        val from = at
        val stop = lineEnd(at)
        if (language.id != "yaml" && c == '[' && firstOnLine()) {
            at = text.indexOf(']', at).let { if (it < 0 || it >= stop) stop else it + 1 }
            if (at < end && text[at] == ']') at++
            emit(from, at, KEYWORD)
            return
        }
        if (c in "-?" && language.id == "yaml" && text.getOrNull(at + 1).let { it == null || it.isWhitespace() }) { at++; emit(from, at, OPERATOR); return }
        if (c in "=:|>&*[]{},") { at++; if (c !in "[]{},:") emit(from, at, OPERATOR); return }
        if (startsEntry(from)) {
            var i = from
            while (i < stop) {
                val ends = if (language.id == "yaml") text[i] == ':' && (i + 1 == stop || text[i + 1].isWhitespace()) else text[i] == '=' || text[i] == ':'
                if (ends) { at = i; emit(from, from + text.substring(from, i).trimEnd().length, NAME); return }
                i++
            }
        }
        while (at < stop && !text[at].isWhitespace() && text[at] !in ",[]{}") at++
        if (at == from) { at++; return }
        val word = text.substring(from, at)
        when {
            word in LITERALS || word == "yes" || word == "no" || word == "on" || word == "off" -> emit(from, at, NUMBER)
            c.isDigit() && word.all { it.isLetterOrDigit() || it in "._:-+" } || c in "-+" && word.getOrNull(1)?.isDigit() == true -> emit(from, at, NUMBER)
        }
    }

    /** At the first word of a line, or behind the dash of a list. */
    private fun startsEntry(from: Int): Boolean {
        val before = text.substring(lineStart(from), from).trim()
        return before.isEmpty() || before.all { it == '-' || it == ' ' } || before.last() in "{,"
    }

    private fun markup(inTag: Boolean): Int {
        var tag = inTag
        while (at < end) {
            val c = text[at]
            val from = at
            if (tag) {
                when {
                    c == '>' || c == '/' || c == '?' -> { at++; emit(from, at, OPERATOR); if (c == '>') tag = false }
                    c == '"' || c == '\'' -> {
                        at = text.indexOf(c, at + 1).let { if (it < 0) end else it + 1 }
                        emit(from, at, STRING)
                    }
                    c == '=' -> { at++; emit(from, at, OPERATOR) }
                    c.isWhitespace() -> at++
                    else -> {
                        while (at < end && !text[at].isWhitespace() && text[at] !in "=>/\"'") at++
                        if (at == from) at++
                        emit(from, at, NAME)
                    }
                }
                continue
            }
            val comment = language.enclosed[0]
            when {
                text.startsWith(comment.open, at) -> finish(comment, at, at + comment.open.length, 1).let { if (it != 0) return it }
                c == '<' && text.getOrNull(at + 1).let { it != null && (it.isLetter() || it in "/!?") } -> {
                    at++
                    if (text[at] in "/!?") at++
                    emit(from, at, OPERATOR)
                    val name = at
                    while (at < end && (text[at].isLetterOrDigit() || text[at] in "-_:.")) at++
                    emit(name, at, KEYWORD)
                    tag = true
                }
                c == '&' -> {
                    val stop = text.indexOf(';', at)
                    if (stop in at + 2..at + 10 && (at + 1 until stop).all { text[it].isLetterOrDigit() || text[it] == '#' }) { at = stop + 1; emit(from, at, NUMBER) } else at++
                }
                else -> at++
            }
        }
        return if (tag) IN_TAG else 0
    }
}

private fun diff(text: String, sink: TokenSink): Int {
    var from = 0
    for (line in text.split('\n')) {
        val kind = when {
            line.startsWith("@@") -> KEYWORD
            line.startsWith("+++") || line.startsWith("---") || line.startsWith("diff ") || line.startsWith("index ") -> COMMENT
            line.startsWith("+") -> STRING
            line.startsWith("-") -> FUNCTION
            else -> null
        }
        if (kind != null) sink.token(from, from + line.length, kind)
        from += line.length + 1
    }
    return 0
}

/** The state is 1 inside a fence. */
private fun markdown(text: String, state: Int, sink: TokenSink): Int {
    var fenced = state == 1
    var from = 0
    for (line in text.split('\n')) {
        val words = line.trimStart()
        val start = from + line.length - words.length
        val end = from + line.length
        when {
            words.startsWith("```") || words.startsWith("~~~") -> { sink.token(start, end, OPERATOR); fenced = !fenced }
            fenced -> if (words.isNotEmpty()) sink.token(start, end, STRING)
            words.startsWith("#") && words.trimStart('#').let { it.isEmpty() || it[0] == ' ' } -> sink.token(start, end, KEYWORD)
            else -> {
                var i = start
                val mark = listMark.find(words)
                if (mark != null) { i = start + mark.value.trimEnd().length; sink.token(start, i, OPERATOR) }
                while (i < end) {
                    val close = if (text[i] == '`') text.indexOf('`', i + 1) else -1
                    val link = if (text[i] == '[') inlineLink.find(text, i)?.takeIf { it.range.first == i && it.range.last < end } else null
                    when {
                        close in i + 1 until end -> { sink.token(i, close + 1, STRING); i = close + 1 }
                        link != null -> { sink.token(i, link.range.last + 1, NAME); i = link.range.last + 1 }
                        else -> i++
                    }
                }
            }
        }
        from = end + 1
    }
    return if (fenced) 1 else 0
}

private val listMark = Regex("^(?:[-*+>]|\\d{1,9}[.)])(?: |$)")
private val inlineLink = Regex("\\[[^\\]\n]*]\\([^)\n]*\\)")
