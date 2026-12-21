package com.example.fucknotes.document.formats

import org.junit.Assert.*
import org.junit.Test

class PictureInfoTest {
    private fun seen(vararg bytes: Int) = PictureInfo.of(ByteArray(40) { bytes.getOrElse(it) { 0 }.toByte() })?.let { "${it.extension} ${it.width}x${it.height}" }
    private fun text(t: String) = t.map { it.code }.toIntArray()

    @Test fun kindsAndSizesComeFromTheBytes() {
        assertEquals("png 120x80", PictureInfo.of(picture())!!.let { "${it.extension} ${it.width}x${it.height}" })
        assertEquals("jpg 640x480", seen(0xFF, 0xD8, 0xFF, 0xE0, 0, 4, 1, 1, 0xFF, 0xC4, 0, 3, 9, 0xFF, 0xC2, 0, 17, 8, 1, 0xE0, 2, 0x80))
        assertEquals("gif 300x2", seen(*text("GIF89a"), 0x2C, 1, 2, 0))
        assertEquals("bmp 16x32", seen(*text("BM"), *IntArray(16), 16, 0, 0, 0, 0xE0, 0xFF, 0xFF, 0xFF))
        assertEquals("webp 256x3", seen(*text("RIFF"), 0, 0, 0, 0, *text("WEBPVP8X"), *IntArray(8), 255, 0, 0, 2, 0, 0))
        assertEquals("webp 5x9", seen(*text("RIFF"), 0, 0, 0, 0, *text("WEBPVP8 "), *IntArray(10), 5, 0, 9, 0))
    }

    @Test fun otherFilesAndBrokenOnesAreNoPictures() {
        assertNull(PictureInfo.of(ByteArray(0)))
        assertNull(PictureInfo.of("<svg xmlns=\"http://www.w3.org/2000/svg\"/>".toByteArray()))
        assertNull(PictureInfo.of(picture().copyOf(18)))
        assertNull(seen(0xFF, 0xD8, 0xFF, 0xE0, 0xFF, 0xFF))
    }
}
