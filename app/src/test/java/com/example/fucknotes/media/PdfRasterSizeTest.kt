package com.example.fucknotes.media

import org.junit.Assert.assertEquals
import org.junit.Test

class PdfRasterSizeTest {
    @Test fun respectsZoomLimitAndKeepsVeryThinPagesRenderable() {
        assertEquals(900 to 1200, pdfRasterSize(300, 400))
        assertEquals(2048 to 1024, pdfRasterSize(10000, 5000))
        assertEquals(1 to 2048, pdfRasterSize(1, Int.MAX_VALUE))
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidPageFailsBeforeBitmapAllocation() {
        pdfRasterSize(0, 400)
    }
}
