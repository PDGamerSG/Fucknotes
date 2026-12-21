package com.example.fucknotes.document.formats

import com.example.fucknotes.document.formats.DocxFixtures.file
import com.example.fucknotes.document.formats.DocxFixtures.p
import com.example.fucknotes.document.formats.DocxFixtures.texts
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

class DocxHostileTest {
    private fun refused(bytes: ByteArray): String = assertThrows(UnreadableFile::class.java) { Docx.read(ByteArrayInputStream(bytes)) }.message!!

    @Test fun otherFilesAreRefusedWithASentence() {
        assertEquals("This is not a Word document (.docx).", refused(ByteArray(0)))
        assertEquals("This is not a Word document (.docx).", refused("plain text".toByteArray()))
        assertEquals("This is not a Word document (.docx).", refused(zip("a.txt" to "x")))
        assertTrue(refused(byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte()) + ByteArray(600)).startsWith("This is an older Word file"))
    }

    @Test fun outsideEntitiesAreNeverRead() {
        val secret = File.createTempFile("secret", ".txt").apply { writeText("SECRET"); deleteOnExit() }
        val xml = "<!DOCTYPE x [<!ENTITY e SYSTEM \"${secret.toURI()}\">]><w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body><w:p><w:r><w:t>&e;</w:t></w:r></w:p></w:body></w:document>"
        refused(zip("word/document.xml" to xml))
    }

    @Test fun entityBombsAreRefused() {
        val lines = (1..12).joinToString("") { "<!ENTITY a$it \"${"&a${it - 1};".repeat(10)}\">" }
        refused(zip("word/document.xml" to "<!DOCTYPE x [<!ENTITY a0 \"ha\">$lines]><x>&a12;</x>"))
    }

    @Test(timeout = 60_000) fun aZipBombStopsEarly() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("word/document.xml"))
            zip.write("<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body><w:p><w:r><w:t>".toByteArray())
            val block = ByteArray(1024 * 1024) { 'a'.code.toByte() }
            repeat(200) { zip.write(block) }
        }
        assertEquals("This document is too large to open.", refused(out.toByteArray()))
    }

    @Test fun deepNestingIsRefused() {
        assertEquals("This file is too complex to open.", refused(file("<w:sdt><w:sdtContent>".repeat(3000) + "</w:sdtContent></w:sdt>".repeat(3000))))
    }

    @Test fun targetsOutsideTheFileFindNothing() {
        val body = "<w:p><w:r><w:t>ok</w:t><w:drawing><wp:inline><a:graphic><a:graphicData><pic:pic><pic:blipFill><a:blip r:embed=\"i\"/></pic:blipFill></pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>"
        val read = file(body, rels = listOf("i image ../../../../../../etc/passwd")).readDocx()
        assertEquals(listOf("ok"), read.texts)
        assertEquals(listOf("A picture is missing from the file."), read.warnings)
    }

    @Test fun aFileCutShortGivesWhatItHas() {
        val whole = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>" + (1..50).joinToString("") { p("line $it") }
        val read = zip("word/document.xml" to whole.dropLast(20)).readDocx()
        assertEquals("line 1", read.texts.first())
        assertTrue(read.texts.size >= 49)
        assertEquals(listOf("The file is damaged. What could be read of it is here."), read.warnings)
    }

    @Test fun loopsInStylesAndNonsenseNumbersDoNoHarm() {
        val styles = "<w:styles><w:style w:type=\"paragraph\" w:styleId=\"A\"><w:name w:val=\"A\"/><w:basedOn w:val=\"B\"/></w:style><w:style w:type=\"paragraph\" w:styleId=\"B\"><w:name w:val=\"B\"/><w:basedOn w:val=\"A\"/></w:style></w:styles>"
        val body = p("x", "<w:pStyle w:val=\"A\"/><w:numPr><w:ilvl w:val=\"99\"/><w:numId w:val=\"7\"/></w:numPr><w:spacing w:line=\"NaN\" w:after=\"1e40\"/><w:ind w:left=\"-99999999999\"/>", "<w:sz w:val=\"-4\"/><w:color w:val=\"zzz\"/>") +
            "<w:tbl><w:tblGrid><w:gridCol w:w=\"-5\"/></w:tblGrid><w:tr><w:tc><w:tcPr><w:gridSpan w:val=\"2147483647\"/><w:vMerge/></w:tcPr></w:tc></w:tr><w:tr/></w:tbl><w:sectPr><w:pgSz w:w=\"1\" w:h=\"9999999\"/><w:pgMar w:left=\"99999\"/></w:sectPr>"
        val read = file(body, "styles.xml" to styles).readDocx()
        assertEquals("x", read.texts.first())
        assertTrue(read.document.setup.contentWidth > 0)
        read.document.docx().readDocx()
    }

    /** Any damage gives a document or an [UnreadableFile], nothing else. */
    @Test fun randomDamageNeverCrashes() {
        val media = picture().let { mapOf(sha256(it) to it) }
        val random = Random(7)
        val good = RandomDocument(3, media).build().docx(media = media)
        repeat(300) {
            val bad = good.copyOf(if (it % 3 == 0) random.nextInt(good.size) else good.size)
            repeat(random.nextInt(1, 30)) { if (bad.isNotEmpty()) bad[random.nextInt(bad.size)] = random.nextInt().toByte() }
            try { Docx.read(ByteArrayInputStream(bad)) } catch (_: UnreadableFile) { }
        }
        // Damage inside the XML, past the checksums of the zip.
        val xml = String(java.util.zip.ZipInputStream(ByteArrayInputStream(good)).use { zip -> generateSequence { zip.nextEntry }.first { it.name == "word/document.xml" }; zip.readBytes() })
        repeat(300) {
            val from = random.nextInt(xml.length); val to = minOf(xml.length, from + random.nextInt(200))
            val bad = if (it % 2 == 0) xml.removeRange(from, to) else xml.substring(0, from) + xml.substring(from, to) + xml.substring(from)
            try { zip("word/document.xml" to bad).readDocx() } catch (_: UnreadableFile) { }
        }
    }

    @Test fun nothingStaysBehindOnTheDisk() {
        val folder = File(System.getProperty("java.io.tmpdir"))
        fun left() = folder.list { _, name -> name.startsWith("document") && name.endsWith(".docx") }!!.toSet()
        val before = left()
        file(p("x")).readDocx()
        runCatching { "bad".toByteArray().readDocx() }
        runCatching { zip("a" to "b").readDocx() }
        assertEquals(emptySet<String>(), left() - before)
    }
}
