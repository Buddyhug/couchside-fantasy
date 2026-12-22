package com.buddyhug.couchside.core

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * The parental PIN, kept as a salted hash, never as typed. It stops someone at the remote
 * from showing adult channels again; it isn't meant to stop someone who can clear the app.
 */
object PinLock {
    private const val ROUNDS = 20_000

    /** Whether [pin] can be used: four to eight digits. */
    fun isValid(pin: String): Boolean = pin.length in 4..8 && pin.all { it in '0'..'9' }

    /** What to keep for [pin]. */
    fun seal(pin: String, random: SecureRandom = SecureRandom()): String {
        require(isValid(pin)) { "A PIN is 4 to 8 digits." }
        val salt = ByteArray(16).also(random::nextBytes)
        return "${hex(salt)}:${hex(hash(pin, salt))}"
    }

    /** Whether [pin] is the one [sealed] was made from. */
    fun matches(pin: String, sealed: String): Boolean {
        val salt = unhex(sealed.substringBefore(':')) ?: return false
        val kept = unhex(sealed.substringAfter(':', "")) ?: return false
        if (pin.isEmpty() || salt.isEmpty()) return false
        return MessageDigest.isEqual(hash(pin, salt), kept)
    }

    private fun hash(pin: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(pin.toCharArray(), salt, ROUNDS, 256))
            .encoded

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    private fun unhex(text: String): ByteArray? {
        if (text.length % 2 != 0) return null
        return ByteArray(text.length / 2) { i ->
            (text.substring(i * 2, i * 2 + 2).toIntOrNull(16) ?: return null).toByte()
        }
    }
}
