package com.example.fucknotes.document.formats.html

/** A piece of a web page: an element, or text when [tag] is blank. */
internal class HtmlNode(val tag: String, val attributes: Map<String, String> = emptyMap(), val text: String = "") {
    val children = ArrayList<HtmlNode>()

    fun attr(name: String): String? = attributes[name]
    val classes: List<String> get() = attributes["class"]?.split(' ', '\n', '\t')?.filter { it.isNotEmpty() }.orEmpty()

    fun descendants(): Sequence<HtmlNode> = sequence {
        for (child in children) {
            yield(child)
            yieldAll(child.descendants())
        }
    }

    fun plainText(): String = if (tag.isEmpty()) text else buildString { for (node in descendants()) append(node.text) }
}

/**
 * A forgiving reader for the HTML that browsers, mail and word processors hand out. It never fails:
 * what makes no sense is text or nothing. Scripts are dropped before anything looks at them.
 */
internal class HtmlTree private constructor(private val source: String) {
    private var at = 0
    private val root = HtmlNode("#root")
    private val open = arrayListOf(root)
    private var nodes = 0

    private fun parse(): HtmlNode {
        val text = StringBuilder()
        fun flush() { if (text.length > 0) { add(HtmlNode("", text = text.toString())); text.setLength(0) } }
        while (at < source.length && nodes < MAX_NODES) {
            val c = source[at]
            if (c == '<' && at + 1 < source.length) {
                val next = source[at + 1]
                when {
                    source.startsWith("<!--", at) -> { flush(); at = after("-->", at + 4) }
                    next == '!' || next == '?' -> { flush(); at = after(">", at + 2) }
                    next == '/' -> { flush(); close() }
                    next.isLetter() -> { flush(); start() }
                    else -> { text.append(c); at++ }
                }
            } else if (c == '&') {
                at = HtmlEntities.decode(source, at, text)
            } else {
                text.append(c)
                at++
            }
        }
        flush()
        return root
    }

    private fun after(end: String, from: Int): Int = source.indexOf(end, from).let { if (it < 0) source.length else it + end.length }

    private fun add(node: HtmlNode) {
        nodes++
        val parent = open.last()
        // What stands in a table but in no cell is shown before the table, as browsers do.
        val stray = parent.tag in ROW_HOLDERS && if (node.tag.isEmpty()) node.text.isNotBlank() else node.tag !in IN_TABLES
        val table = if (stray) open.indexOfLast { it.tag == "table" } else -1
        if (table > 0) open[table - 1].children.let { it.add(it.lastIndexOf(open[table]), node) } else parent.children += node
    }

    private fun name(): String {
        val from = at
        while (at < source.length && !source[at].isWhitespace() && source[at] != '>' && source[at] != '/') at++
        return source.substring(from, at).lowercase()
    }

    private fun close() {
        at += 2
        val tag = name()
        at = after(">", at)
        val from = open.indexOfLast { it.tag == tag }
        if (from <= 0) return
        // A stray end tag inside a cell must not close the table around it.
        if (tag !in TABLE_PARTS && (from + 1..open.lastIndex).any { open[it].tag in CELLS }) return
        while (open.size > from) open.removeAt(open.lastIndex)
    }

    private fun start() {
        at++
        val tag = name()
        val attributes = LinkedHashMap<String, String>()
        while (at < source.length) {
            while (at < source.length && (source[at].isWhitespace() || source[at] == '/')) at++
            if (at >= source.length || source[at] == '>') break
            val from = at
            while (at < source.length && !source[at].isWhitespace() && source[at] != '=' && source[at] != '>' && source[at] != '/') at++
            if (at == from) { at++; continue }
            val key = source.substring(from, at).lowercase()
            while (at < source.length && source[at].isWhitespace()) at++
            var value = ""
            if (at < source.length && source[at] == '=') {
                at++
                while (at < source.length && source[at].isWhitespace()) at++
                val quote = source.getOrNull(at)
                val start: Int
                if (quote == '"' || quote == '\'') {
                    start = at + 1
                    at = source.indexOf(quote, start).let { if (it < 0) source.length else it }
                    value = source.substring(start, at)
                    at = minOf(at + 1, source.length)
                } else {
                    start = at
                    while (at < source.length && !source[at].isWhitespace() && source[at] != '>') at++
                    value = source.substring(start, at)
                }
            }
            if (key !in attributes) attributes[key] = HtmlEntities.decode(value)
        }
        at = minOf(at + 1, source.length)

        if (tag in RAW) {
            val end = source.indexOf("</$tag", at, ignoreCase = true).let { if (it < 0) source.length else it }
            val content = source.substring(at, end)
            at = if (end == source.length) end else after(">", end)
            if (tag == "style" || tag == "title" || tag == "script" && attributes["type"].orEmpty().startsWith("math/tex")) {
                add(HtmlNode(tag, attributes, if (tag == "title") HtmlEntities.decode(content) else content))
            }
            return
        }
        impliedEnds(tag)
        if (tag in TABLE_PARTS && tag != "table") backToRows(tag)
        val node = HtmlNode(tag, attributes)
        add(node)
        // Beyond any sane depth elements become siblings: nobody's recursion may run out.
        if (tag !in VOID && open.size < MAX_DEPTH) open += node
    }

