package com.example.fucknotes.document.formats

import java.util.Base64

/** Pictures written into the address itself: `data:image/png;base64,…`. */
internal object DataAddress {
    private const val MAX_LENGTH = 90_000_000

    /** Null for anything else, for damaged data, and for more than a document should hold. */
    fun bytes(address: String): ByteArray? {
        val comma = address.indexOf(',')
        if (comma < 0 || address.length - comma > MAX_LENGTH || !address.startsWith("data:", ignoreCase = true)) return null
        if (!address.substring(0, comma).endsWith(";base64", ignoreCase = true)) return null
        val data = address.substring(comma + 1).replace("%2B", "+", ignoreCase = true).replace("%2F", "/", ignoreCase = true).replace("%3D", "=", ignoreCase = true)
        return runCatching { Base64.getMimeDecoder().decode(data) }.getOrNull()
    }
}
