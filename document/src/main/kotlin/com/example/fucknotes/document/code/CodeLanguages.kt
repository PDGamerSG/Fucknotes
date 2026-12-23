package com.example.fucknotes.document.code

/** What a stretch of code is. Everything else keeps the colour of the text. */
enum class CodeToken { KEYWORD, STRING, COMMENT, NUMBER, FUNCTION, OPERATOR, NAME }

/** Something with an end of its own that may be lines away: a comment, or a string over several lines. */
class Enclosed(val open: String, val close: String, val token: CodeToken, val escapes: Boolean = false)

/** How the words of a language are told apart. */
enum class Grammar { PLAIN, WORDS, SHELL, MARKUP, STYLES, SETTINGS, MARKDOWN, DIFF }

class CodeLanguage internal constructor(
    /** What documents and Markdown fences store; do not change it. */
    val id: String,
    val name: String,
    aliases: String = "",
    val grammar: Grammar = Grammar.WORDS,
    keywords: String = "",
    val lineComments: List<String> = emptyList(),
    val enclosed: List<Enclosed> = emptyList(),
    /** Marks that open a string ending on the same line. */
    val quotes: String = "\"'",
    /** `'` holds one letter, and may stand alone, as in a lifetime of Rust. */
    val letterQuote: Boolean = false,
    /** SQL and PowerShell do not care how a keyword is spelled. */
    val anyCase: Boolean = false,
    /** Characters a name may begin with besides letters: `$` in PHP, `@` for annotations. */
    val nameMarks: String = "",
) {
    val aliases: Set<String> = words(aliases)
    val keywords: Set<String> = words(keywords)

    override fun toString() = id

    private fun words(text: String) = text.split(' ', '\n').filterTo(HashSet()) { it.isNotEmpty() }
}

object CodeLanguages {
    private val slashes = listOf("//")
    private val hash = listOf("#")
    private val starred = Enclosed("/*", "*/", CodeToken.COMMENT)
    private val tripleQuoted = Enclosed("\"\"\"", "\"\"\"", CodeToken.STRING, escapes = true)

    val plain = CodeLanguage("text", "Plain text", "txt plain plaintext none nohighlight", Grammar.PLAIN)

    private const val SCRIPT_WORDS = """async await break case catch class const continue debugger default delete do else export extends finally for from
        function get if import in instanceof let new of return set static super switch this throw try typeof var void while with yield"""

