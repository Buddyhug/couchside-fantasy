package com.buddyhug.couchside.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.buddyhug.couchside.core.SourceConfig
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps the list of sources, logins included, in one file encrypted with
 * AES-GCM. The key lives in the Android Keystore and never leaves this
 * device, so the file is useless anywhere else. Nothing about a source is
 * written anywhere else.
 */
class SourceStore(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "sources.bin"))
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(SourceConfig.serializer())

    /** The saved sources, or none when nothing has been saved. Throws when the file can't be read. */
    fun load(): List<SourceConfig> {
        if (!file.baseFile.exists()) return emptyList()
        val plain = decrypt(file.readFully())
        return json.decodeFromString(serializer, String(plain, Charsets.UTF_8))
    }

    fun save(sources: List<SourceConfig>) {
        val sealed = encrypt(json.encodeToString(serializer, sources).toByteArray(Charsets.UTF_8))
        val out = file.startWrite()
        try {
            out.write(sealed)
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }

    /** A version byte, the nonce's length and the nonce, then the sealed JSON. */
    private fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val nonce = cipher.iv
        return byteArrayOf(FORMAT, nonce.size.toByte()) + nonce + cipher.doFinal(plain)
    }

    private fun decrypt(data: ByteArray): ByteArray {
        require(data.size > 2 && data[0] == FORMAT) { "Not a saved sources file" }
        val nonceSize = data[1].toInt()
        val nonce = data.copyOfRange(2, 2 + nonceSize)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, nonce))
        return cipher.doFinal(data, 2 + nonceSize, data.size - 2 - nonceSize)
    }

    /** The key, made the first time it's needed. */
    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "couchside.sources"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val FORMAT: Byte = 1
    }
}