    /** Ends what was left open between the table and its next row or cell. */
    private fun backToRows(tag: String) {
        val table = open.indexOfLast { it.tag == "table" }
        if (table < 0) return
        val cell = tag in CELLS
        while (open.size > table + 1 && (open.last().tag !in ROW_HOLDERS || !cell && open.last().tag == "tr")) open.removeAt(open.lastIndex)
        if (cell && open.last().tag != "tr" && open.size < MAX_DEPTH) HtmlNode("tr").let { add(it); open += it }
    }

    /** Tags whose end HTML lets a writer leave out. */
    private fun impliedEnds(tag: String) {
        fun closeNearest(tags: Set<String>, stopAt: Set<String>) {
            for (i in open.lastIndex downTo 1) {
                if (open[i].tag in stopAt) return
                if (open[i].tag in tags) { while (open.size > i) open.removeAt(open.lastIndex); return }
            }
        }
        when (tag) {
            "li" -> closeNearest(setOf("li"), setOf("ul", "ol", "menu", "td", "th"))
            "dt", "dd" -> closeNearest(setOf("dt", "dd"), setOf("dl", "td", "th"))
            "td", "th" -> closeNearest(CELLS, setOf("tr", "table"))
            "tr" -> closeNearest(setOf("tr"), setOf("table"))
            "tbody", "thead", "tfoot" -> closeNearest(setOf("tbody", "thead", "tfoot"), setOf("table"))
            in CLOSES_P -> closeNearest(setOf("p"), setOf("table", "td", "th", "li", "div", "blockquote", "button"))
        }
    }

    companion object {
        private const val MAX_DEPTH = 180
        private const val MAX_NODES = 3_000_000
        private val CELLS = setOf("td", "th")
        private val ROW_HOLDERS = setOf("table", "tr", "tbody", "thead", "tfoot")
        private val IN_TABLES = setOf("tr", "td", "th", "tbody", "thead", "tfoot", "caption", "colgroup", "col", "style", "script", "form", "input")
        private val TABLE_PARTS = setOf("table", "tr", "td", "th", "tbody", "thead", "tfoot")
        private val RAW = setOf("script", "style", "title", "textarea", "xmp", "noscript", "iframe", "object", "template")
        private val VOID = setOf("br", "hr", "img", "input", "meta", "link", "col", "area", "base", "embed", "source", "track", "wbr", "param")
        private val CLOSES_P = setOf("p", "div", "ul", "ol", "table", "h1", "h2", "h3", "h4", "h5", "h6", "blockquote", "pre", "hr", "section",
            "article", "header", "footer", "main", "aside", "nav", "figure", "address", "dl", "form", "fieldset", "center", "details")

        fun parse(html: String): HtmlNode = HtmlTree(html).parse()
    }
}

