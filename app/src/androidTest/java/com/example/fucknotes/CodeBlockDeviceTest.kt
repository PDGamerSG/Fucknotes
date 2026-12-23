package com.example.fucknotes

import com.example.fucknotes.document.Paragraph
import com.example.fucknotes.document.ParagraphFormat
import com.example.fucknotes.document.RichDocument
import com.example.fucknotes.document.code.CodeLanguages
import com.example.fucknotes.document.code.guess
import com.example.fucknotes.document.formats.Docx
import com.example.fucknotes.document.formats.HtmlDocument
import com.example.fucknotes.document.formats.MarkdownDocument
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Android reads patterns with ICU, which refuses some that desktop Java takes. Here every one is used. */
class CodeBlockDeviceTest {
    @Test fun languagesAreWorkedOutAsOnTheDesktop() {
        val samples = mapOf(
            "bash" to "npm install -g claude\ncd ~/code", "python" to "def a(x):\n    return x", "kotlin" to "fun main() {\n    println(\"a\")\n}",
            "java" to "public class A {\n  public static void main(String[] a) {\n    System.out.println(\"x\");\n  }\n}", "javascript" to "const a = () => 3;\nconsole.log(a())",
            "typescript" to "interface A {\n  b: string;\n}", "json" to "[\n  {\"a\": 1}\n]", "html" to "<div class=\"a\">b</div>", "css" to "body { margin: 0; }",
            "sql" to "SELECT * FROM a WHERE b = 1;", "go" to "package main\n\nfunc main() {\n}", "rust" to "fn main() {\n    println!(\"a\");\n}",
            "c" to "#include <stdio.h>\n\nint main(void) {\n  printf(\"a\");\n}", "cpp" to "#include <iostream>\n\nint main() {\n  std::cout << 1;\n}",
            "csharp" to "using System;\n\nnamespace A;\nConsole.WriteLine(1);", "php" to "<?php\necho 1;", "yaml" to "name: Build\non:\n  push:\n    branches: [main]",
            "toml" to "[package]\nname = \"a\"", "diff" to "@@ -1,2 +1,2 @@\n-a\n+b", "docker" to "FROM node:20\nWORKDIR /app\nRUN npm ci", "xml" to "<?xml version=\"1.0\"?>\n<a/>",
        )
        for ((id, text) in samples) assertEquals(text, id, CodeLanguages.guess(text)?.id)
        assertNull(CodeLanguages.guess("Dear Ann,\n\nthank you for the letter. See you on Monday."))
    }

    @Test fun everyLanguageIsColouredAndEveryFileKeepsIt() {
        val text = "- [a](b) `c` # d\n/* \"e\" */ 1.5e3 @f \$g --h <i j=\"k\"> 'l'"
        val document = RichDocument(blocks = CodeLanguages.all.flatMap { language -> text.lines().map { Paragraph(text = it, format = ParagraphFormat("Code", code = language.id)) } })
        // Writing works out the colours of every line.
        fun lines(from: RichDocument) = from.blocks.map { it as Paragraph }.map { Triple(it.text, it.format.code, it.spans) }
        val word = ByteArrayOutputStream().also { Docx.write(document, "T", "A", { null }, it) }.toByteArray()
        assertEquals(lines(document), lines(Docx.read(ByteArrayInputStream(word)).document))
        assertEquals(lines(document), lines(HtmlDocument.read(HtmlDocument.write(document)).document))
        assertEquals(lines(document), lines(MarkdownDocument.read(MarkdownDocument.write(document)).document))
    }
}
