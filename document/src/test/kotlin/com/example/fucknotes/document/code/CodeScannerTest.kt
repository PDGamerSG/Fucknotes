package com.example.fucknotes.document.code

import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.TableBlock
import com.example.fucknotes.document.TableCell
import com.example.fucknotes.document.TableRow
import com.example.fucknotes.document.code.CodeToken.*
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class CodeScannerTest {
    /** The coloured words of [lines], read one after the other as a block is. */
    private fun tokens(language: String, vararg lines: String): List<Pair<CodeToken, String>> {
        val out = ArrayList<Pair<CodeToken, String>>()
        var state = 0
        for (line in lines) state = CodeLanguages.of(language)!!.scan(line, state) { a, b, kind -> out += kind to line.substring(a, b) }
        return out
    }

    @Test fun wordsOfALanguage() {
        assertEquals(listOf(KEYWORD to "val", OPERATOR to "=", FUNCTION to "listOf", NUMBER to "1.5f", STRING to "\"a\\\"b\"", COMMENT to "// done"),
            tokens("kotlin", "val x = listOf(1.5f, \"a\\\"b\") // done"))
        assertEquals(listOf(KEYWORD to "SELECT", KEYWORD to "from", STRING to "'it'"), tokens("sql", "SELECT a from b, 'it'"))
        assertEquals(listOf(NUMBER to "1", NUMBER to "2"), tokens("kotlin", "1..2").filter { it.first == NUMBER })
        assertEquals(listOf(NAME to "@Test", KEYWORD to "fun", FUNCTION to "a"), tokens("kotlin", "@Test fun a()"))
        assertEquals(listOf(KEYWORD to "#include"), tokens("c", "#include \"x.h\"").take(1))
    }

    @Test fun commandsLookLikeInATerminal() {
        assertEquals(listOf(OPERATOR to "-X", STRING to "\"http://a//b\"", OPERATOR to "|", OPERATOR to "--raw", COMMENT to "# it's"),
            tokens("bash", "curl -X POST \"http://a//b\" | jq --raw x#y # it's"))
        assertEquals(listOf(KEYWORD to "export", NAME to "KEY", STRING to "'v'", OPERATOR to "&&", NAME to "\$KEY", NAME to "\${KEY}"),
            tokens("sh", "export KEY='v' && echo \$KEY \${KEY}"))
        assertEquals(emptyList<Any>(), tokens("bash", "echo it's"))
    }

    @Test fun whatStaysOpenGoesOnInTheNextLine() {
        assertEquals(listOf(COMMENT to "/* a", COMMENT to "b", COMMENT to "c */", KEYWORD to "val"), tokens("kotlin", "/* a", "b", "c */ val"))
        assertEquals(listOf(STRING to "\"\"\"doc", STRING to "if", STRING to "\"\"\"", KEYWORD to "pass"), tokens("python", "\"\"\"doc", "if", "\"\"\"", "pass"))
        assertEquals(listOf(OPERATOR to "<", KEYWORD to "a", NAME to "href", OPERATOR to "=", STRING to "'x'", OPERATOR to ">"), tokens("html", "<a", "href='x'>b"))
        // A string without an end takes only its own line.
        assertEquals(listOf(STRING to "\"a", KEYWORD to "val"), tokens("kotlin", "\"a", "val"))
    }

    @Test fun lettersAndLifetimes() {
        assertEquals(listOf(STRING to "'a'", STRING to "'\\n'"), tokens("rust", "'a' '\\n'"))
        assertEquals(listOf(OPERATOR to "&", KEYWORD to "str"), tokens("rust", "&'a str"))
    }

    @Test fun keysOfData() {
        assertEquals(listOf(NAME to "\"a\"", STRING to "\"b\"", NAME to "\"c\"", NUMBER to "true"), tokens("json", "{\"a\": \"b\", \"c\" : true}"))
        assertEquals(listOf(NAME to "name", OPERATOR to "-", NAME to "uses", COMMENT to "# x"), tokens("yaml", "name: Build", "  - uses: a/b@v1 # x"))
        assertEquals(listOf(KEYWORD to "[a.b]", NAME to "key", OPERATOR to "=", NUMBER to "3"), tokens("toml", "[a.b]", "key = 3"))
        assertEquals(listOf(FUNCTION to ".a", NAME to "color", NUMBER to "#fff", NAME to "width", NUMBER to "10px"), tokens("css", ".a {", "color: #fff; width: 10px }"))
    }

    /** Whatever stands in a line, parts come in order, inside it, and reading ends. */
    @Test fun nothingBreaksTheScanner() {
        val random = Random(7)
        val bits = listOf("\"", "'", "`", "\"\"\"", "'''", "/*", "*/", "<!--", "-->", "<a ", ">", "&amp;", "&", "#", "//", "--", "--[[", "\\", "\n", " ", "\t", "a", "if", "0x1", "1e-", "$", "\${", "}", "{", "[", "]", ":", "=", "!", "@", ".", "\uD83D\uDE00", "ü", "\uFFFC", ";", "|", "<#")
        for (language in CodeLanguages.all + CodeLanguages.plain) repeat(400) {
            var state = 0
            repeat(4) {
                val line = (0..random.nextInt(14)).joinToString("") { bits.random(random) }
                var last = 0
                state = language.scan(line, state) { a, b, _ ->
                    assertTrue("$language: $line at $a", a >= last && b > a && b <= line.length)
                    last = b
                }
                CodeLanguages.guess(line)
            }
        }
    }

    @Test fun namesOfLanguages() {
        assertEquals("kotlin", CodeLanguages.stored(" KT "))
        assertEquals("brainfuck", CodeLanguages.stored("Brainfuck"))
        assertNull(CodeLanguages.stored(""))
        assertNull(CodeLanguages.stored("{.x y}"))
        assertEquals("C#", CodeLanguages.title("csharp"))
        assertEquals(CodeLanguages.all.map { it.name.lowercase() }, CodeLanguages.all.map { it.name.lowercase() }.sorted())
        val words = CodeLanguages.all.flatMap { it.aliases + it.id }
        assertEquals("a word names two languages", words.size, words.toSet().size)
    }

    @Test fun theLanguageIsWorkedOut() {
        val samples = mapOf(
            "bash" to listOf("npm install -g claude\ncd ~/code", "curl -fsSL https://x.sh | bash", "git clone https://github.com/a/b.git", "brew install cliproxyapi", "docker run -it --rm \\\n  -p 8080:80 nginx",
                "export ANTHROPIC_BASE_URL=\"http://127.0.0.1:8317\"\nclaude --model x"),
            "python" to listOf("def a(x):\n    return x", "import os\nprint(os.name)", "for i in range(3):\n    print(i)"),
            "kotlin" to listOf("fun main() {\n    println(\"a\")\n}", "data class A(val b: Int)"),
            "java" to listOf("public class A {\n  public static void main(String[] a) {\n    System.out.println(\"x\");\n  }\n}"),
            "javascript" to listOf("const a = () => 3;\nconsole.log(a())", "import x from 'y';", "function a() { return 1 }"),
            "typescript" to listOf("interface A {\n  b: string;\n}", "const a: number = 3;"),
            "json" to listOf("{\"a\": 1}", "[\n  {\"a\": 1}\n]"),
            "html" to listOf("<!DOCTYPE html>\n<html></html>", "<div class=\"a\">b</div>"),
            "css" to listOf(".a {\n  color: red;\n}", "body { margin: 0; }"),
            "sql" to listOf("SELECT * FROM a WHERE b = 1;", "create table a (id int)"),
            "go" to listOf("package main\n\nfunc main() {\n}"),
            "rust" to listOf("fn main() {\n    println!(\"a\");\n}"),
            "swift" to listOf("import SwiftUI\n\nstruct A: View {\n    var body: some View { Text(\"a\") }\n}"),
            "c" to listOf("#include <stdio.h>\n\nint main(void) {\n  printf(\"a\");\n}"),
            "cpp" to listOf("#include <iostream>\n\nint main() {\n  std::cout << 1;\n}"),
            "csharp" to listOf("using System;\n\nnamespace A;\nConsole.WriteLine(1);"),
            "php" to listOf("<?php\necho 1;"),
            "yaml" to listOf("name: Build\non:\n  push:\n    branches: [main]"),
            "toml" to listOf("[package]\nname = \"a\""),
            "diff" to listOf("@@ -1,2 +1,2 @@\n-a\n+b"),
            "docker" to listOf("FROM node:20\nWORKDIR /app\nRUN npm ci"),
            "xml" to listOf("<?xml version=\"1.0\"?>\n<a/>"),
            "powershell" to listOf("Get-ChildItem -Path C:\\ | Where-Object { \$_.Length -gt 1 }"),
        )
        for ((id, texts) in samples) for (text in texts) assertEquals(text, id, CodeLanguages.guess(text)?.id)
        for (text in listOf("", "   ", "hello world", "Dear Ann,\n\nthank you for the letter. See you on Monday.", "a", "x = 3", "┌──┐\n└──┘"))
            assertNull(text, CodeLanguages.guess(text))
    }

    @Test fun aBookReadsOnlyWhatChanged() {
        fun line(text: String, code: String? = null) = Paragraph(text = text, format = ParagraphFormat("Code", code = code))
        val first = listOf(line("/* a", "kotlin"), line("b */", "kotlin"), line("echo", "bash"))
        val cell = line("1", "json")
        val document = RichDocument(blocks = first + Paragraph(text = "x") + TableBlock(columns = listOf(10f), rows = listOf(TableRow(listOf(TableCell(blocks = listOf(cell)))))) + line("just words"))
        val book = CodeBook()
        val read = book.read(document)
        assertEquals(CodeLine(CodeLanguages.of("kt")!!, 0), read[first[0].id])
        assertEquals(1, read[first[1].id]!!.state)
        assertEquals("bash", read[first[2].id]!!.language.id)
        assertEquals("json", read[cell.id]!!.language.id)
        assertEquals(4, read.size)
        val again = book.read(document.copy(blocks = document.blocks.mapIndexed { i, b -> if (i == 0) (b as Paragraph).copy(text = "a") else b }))
        assertEquals(0, again[first[1].id]!!.state)
        assertSame(read[cell.id], again[cell.id])
    }
}
