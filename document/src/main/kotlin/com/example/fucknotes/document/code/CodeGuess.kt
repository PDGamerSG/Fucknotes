package com.example.fucknotes.document.code

private class Clue(val weight: Int, pattern: String) {
    val regex = Regex(pattern, RegexOption.MULTILINE)
}

/** Enough of a block to tell its language; the rest of a long one says nothing new. */
private const val LOOKED_AT = 4000

/** A guess has to have more behind it than one weak sign. */
private const val SURE = 2

/**
 * What each language has that others do not. A weight of 3 settles it nearly alone; a weight of 1 only
 * helps. Of equals the first in this list wins, so the narrower language stands before the wider one.
 */
private val clues: List<Pair<String, List<Clue>>> = listOf(
    "bash" to listOf(
        Clue(4, "^#!.*\\b(?:ba|z|k|da|fi)?sh\\b"),
        Clue(3, "^\\s*(?:[$%] +)?(?:sudo |env )?(?:npm|npx|yarn|pnpm|bun|pip3?|brew|apt|apt-get|git|docker|docker-compose|kubectl|curl|wget|cd|mkdir|chmod|chown|ssh|scp|cargo|go (?:run|build|get|install)|node|python3?|" +
            "export|source|echo|ls|rm|cp|mv|cat|grep|sed|awk|tar|unzip|touch|systemctl|launchctl|adb|gradle|\\./[\\w./-]+|claude|codex|gh|uv|uvx|make|vercel|terraform|aws|gcloud)(?: +[^=(\\s]|\\s*$)"),
        Clue(2, "(?:^|\\s)--?[a-zA-Z][\\w-]*(?=[ =]|$)(?!.*[;{]$)"),
        Clue(2, "^\\s*(?:if \\[|fi$|done$|esac$)|; *(?:then|do)$"),
        Clue(1, "\\$\\{?[A-Z_]{2,}\\}?| && | \\| "),
        Clue(2, " \\\\$"),
    ),
    "docker" to listOf(Clue(4, "\\AFROM [\\w./:-]+(?: AS \\w+)?$"), Clue(2, "^(?:RUN|CMD|COPY|ENTRYPOINT|WORKDIR|EXPOSE) ")),
    "diff" to listOf(Clue(5, "^@@ -\\d+(?:,\\d+)? \\+\\d+"), Clue(4, "^diff --git ")),
    "html" to listOf(
        Clue(5, "<!DOCTYPE html|<html\\b"),
        Clue(3, "</(?:div|span|p|a|ul|li|body|head|script|style|table|button|h[1-6]|section|form)>"),
        Clue(1, "^\\s*<[a-z][\\w-]*(?: [^>]*)?>"),
    ),
    "xml" to listOf(Clue(6, "\\A\\s*<\\?xml\\b"), Clue(2, "^\\s*<([\\w:.-]+)(?: [^>]*)?>[^<]*</\\1>"), Clue(1, "\\bxmlns(?::\\w+)?=")),
    "php" to listOf(Clue(6, "<\\?php\\b"), Clue(2, "^\\s*\\$\\w+ *= *.*;$"), Clue(1, "\\$\\w+->\\w+")),
    "sql" to listOf(
        Clue(4, "(?i)^\\s*(?:select\\b[^;]*?\\bfrom\\b|insert +into\\b|update +\\w+ +set\\b|delete +from\\b|(?:create|alter|drop) +(?:table|index|view|database)\\b)"),
        Clue(1, "(?i)\\b(?:where|order by|group by|inner join|left join)\\b"),
    ),
    "rust" to listOf(
        Clue(3, "\\bfn \\w+.*(?:->|\\{$)|\\blet mut \\b|^\\s*use (?:std|crate)::"), Clue(3, "\\b(?:println|vec|format|panic)!\\s*[(\\[]"), Clue(2, "&(?:mut|str)\\b|^\\s*impl\\b|#\\[derive"),
    ),
    "go" to listOf(Clue(4, "^package \\w+$(?!;)"), Clue(3, "^func (?:\\([^)]*\\) )?\\w+\\("), Clue(2, "\\w+ := |\\bfmt\\.\\w+\\(|\\bif err != nil\\b")),
    "kotlin" to listOf(
        Clue(3, "\\bfun (?:<[^>]+> ?)?(?:\\w+\\.)?\\w+\\s*\\("), Clue(2, "^\\s*(?:private |internal |override |public )*va[lr] \\w+(?:: ?[\\w<>?., ]+)? *(?:=|by)[^;]*$"),
        Clue(2, "\\b(?:data|sealed) (?:class|interface)\\b|\\bcompanion object\\b|@Composable\\b|\\?\\.let\\b|\\bprintln\\("), Clue(1, "\\bwhen\\s*(?:\\(.*\\))?\\s*\\{"),
    ),
    "swift" to listOf(
        Clue(3, "\\bfunc \\w+\\s*\\(.*\\)\\s*(?:async )?(?:throws )?(?:->.*)?\\{$"), Clue(3, "^import (?:SwiftUI|UIKit|Foundation|Combine|AppKit)$|\\bguard let\\b|\\bif let \\w+"),
        Clue(2, "@(?:State|Binding|Published|main|MainActor|Observable)\\b|: some View\\b"), Clue(1, "^\\s*(?:let|var) \\w+(?:: ?[\\w\\[\\]?<>]+)? = [^;]*$"),
    ),
    "java" to listOf(
        Clue(4, "\\bpublic static void main\\b|\\bSystem\\.out\\.print"), Clue(3, "^import (?:static )?(?:java|javax|org|com)\\.[\\w.*]+;"),
        Clue(2, "^\\s*(?:public|private|protected) (?:static |final |abstract )*(?:class|interface|void|int|String|boolean|[A-Z]\\w*(?:<.*>)?) \\w+"), Clue(1, "@Override\\b"),
    ),
    "csharp" to listOf(Clue(4, "^using [A-Z][\\w.]*;|\\bConsole\\.(?:Write|Read)"), Clue(3, "^\\s*namespace [A-Z][\\w.]*\\s*[;{]?$|\\{ get; (?:private )?(?:set|init); \\}"), Clue(1, "\\bvar \\w+ = new\\b")),
    "cpp" to listOf(Clue(4, "\\bstd::\\w+|^#include <(?:iostream|vector|string|map|memory|algorithm)>|\\bcout *<<"), Clue(3, "\\btemplate *<|\\busing namespace \\w+;"), Clue(1, "^#include\\b|\\bint main\\(")),
    "c" to listOf(Clue(3, "^#include [<\"][\\w./]+\\.h[>\"]"), Clue(2, "\\bint main\\(|\\bprintf\\(\"|\\bmalloc\\(|^#define \\w+")),
    "dart" to listOf(Clue(4, "^import 'package:[\\w/]+\\.dart';"), Clue(3, "\\bWidget build\\(BuildContext\\b|\\bextends State(?:less|ful)Widget\\b|^void main\\(\\) (?:async )?(?:\\{|=>)")),
    "typescript" to listOf(
        Clue(3, "^\\s*(?:export )?(?:interface \\w+(?: extends .*)? \\{|type \\w+(?:<.*>)? = )"), Clue(3, "\\b(?:const|let|function|private|public|readonly)\\b.*[\\w)]\\??: ?(?:string|number|boolean|void|any|unknown|Promise<|Record<)"),
        Clue(2, "\\bas const\\b|\\bimport type\\b"), Clue(1, "\\b(?:const|let) \\w+|=> "),
    ),
    "javascript" to listOf(
        Clue(3, "\\bconsole\\.(?:log|error|warn)\\(|\\bdocument\\.\\w+\\(|\\brequire\\(['\"]|\\bmodule\\.exports\\b"), Clue(2, "\\b(?:const|let) (?:\\w+|\\{[^}]*\\}|\\[[^\\]]*\\]) = |=> ?[{(\\w]|\\bfunction\\b ?\\w*\\("),
        Clue(3, "^import .* from ['\"].*['\"];?$|^export (?:default|const|function|async)\\b"), Clue(1, "\\bvar \\w+ = |===|\\bawait \\w"),
    ),
    "python" to listOf(
        Clue(4, "^\\s*(?:async )?def \\w+\\(.*\\)(?: *->.*)?:"), Clue(3, "^(?:from [\\w.]+ import \\w|import \\w+(?: as \\w+)?(?:, \\w+)*$)|^if __name__ =="),
        Clue(2, "^\\s*(?:elif .*|else|try|except.*|for \\w+ in .*|while .*|if .*|with .* as \\w+|class \\w+(?:\\(.*\\))?):$"), Clue(2, "^\\s*print\\((?!.*;$)"),
    ),
    "ruby" to listOf(Clue(3, "^\\s*def \\w+[?!]?(?:\\(.*\\))?$|^require ['\"]|\\.each do \\|"), Clue(1, "^\\s*(?:end|puts .*)$")),
    "powershell" to listOf(Clue(4, "\\b(?:Get|Set|New|Remove|Write|Start|Stop|Invoke|Import|Install)-[A-Z]\\w+"), Clue(2, "^\\s*\\$\\w+ = [^;]*$|\\s-eq\\s")),
    "lua" to listOf(Clue(3, "^\\s*local (?:function )?\\w+"), Clue(1, "\\bthen$|^\\s*end$|\\.\\.")),
    "css" to listOf(
        Clue(3, "^\\s*[.#@:]?[\\w-][^{};\\n]*\\{\\s*(?:[^{}]*?[;\\s])?[\\w-]+\\s*:\\s*[^;{}]+;"), Clue(2, "^\\s*(?:color|margin|padding|display|font-size|background|width|height|border)(?:-\\w+)?\\s*:[^;]+;"), Clue(3, "^@(?:media|import|keyframes)\\b"),
    ),
    "toml" to listOf(Clue(3, "^\\[{1,2}[\\w.\" -]+\\]{1,2}$(?=[\\s\\S]*^[\\w.\"-]+ *=)"), Clue(2, "\\A(?:\\s*(?:#.*)?\\n)*[A-Z][A-Z0-9_]+=\\S*$(?!\\n\\s*\\w+ )")),
    "yaml" to listOf(Clue(3, "\\A---$"), Clue(3, "^[\\w-]+:(?: *[^\\s{;][^{;]*)?\\n+(?: *- |  +)[\\w\"'-]+"), Clue(2, "\\A(?:\\s*#.*\\n)*[\\w-]+: [^{;]*\\n[\\w-]+:")),
    "markdown" to listOf(Clue(3, "^#{1,6} \\S.*\\n\\n?(?:[^#\\n]|#{2,6} )(?=[\\s\\S]*^(?:#{1,6} |[-*] |```))"), Clue(2, "\\[[^\\]\\n]+\\]\\(https?://"), Clue(2, "^```")),
)

/** The language [text] seems to be in, or null when nothing speaks for one. */
fun CodeLanguages.guess(text: String): CodeLanguage? {
    val start = if (text.length > LOOKED_AT) text.substring(0, text.lastIndexOf('\n', LOOKED_AT).let { if (it > 0) it else LOOKED_AT }) else text
    val first = start.firstOrNull { !it.isWhitespace() } ?: return null
    if ((first == '{' || first == '[') && json.containsMatchIn(start)) return of("json")
    var best: String? = null
    var most = SURE - 1
    for ((id, signs) in clues) {
        val score = signs.sumOf { if (it.regex.containsMatchIn(start)) it.weight else 0 }
        if (score > most) { best = id; most = score }
    }
    return of(best)
}

private val json = Regex("\\A\\s*(?:\\{\\s*\"[^\"\\n]*\"\\s*:|\\[\\s*(?:\\{\\s*\"[^\"\\n]*\"\\s*:|[\"\\d\\[]))")
