package org.rolf.field.core.data

import java.io.File
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import org.rolf.field.core.db.PendingMediaDao
import org.rolf.field.core.db.PendingMediaEntity
import org.rolf.field.core.model.MediaLimits
import org.rolf.field.core.model.PendingMediaState
import org.rolf.field.core.model.PendingMediaType
import org.rolf.field.core.model.PendingMediaUsage
import org.rolf.field.core.security.MediaCipher

sealed interface QueueMediaResult {
    data class Queued(val media: PendingMediaEntity) : QueueMediaResult
    data object FileTooLarge : QueueMediaResult
    data object StorageFull : QueueMediaResult
}

/**
 * Owns the encrypted pending-media store: size limits, the 500 MB queue cap,
 * AES-GCM encryption at rest, and secure deletion once the server confirms.
 */
class MediaRepository(
    private val dao: PendingMediaDao,
    private val cipher: MediaCipher,
    private val mediaDir: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    fun observeAll(): Flow<List<PendingMediaEntity>> = dao.observeAll()

    /** Media still needing upload work, oldest first. */
    suspend fun uploadableItems(): List<PendingMediaEntity> = dao.uploadable()

    fun observeQueuedBytes(): Flow<Long> = dao.observeQueuedBytes()

    suspend fun queuedBytes(): Long = dao.queuedBytes()

    /** Bytes a new capture may still occupy before hitting the queue cap. */
    suspend fun remainingCapacity(): Long =
        (MediaLimits.MAX_QUEUED_BYTES - dao.queuedBytes()).coerceAtLeast(0)

    /**
     * Encrypts a freshly captured file into the pending queue. The plaintext
     * source should be deleted by the caller immediately after this returns.
     */
    suspend fun queueCapture(
        childLocalId: String,
        type: PendingMediaType,
        usage: PendingMediaUsage,
        plainSizeBytes: Long,
        open: () -> InputStream,
    ): QueueMediaResult {
        val perFileLimit = when (type) {
            PendingMediaType.PHOTO -> MediaLimits.MAX_PHOTO_BYTES
            PendingMediaType.VIDEO -> MediaLimits.MAX_VIDEO_BYTES
        }
        if (plainSizeBytes > perFileLimit) return QueueMediaResult.FileTooLarge
        if (plainSizeBytes > remainingCapacity()) return QueueMediaResult.StorageFull

        mediaDir.mkdirs()
        val id = UUID.randomUUID().toString()
        val target = File(mediaDir, "$id.bin")
        val digest = MessageDigest.getInstance("SHA-256")
        val written = open().use { raw ->
            DigestInputStream(raw, digest).use { input ->
                target.outputStream().use { out -> cipher.encrypt(input, out) }
            }
        }

        val media = PendingMediaEntity(
            id = id,
            childLocalId = childLocalId,
            type = type.wire,
            usageType = usage.wire,
            encryptedPath = target.absolutePath,
            sizeBytes = written,
            checksumSha256 = digest.digest().joinToString("") { "%02x".format(it) },
            state = PendingMediaState.QUEUED.name,
            uploadSessionId = null,
            uploadedBytes = 0,
            createdAt = clock(),
        )
        dao.upsert(media)
        return QueueMediaResult.Queued(media)
    }

    /** Opens a decrypting stream over one queued file, for chunked upload. */
    fun openForUpload(media: PendingMediaEntity): InputStream =
        cipher.decrypting(File(media.encryptedPath).inputStream())

    suspend fun markProgress(
        id: String,
        state: PendingMediaState,
        uploadedBytes: Long,
        sessionId: String?,
    ) = dao.updateProgress(id, state.name, uploadedBytes, sessionId)

    /** Records a failure that needs staff attention (shown in the sync center). */
    suspend fun markFailed(id: String, error: String?) = dao.markFailed(id, error)

    /** Puts a failed upload back in the queue from byte zero. */
    suspend fun retry(id: String) = dao.requeue(id)

    /**
     * Called after the server links the media to its child record: overwrite
     * the ciphertext before unlinking so remnants are useless, then drop the
     * queue row.
     */
    suspend fun confirmAndDelete(id: String) {
        val media = dao.getById(id) ?: return
        secureDelete(File(media.encryptedPath))
        dao.delete(id)
    }

    /** Removes a capture the staff member discarded before it uploaded. */
    suspend fun discard(id: String) = confirmAndDelete(id)

    private fun secureDelete(file: File) {
        if (!file.exists()) return
        runCatching {
            java.io.RandomAccessFile(file, "rws").use { raf ->
                val zeros = ByteArray(64 * 1024)
                var remaining = raf.length()
                while (remaining > 0) {
                    val chunk = minOf(remaining, zeros.size.toLong()).toInt()
                    raf.write(zeros, 0, chunk)
                    remaining -= chunk
                }
            }
        }
        file.delete()
    }
}
