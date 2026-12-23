package com.buddyhug.couchside.core.backup

import com.buddyhug.couchside.core.SourceConfig
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** One saved setting: its type, and its value as text (several for a set of strings). */
@Serializable
data class BackupSetting(val type: String, val values: List<String>)

/** Everything a reset TV needs back. [sources] hold logins, so it only leaves the TV sealed. */
@Serializable
data class BackupData(
    val version: Int = VERSION,
    val sources: List<SourceConfig> = emptyList(),
    /** Each source's channel edits and favorites, by source id, as the TV stores them. */
    val channelEdits: Map<String, String> = emptyMap(),
    /** The channels played lately, as the TV stores them. */
    val recent: String? = null,
    /** Settings files by name, then settings by key. */
    val settings: Map<String, Map<String, BackupSetting>> = emptyMap(),
    /**
     * Every viewer profile but the first, by profile id: their own favorites, Recent, watchlist and
     * Continue watching. The first profile's are the fields above, where they were before profiles.
     */
    val profiles: Map<String, ProfileBackup> = emptyMap(),
) {
    companion object {
        const val VERSION = 1
    }
}

/** One extra viewer profile's own data, kept the way [BackupData] keeps the first one's. */
@Serializable
data class ProfileBackup(
    val channelEdits: Map<String, String> = emptyMap(),
    val recent: String? = null,
    /** Their watchlist and Continue watching files, by the name the first profile's go by. */
    val settings: Map<String, Map<String, BackupSetting>> = emptyMap(),
)

/** What's wrong with a backup, in words for the person restoring it. */
class BackupException(message: String) : Exception(message)

/** A backup as a file: encrypted with AES-GCM under a key made from a password (PBKDF2). */
object Backup {
    const val MIN_PASSWORD = 8
    private val MAGIC = "CSBK1".toByteArray(Charsets.US_ASCII)
    private const val SALT = 16
    private const val NONCE = 12
    private const val ROUNDS = 210_000
    private val json = Json { ignoreUnknownKeys = true }

    fun seal(data: BackupData, password: String): ByteArray {
        if (password.length < MIN_PASSWORD) {
            throw BackupException("Use a password of at least $MIN_PASSWORD characters.")
        }
        val random = SecureRandom()
        val salt = ByteArray(SALT).also(random::nextBytes)
        val nonce = ByteArray(NONCE).also(random::nextBytes)
        val cipher = cipher(Cipher.ENCRYPT_MODE, password, salt, nonce)
        val plain = json.encodeToString(BackupData.serializer(), data).toByteArray(Charsets.UTF_8)
        return MAGIC + salt + nonce + cipher.doFinal(plain)
    }

    fun open(file: ByteArray, password: String): BackupData {
        val head = MAGIC.size + SALT + NONCE
        if (file.size <= head || !file.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) {
            throw BackupException("That isn't a Couchside backup file.")
        }
        val salt = file.copyOfRange(MAGIC.size, MAGIC.size + SALT)
        val nonce = file.copyOfRange(MAGIC.size + SALT, head)
        val plain = try {
            cipher(Cipher.DECRYPT_MODE, password, salt, nonce).doFinal(file, head, file.size - head)
        } catch (e: GeneralSecurityException) {
            throw BackupException("Wrong password, or the file is damaged.")
        }
        val data = try {
            json.decodeFromString(BackupData.serializer(), String(plain, Charsets.UTF_8))
        } catch (e: IllegalArgumentException) {
            // Not the cause's words: they can quote the file, logins included.
            throw BackupException("This backup can't be read.")
        }
        if (data.version > BackupData.VERSION) {
            throw BackupException("This backup is from a newer Couchside. Update this TV first.")
        }
        return data
    }

    private fun cipher(mode: Int, password: String, salt: ByteArray, nonce: ByteArray): Cipher {
        val spec = PBEKeySpec(password.toCharArray(), salt, ROUNDS, 256)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        }
    }
}