    /** By name, as a menu shows them. */
    val all: List<CodeLanguage> = listOf(
        CodeLanguage("bash", "Bash", "sh shell zsh console terminal shellscript shell-session fish", Grammar.SHELL, """if then else elif fi for while until do done case esac
            in function select time return exit export local readonly declare unset source alias""", hash),
        CodeLanguage("c", "C", "h", keywords = """auto break case char const continue default do double else enum extern float for goto if inline int long register
            restrict return short signed sizeof static struct switch typedef union unsigned void volatile while bool
            #include #define #undef #if #ifdef #ifndef #else #elif #endif #pragma #error""", lineComments = slashes, enclosed = listOf(starred), letterQuote = true, nameMarks = "#"),
        CodeLanguage("csharp", "C#", "cs c# dotnet", keywords = """abstract as async await base bool break byte case catch char checked class const continue decimal default delegate do double
            else enum event explicit extern finally fixed float for foreach get goto if implicit in init int interface internal is lock long namespace new object operator out
            override params private protected public readonly record ref required return sbyte sealed set short sizeof static string struct switch this throw try typeof uint
            ulong unchecked unsafe ushort using var virtual void volatile when where while with yield""", lineComments = slashes, enclosed = listOf(starred, tripleQuoted), letterQuote = true),
        CodeLanguage("cpp", "C++", "c++ cc cxx hpp hh ino arduino", keywords = """alignas alignof auto bool break case catch char class concept const constexpr const_cast continue co_await co_return
            co_yield decltype default delete do double dynamic_cast else enum explicit export extern final float for friend goto if inline int long mutable namespace new
            noexcept operator override private protected public reinterpret_cast requires return short signed sizeof static static_cast struct switch template this throw
            try typedef typeid typename union unsigned using virtual void volatile while
            #include #define #undef #if #ifdef #ifndef #else #elif #endif #pragma #error""", lineComments = slashes, enclosed = listOf(starred), letterQuote = true, nameMarks = "#"),
        CodeLanguage("css", "CSS", "scss sass less", Grammar.STYLES, "important", enclosed = listOf(starred)),
        CodeLanguage("dart", "Dart", "flutter", keywords = """abstract as assert async await base bool break case catch class const continue covariant default deferred do double dynamic else
            enum export extends extension external factory final finally for get hide if implements import in int interface is late library mixin new on operator part required
            rethrow return sealed set show static String super switch sync this throw try typedef var void when while with yield""", lineComments = slashes,
            enclosed = listOf(starred, tripleQuoted, Enclosed("'''", "'''", CodeToken.STRING, escapes = true)), nameMarks = "@"),
        CodeLanguage("diff", "Diff", "patch", Grammar.DIFF),
        CodeLanguage("docker", "Docker", "dockerfile containerfile", Grammar.SHELL, """FROM AS RUN CMD LABEL EXPOSE ENV ADD COPY ENTRYPOINT VOLUME USER WORKDIR ARG ONBUILD STOPSIGNAL
            HEALTHCHECK SHELL""", hash),
        CodeLanguage("go", "Go", "golang", keywords = """any bool break byte case chan const continue default defer else error fallthrough float32 float64 for func go goto if import int int32
            int64 interface map package range return rune select string struct switch type uint uint32 uint64 var""", lineComments = slashes,
            enclosed = listOf(starred, Enclosed("`", "`", CodeToken.STRING)), letterQuote = true),
        CodeLanguage("html", "HTML", "htm xhtml vue svelte", Grammar.MARKUP, enclosed = listOf(Enclosed("<!--", "-->", CodeToken.COMMENT))),
        CodeLanguage("java", "Java", keywords = """abstract assert boolean break byte case catch char class const continue default do double else enum extends final finally float for goto if
            implements import instanceof int interface long native new non-sealed package permits private protected public record return sealed short static strictfp super switch
            synchronized this throw throws transient try var void volatile while yield""", lineComments = slashes, enclosed = listOf(starred, tripleQuoted), letterQuote = true, nameMarks = "@"),
        CodeLanguage("javascript", "JavaScript", "js jsx mjs cjs node", keywords = SCRIPT_WORDS, lineComments = slashes,
            enclosed = listOf(starred, Enclosed("`", "`", CodeToken.STRING, escapes = true)), nameMarks = "@"),
        CodeLanguage("json", "JSON", "json5 jsonc webmanifest", lineComments = slashes, enclosed = listOf(starred)),
        CodeLanguage("kotlin", "Kotlin", "kt kts gradle", keywords = """abstract actual annotation as break by catch class companion const constructor continue crossinline data do else enum expect
            external false final finally for fun get if import in infix init inline inner interface internal is lateinit noinline object open operator out override package
            private protected public reified return sealed set super suspend tailrec this throw try typealias val value var vararg when where while""", lineComments = slashes,
            enclosed = listOf(starred, Enclosed("\"\"\"", "\"\"\"", CodeToken.STRING)), letterQuote = true, nameMarks = "@"),
        CodeLanguage("lua", "Lua", keywords = "and break do else elseif end for function goto if in local not or repeat return then until while", lineComments = listOf("--"),
            enclosed = listOf(Enclosed("--[[", "]]", CodeToken.COMMENT), Enclosed("[[", "]]", CodeToken.STRING))),
        CodeLanguage("markdown", "Markdown", "md mdx mkd", Grammar.MARKDOWN),
        CodeLanguage("php", "PHP", "php3 phtml", keywords = """abstract and array as break callable case catch class clone const continue declare default do echo else elseif empty enum
            extends final finally fn for foreach function global goto if implements include include_once instanceof insteadof interface isset list match namespace new or print
            private protected public readonly require require_once return static switch throw trait try unset use var while xor yield""", lineComments = listOf("//", "#"),
            enclosed = listOf(starred), nameMarks = "$"),
        CodeLanguage("powershell", "PowerShell", "ps1 ps pwsh", Grammar.SHELL, """begin break catch class continue data do dynamicparam else elseif end enum exit filter finally for foreach
            from function if in param process return switch throw trap try until using while""", hash, listOf(Enclosed("<#", "#>", CodeToken.COMMENT)), anyCase = true),
        CodeLanguage("python", "Python", "py python3 py3 ipython", keywords = """and as assert async await break case class continue def del elif else except finally for from global if import in is
            lambda match nonlocal not or pass raise return self try while with yield""", lineComments = hash,
            enclosed = listOf(tripleQuoted, Enclosed("'''", "'''", CodeToken.STRING, escapes = true)), nameMarks = "@"),
        CodeLanguage("ruby", "Ruby", "rb rake gemfile", keywords = """alias and begin break case class def defined? do else elsif end ensure extend for if in include module next not or
            private protected public raise redo require rescue retry return self super then undef unless until when while yield""", lineComments = hash, nameMarks = "@$:"),
        CodeLanguage("rust", "Rust", "rs", keywords = """as async await bool break const continue crate dyn else enum extern f32 f64 fn for i32 i64 if impl in let loop match mod move mut pub ref return
            self Self static str struct super trait type u8 u32 u64 union unsafe use usize where while""", lineComments = slashes, enclosed = listOf(starred), letterQuote = true),
        CodeLanguage("sql", "SQL", "mysql postgres postgresql psql sqlite plsql", keywords = """add all alter and as asc begin between by cascade case check column commit constraint create cross database
            default delete desc distinct drop else end exists foreign from full group having if in index inner insert int integer into is join key left like limit not null
            offset on or order outer primary references returning right rollback select set table text then timestamp transaction union unique update using values varchar
            view when where with""", lineComments = listOf("--"), enclosed = listOf(starred), anyCase = true),
        CodeLanguage("swift", "Swift", keywords = """actor any as associatedtype async await break case catch class continue convenience default defer deinit do dynamic else enum extension
            fallthrough fileprivate final for func get guard if import in indirect init inout internal is isolated lazy let mutating nonisolated open operator override private
            protocol public repeat rethrows return self Self set some static struct subscript super switch throw throws try typealias var weak where while""",
            lineComments = slashes, enclosed = listOf(starred, tripleQuoted), quotes = "\"", nameMarks = "@#"),
        CodeLanguage("toml", "TOML", "ini cfg conf properties env dotenv", Grammar.SETTINGS, lineComments = listOf("#", ";")),
        CodeLanguage("typescript", "TypeScript", "ts tsx mts cts", keywords = SCRIPT_WORDS + """ abstract any as asserts boolean declare enum implements infer interface is keyof namespace never
            number object override private protected public readonly satisfies string type unknown""", lineComments = slashes,
            enclosed = listOf(starred, Enclosed("`", "`", CodeToken.STRING, escapes = true)), nameMarks = "@"),
        CodeLanguage("xml", "XML", "svg xsd xsl plist", Grammar.MARKUP, enclosed = listOf(Enclosed("<!--", "-->", CodeToken.COMMENT))),
        CodeLanguage("yaml", "YAML", "yml", Grammar.SETTINGS, lineComments = hash),
    )

    private val byWord: Map<String, CodeLanguage> = HashMap<String, CodeLanguage>().also { map ->
        for (language in all + plain) for (word in language.aliases + language.id) map[word] = language
    }

    /** By id or by any of the names a fence may use. */
    fun of(word: String?): CodeLanguage? = word?.let { byWord[it.lowercase()] }

    /** What a document stores for the word a fence or a page gives: the usual name of a language, or the word itself. */
    fun stored(word: String?): String? {
        val clean = word?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it.length <= 40 && it.all { c -> c.isLetterOrDigit() || c in "+#-_." } } ?: return null
        return byWord[clean]?.id ?: clean
    }

    /** What the reader sees for a stored word. */
    fun title(stored: String): String = of(stored)?.name ?: stored
}
