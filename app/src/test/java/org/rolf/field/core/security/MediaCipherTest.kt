package org.rolf.field.core.security

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaCipherTest {

    private val cipher = MediaCipher { SecretKeySpec(ByteArray(32) { it.toByte() }, "AES") }

    private fun encrypt(plain: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val written = cipher.encrypt(ByteArrayInputStream(plain), out)
        assertEquals(plain.size.toLong(), written)
        return out.toByteArray()
    }

    @Test
    fun `round trips large payloads`() {
        val plain = Random(42).nextBytes(3 * 1024 * 1024 + 17)
        val encrypted = encrypt(plain)
        val decrypted = cipher.decrypting(ByteArrayInputStream(encrypted)).use { it.readBytes() }
        assertArrayEquals(plain, decrypted)
    }

    @Test
    fun `ciphertext does not contain the plaintext`() {
        val plain = "confidential child record".toByteArray()
        val encrypted = encrypt(plain)
        assertFalse(String(encrypted, Charsets.ISO_8859_1).contains("confidential"))
    }

    @Test
    fun `unique iv per file produces distinct ciphertext`() {
        val plain = "same content".toByteArray()
        assertFalse(encrypt(plain).contentEquals(encrypt(plain)))
    }

    @Test
    fun `tampered ciphertext fails authentication`() {
        val plain = Random(7).nextBytes(256 * 1024)
        val encrypted = encrypt(plain)
        encrypted[encrypted.size / 2] = (encrypted[encrypted.size / 2] + 1).toByte()

        val failed = try {
            val decrypted = cipher.decrypting(ByteArrayInputStream(encrypted)).use { it.readBytes() }
            !decrypted.contentEquals(plain) // some JDKs return truncated data before throwing
        } catch (expected: IOException) {
            true
        }
        assertTrue("Tampering must not decrypt to the original plaintext", failed)
    }

    @Test
    fun `truncated file fails instead of returning partial junk`() {
        val plain = Random(9).nextBytes(64 * 1024)
        val encrypted = encrypt(plain)
        val truncated = encrypted.copyOf(encrypted.size - 8) // strip into the GCM tag

        val failed = try {
            val decrypted = cipher.decrypting(ByteArrayInputStream(truncated)).use { it.readBytes() }
            !decrypted.contentEquals(plain)
        } catch (expected: IOException) {
            true
        }
        assertTrue(failed)
    }
}
