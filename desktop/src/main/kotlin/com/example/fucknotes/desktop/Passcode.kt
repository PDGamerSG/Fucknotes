package com.example.fucknotes.desktop

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** The passcode of locked notes, kept as a salted slow hash: "rounds:salt:hash". */
internal object Passcode {
    private const val ROUNDS = 210_000

    fun hash(code: String): String {
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        return "$ROUNDS:${encode(salt)}:${encode(derive(code, salt, ROUNDS))}"
    }

    fun matches(code: String, stored: String): Boolean = runCatching {
        val (rounds, salt, hash) = stored.split(':')
        MessageDigest.isEqual(derive(code, Base64.getDecoder().decode(salt), rounds.toInt()), Base64.getDecoder().decode(hash))
    }.getOrDefault(false)

    private fun encode(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)
    private fun derive(code: String, salt: ByteArray, rounds: Int): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA512").generateSecret(PBEKeySpec(code.toCharArray(), salt, rounds, 256)).encoded
}
