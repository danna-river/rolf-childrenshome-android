package org.rolf.field.core.data

import java.io.ByteArrayInputStream
import java.io.File
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.rolf.field.core.model.PendingMediaType
import org.rolf.field.core.model.PendingMediaUsage
import org.rolf.field.core.security.MediaCipher
import org.rolf.field.fakes.FakePendingMediaDao

class MediaRepositoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun repository(dao: FakePendingMediaDao): MediaRepository =
        MediaRepository(
            dao = dao,
            cipher = MediaCipher { SecretKeySpec(ByteArray(32) { it.toByte() }, "AES") },
            mediaDir = tmp.newFolder("pending"),
        )

    @Test
    fun `queueCapture encrypts pending media and confirm deletes ciphertext`() = runTest {
        val dao = FakePendingMediaDao()
        val repo = repository(dao)
        val plain = "sensitive child media".toByteArray()

        val result = repo.queueCapture(
            childLocalId = "child-1",
            type = PendingMediaType.PHOTO,
            usage = PendingMediaUsage.PROFILE_PICTURE,
            plainSizeBytes = plain.size.toLong(),
            open = { ByteArrayInputStream(plain) },
        ) as QueueMediaResult.Queued

        assertTrue(result.media.usageType == PendingMediaUsage.PROFILE_PICTURE.wire)

        val encryptedFile = File(result.media.encryptedPath)
        assertTrue(encryptedFile.exists())
        assertFalse(encryptedFile.readBytes().contentEquals(plain))
        assertArrayEquals(plain, repo.openForUpload(result.media).use { it.readBytes() })

        repo.confirmAndDelete(result.media.id)

        assertFalse(encryptedFile.exists())
        assertTrue(dao.uploadable().isEmpty())
    }
}
