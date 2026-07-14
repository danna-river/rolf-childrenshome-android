package org.rolf.field.core.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.InputStream
import java.io.OutputStream
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Supplies the AES key used for pending media. Abstracted so unit tests can
 *  run with a software key while devices use a non-exportable Keystore key. */
fun interface MediaKeyProvider {
    fun mediaKey(): SecretKey
}

/**
 * Android Keystore-backed key: generated inside the TEE/StrongBox where
 * available, never exportable, and destroyed with the app's data on
 * revocation-triggered cache clears.
 */
class KeystoreMediaKeyProvider : MediaKeyProvider {
    override fun mediaKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE,
        )
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                // GCM requires a fresh IV per encryption; Cipher generates it
                // and MediaCipher stores it in the file header.
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "rolf-field-pending-media"
    }
}

/**
 * Streams AES-256-GCM encryption for queued photo/video files. File layout:
 * one magic byte, 12-byte IV, then ciphertext + GCM tag. Decryption verifies
 * the tag, so a tampered or truncated file fails instead of returning junk.
 */
class MediaCipher(private val keyProvider: MediaKeyProvider) {

    /** Encrypts [plain] into [encrypted]; returns plaintext bytes written. */
    fun encrypt(plain: InputStream, encrypted: OutputStream): Long {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keyProvider.mediaKey())
        val iv = cipher.iv
        encrypted.write(FORMAT_VERSION.toInt())
        encrypted.write(iv)
        var total = 0L
        CipherOutputStream(encrypted, cipher).use { out ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val read = plain.read(buffer)
                if (read == -1) break
                out.write(buffer, 0, read)
                total += read
            }
        }
        return total
    }

    /** Opens a decrypting stream over a file produced by [encrypt]. */
    fun decrypting(encrypted: InputStream): InputStream {
        val version = encrypted.read()
        require(version == FORMAT_VERSION.toInt()) { "Unknown media cipher format: $version" }
        val iv = ByteArray(IV_LENGTH)
        var filled = 0
        while (filled < IV_LENGTH) {
            val read = encrypted.read(iv, filled, IV_LENGTH - filled)
            require(read != -1) { "Truncated media header" }
            filled += read
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            keyProvider.mediaKey(),
            GCMParameterSpec(TAG_BITS, iv),
        )
        return CipherInputStream(encrypted, cipher)
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val FORMAT_VERSION: Byte = 1
        const val IV_LENGTH = 12
        const val TAG_BITS = 128
        const val BUFFER_SIZE = 64 * 1024
    }
}
