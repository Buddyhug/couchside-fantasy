package com.buddyhug.couchside.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * A file encrypted with AES-GCM under a key that lives in the Android
 * Keystore and never leaves this device, so the file is useless anywhere
 * else. It's in the no-backup folder, and each file has a key of its own.
 */
class SealedFile(context: Context, name: String, private val keyAlias: String) {
    private val file = AtomicFile(File(context.noBackupFilesDir, name))

    /** What was written, or null when nothing has been. Throws when the file can't be read. */
    fun read(): ByteArray? {
        if (!file.baseFile.exists()) return null
        return decrypt(file.readFully())
    }

    fun write(plain: ByteArray) {
        val sealed = encrypt(plain)
        val out = file.startWrite()
        try {
            out.write(sealed)
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }

    fun delete() {
        file.delete()
    }

    /** A version byte, the nonce's length and the nonce, then the sealed bytes. */
    private fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val nonce = cipher.iv
        return byteArrayOf(FORMAT, nonce.size.toByte()) + nonce + cipher.doFinal(plain)
    }

    private fun decrypt(data: ByteArray): ByteArray {
        require(data.size > 2 && data[0] == FORMAT) { "Not a sealed file" }
        val nonceSize = data[1].toInt()
        val nonce = data.copyOfRange(2, 2 + nonceSize)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, nonce))
        return cipher.doFinal(data, 2 + nonceSize, data.size - 2 - nonceSize)
    }

    /** The key, made the first time it's needed. */
    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val FORMAT: Byte = 1
    }
}
