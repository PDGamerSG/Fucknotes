package com.example.fucknotes.document.formats

/** Kind and size of a picture, from its first bytes: file names and content types often lie. */
internal class PictureInfo(val extension: String, val width: Int, val height: Int) {
    val contentType: String get() = if (extension == "jpg") "image/jpeg" else "image/$extension"

    /** The size to show it at, 96 pixels to the inch as browsers and Word do, never wider than [maxWidth]. */
    fun shownSize(maxWidth: Float): Pair<Float, Float> {
        val width = width * 0.75f
        val height = height * 0.75f
        val scale = if (width > maxWidth && maxWidth > 0f) maxWidth / width else 1f
        return hundredths(width * scale) to hundredths(height * scale)
    }

    companion object {
        /** Null for anything the apps cannot draw: EMF, WMF, TIFF, SVG, PDF, or no picture at all. */
        fun of(b: ByteArray): PictureInfo? = runCatching { read(b) }.getOrNull()?.takeIf { it.width > 0 && it.height > 0 }

        private fun read(b: ByteArray): PictureInfo? {
            fun u8(i: Int) = b[i].toInt() and 255
            fun be16(i: Int) = u8(i) shl 8 or u8(i + 1)
            fun le16(i: Int) = u8(i + 1) shl 8 or u8(i)
            fun le24(i: Int) = u8(i + 2) shl 16 or le16(i)
            fun be32(i: Int) = be16(i) shl 16 or be16(i + 2)
            fun le32(i: Int) = le16(i + 2) shl 16 or le16(i)
            fun tag(i: Int, text: String) = b.size >= i + text.length && text.indices.all { u8(i + it) == text[it].code }
            return when {
                b.size < 16 -> null
                u8(0) == 0x89 && tag(1, "PNG") -> PictureInfo("png", be32(16), be32(20))
                u8(0) == 0xFF && u8(1) == 0xD8 -> jpeg(b)
                tag(0, "GIF8") -> PictureInfo("gif", le16(6), le16(8))
                tag(0, "BM") -> PictureInfo("bmp", le32(18), kotlin.math.abs(le32(22)))
                tag(0, "RIFF") && tag(8, "WEBP") -> when {
                    tag(12, "VP8X") -> PictureInfo("webp", le24(24) + 1, le24(27) + 1)
                    tag(12, "VP8L") -> PictureInfo("webp", (le32(21) and 0x3FFF) + 1, (le32(21) ushr 14 and 0x3FFF) + 1)
                    tag(12, "VP8 ") -> PictureInfo("webp", le16(26) and 0x3FFF, le16(28) and 0x3FFF)
                    else -> null
                }
                else -> null
            }
        }

        private fun jpeg(b: ByteArray): PictureInfo? {
            fun u8(i: Int) = b[i].toInt() and 255
            var i = 2
            while (i + 9 < b.size) {
                if (u8(i) != 0xFF) { i++; continue }
                val marker = u8(i + 1)
                if (marker == 0xFF) { i++; continue }
                // Start-of-frame markers, without the tables that share their range.
                if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                    return PictureInfo("jpg", u8(i + 7) shl 8 or u8(i + 8), u8(i + 5) shl 8 or u8(i + 6))
                }
                i += if (marker == 0x01 || marker in 0xD0..0xD9) 2 else 2 + (u8(i + 2) shl 8 or u8(i + 3))
            }
            return null
        }
    }
}

/** Points to the hundredth: lengths pass through twips and EMUs, and must come back as they were typed. */
internal fun hundredths(value: Float): Float = if (value.isFinite()) Math.round(value * 100f) / 100f else 0f