internal object HtmlEntities {
    private val named: Map<String, Int> = """
        amp 38 lt 60 gt 62 quot 34 apos 39 nbsp 160 iexcl 161 cent 162 pound 163 curren 164 yen 165 brvbar 166 sect 167 uml 168 copy 169 ordf 170 laquo 171
        not 172 shy 173 reg 174 macr 175 deg 176 plusmn 177 sup2 178 sup3 179 acute 180 micro 181 para 182 middot 183 cedil 184 sup1 185 ordm 186 raquo 187
        frac14 188 frac12 189 frac34 190 iquest 191 Agrave 192 Aacute 193 Acirc 194 Atilde 195 Auml 196 Aring 197 AElig 198 Ccedil 199 Egrave 200 Eacute 201
        Ecirc 202 Euml 203 Igrave 204 Iacute 205 Icirc 206 Iuml 207 ETH 208 Ntilde 209 Ograve 210 Oacute 211 Ocirc 212 Otilde 213 Ouml 214 times 215 Oslash 216
        Ugrave 217 Uacute 218 Ucirc 219 Uuml 220 Yacute 221 THORN 222 szlig 223 agrave 224 aacute 225 acirc 226 atilde 227 auml 228 aring 229 aelig 230 ccedil 231
        egrave 232 eacute 233 ecirc 234 euml 235 igrave 236 iacute 237 icirc 238 iuml 239 eth 240 ntilde 241 ograve 242 oacute 243 ocirc 244 otilde 245 ouml 246
        divide 247 oslash 248 ugrave 249 uacute 250 ucirc 251 uuml 252 yacute 253 thorn 254 yuml 255 OElig 338 oelig 339 Scaron 352 scaron 353 Yuml 376 fnof 402
        circ 710 tilde 732 Alpha 913 Beta 914 Gamma 915 Delta 916 Epsilon 917 Zeta 918 Eta 919 Theta 920 Iota 921 Kappa 922 Lambda 923 Mu 924 Nu 925 Xi 926
        Omicron 927 Pi 928 Rho 929 Sigma 931 Tau 932 Upsilon 933 Phi 934 Chi 935 Psi 936 Omega 937 alpha 945 beta 946 gamma 947 delta 948 epsilon 949 zeta 950
        eta 951 theta 952 iota 953 kappa 954 lambda 955 mu 956 nu 957 xi 958 omicron 959 pi 960 rho 961 sigmaf 962 sigma 963 tau 964 upsilon 965 phi 966 chi 967
        psi 968 omega 969 thetasym 977 upsih 978 piv 982 ensp 8194 emsp 8195 thinsp 8201 zwnj 8204 zwj 8205 lrm 8206 rlm 8207 ndash 8211 mdash 8212 lsquo 8216
        rsquo 8217 sbquo 8218 ldquo 8220 rdquo 8221 bdquo 8222 dagger 8224 Dagger 8225 bull 8226 hellip 8230 permil 8240 prime 8242 Prime 8243 lsaquo 8249
        rsaquo 8250 oline 8254 frasl 8260 euro 8364 trade 8482 larr 8592 uarr 8593 rarr 8594 darr 8595 harr 8596 crarr 8629 lArr 8656 uArr 8657 rArr 8658
        dArr 8659 hArr 8660 forall 8704 part 8706 exist 8707 empty 8709 nabla 8711 isin 8712 notin 8713 ni 8715 prod 8719 sum 8721 minus 8722 lowast 8727
        radic 8730 prop 8733 infin 8734 ang 8736 and 8743 or 8744 cap 8745 cup 8746 int 8747 there4 8756 sim 8764 cong 8773 asymp 8776 ne 8800 equiv 8801
        le 8804 ge 8805 sub 8834 sup 8835 nsub 8836 sube 8838 supe 8839 oplus 8853 otimes 8855 perp 8869 sdot 8901 lceil 8968 rceil 8969 lfloor 8970
        rfloor 8971 loz 9674 spades 9824 clubs 9827 hearts 9829 diams 9830 check 10003 NewLine 10 Tab 9 num 35 dollar 36 percnt 37 lpar 40 rpar 41 ast 42
        plus 43 comma 44 period 46 sol 47 colon 58 semi 59 equals 61 quest 63 commat 64 lbrack 91 lsqb 91 bsol 92 rbrack 93 rsqb 93 Hat 94 lowbar 95 grave 96
        lbrace 123 lcub 123 vert 124 verbar 124 rbrace 125 rcub 125
    """.trim().split(' ', '\n').filter { it.isNotBlank() }.chunked(2).associate { it[0] to it[1].toInt() }

    /** What Windows programs mean by codes that are control characters elsewhere. */
    private const val WINDOWS = "€\u0081‚ƒ„…†‡ˆ‰Š‹Œ\u008DŽ\u008F\u0090‘’“”•–—˜™š›œ\u009DžŸ"

    /** Appends what the reference at [at] stands for, or the ampersand itself, and returns where to go on. */
    fun decode(source: CharSequence, at: Int, into: StringBuilder): Int {
        var end = at + 1
        while (end < source.length && end - at < 34 && (source[end].isLetterOrDigit() || source[end] == '#')) end++
        val name = source.subSequence(at + 1, end).toString()
        val code = when {
            name.startsWith("#x") || name.startsWith("#X") -> name.drop(2).toIntOrNull(16)
            name.startsWith("#") -> name.drop(1).toIntOrNull()
            // Without the semicolon only the oldest names count, or "&section=2" in an address would break.
            end < source.length && source[end] == ';' || name in OLD -> named[name]
            else -> null
        }
        if (code == null) { into.append('&'); return at + 1 }
        when {
            code in 0x80..0x9F -> into.append(WINDOWS[code - 0x80])
            code == 0 || code > 0x10FFFF || code in 0xD800..0xDFFF -> into.append('\uFFFD')
            else -> into.appendCodePoint(code)
        }
        return if (end < source.length && source[end] == ';') end + 1 else end
    }

    fun decode(text: String): String {
        if (text.indexOf('&') < 0) return text
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) if (text[i] == '&') i = decode(text, i, out) else out.append(text[i++])
        return out.toString()
    }

    private val OLD = setOf("amp", "lt", "gt", "quot", "nbsp")
}
