package org.rolf.field.core.sync

import org.rolf.field.core.data.ChildRepository
import org.rolf.field.core.data.MediaRepository
import org.rolf.field.core.data.RolfIdRepository
import org.rolf.field.core.data.RolfJson
import org.rolf.field.core.data.SessionStore
import org.rolf.field.core.data.childEntityOf
import org.rolf.field.core.db.ChildDao
import org.rolf.field.core.db.ConflictDao
import org.rolf.field.core.db.ConflictEntity
import org.rolf.field.core.db.CountryDao
import org.rolf.field.core.db.CountryEntity
import org.rolf.field.core.db.OutboxDao
import org.rolf.field.core.db.RolfIdBlockEntity
import org.rolf.field.core.model.ChildFields
import org.rolf.field.core.model.ChildSyncState
import org.rolf.field.core.model.MediaLimits
import org.rolf.field.core.model.OutboxState
import org.rolf.field.core.model.PendingMediaState
import org.rolf.field.core.sync.api.ApiUnavailableException
import org.rolf.field.core.sync.api.BootstrapRequest
import org.rolf.field.core.sync.api.DeviceRevokedException
import org.rolf.field.core.sync.api.MediaSessionRequest
import org.rolf.field.core.sync.api.RolfApi
import org.rolf.field.core.sync.api.SyncOperationDto
import org.rolf.field.core.sync.api.SyncOperationResultDto
import org.rolf.field.core.sync.api.SyncRequest

sealed interface SyncResult {
    data class Success(
        val applied: Int,
        val conflicts: Int,
        val rejected: Int,
        val mediaUploaded: Int,
    ) : SyncResult

    /** Device revoked or lease refused: local cache has been cleared. */
    data object Revoked : SyncResult

    /** Transient failure; WorkManager retries with backoff. */
    data class Unavailable(val message: String) : SyncResult
}

/**
 * Runs the full sync sequence against the mobile API:
 *
 * 1. Bootstrap — renew the device lease, refresh country config, receive
 *    fresh reserved ID blocks, finalize any drafts waiting on a block.
 * 2. Resume queued media uploads in 4 MB chunks to server-controlled staging.
 * 3. Submit child creates and updates in outbox order.
 * 4. Record per-operation outcomes: applied, conflict (never auto-merged),
 *    or rejected.
 * 5. Pull a fresh scoped snapshot and reconcile Room (stale synced rows drop
 *    out; locally edited rows are preserved).
 * 6. Securely delete confirmed media ciphertext and renew the offline lease.
 */
class SyncEngine(
    private val api: RolfApi,
    private val childDao: ChildDao,
    private val countryDao: CountryDao,
    private val outboxDao: OutboxDao,
    private val conflictDao: ConflictDao,
    private val children: ChildRepository,
    private val rolfIds: RolfIdRepository,
    private val media: MediaRepository,
    private val session: SessionStore,
    private val onRevoked: suspend () -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) {

    suspend fun runSync(deviceLabel: String, appVersion: String): SyncResult {
        val deviceId = session.deviceInstallationId()
        val bootstrapRequest = BootstrapRequest(
            deviceInstallationId = deviceId,
            deviceLabel = deviceLabel,
            appVersion = appVersion,
        )

        return try {
            // 1. Lease renewal + config + ID blocks.
            val bootstrap = api.bootstrap(bootstrapRequest)
            if (bootstrap.deviceStatus != "active") {
                wipeAfterRevocation()
                return SyncResult.Revoked
            }
            countryDao.upsertAll(bootstrap.countries.map { CountryEntity(it.name, it.isoCode) })
            rolfIds.applyGrantedBlocks(
                bootstrap.idBlocks.map {
                    RolfIdBlockEntity(
                        isoCode = it.isoCode,
                        blockStart = it.blockStart,
                        blockEnd = it.blockEnd,
                        next = it.blockStart,
                        reservedAt = clock(),
                    )
                },
            )
            children.draftLocalIds().forEach { children.finalizeDraft(it) }

            // 2. Media uploads (resumable, chunked).
            val mediaUploaded = uploadQueuedMedia(deviceId)

            // 3 + 4. Ordered operations and their outcomes.
            var applied = 0
            var conflicts = 0
            var rejected = 0
            val pending = outboxDao.pendingInOrder()
            if (pending.isNotEmpty()) {
                val operations = pending.map { entry ->
                    SyncOperationDto(
                        opId = entry.opId,
                        opType = entry.opType,
                        childLocalId = entry.childLocalId,
                        childServerId = childDao.getChild(entry.childLocalId)?.serverId,
                        rolfId = entry.rolfId,
                        baseSyncVersion = entry.baseSyncVersion,
                        fields = RolfJson.decodeFromString(ChildFields.serializer(), entry.payloadJson),
                    )
                }
                val response = api.sync(SyncRequest(deviceId, operations))
                for (result in response.results) {
                    val entry = pending.firstOrNull { it.opId == result.opId } ?: continue
                    when (result.outcome) {
                        SyncOperationResultDto.OUTCOME_APPLIED -> {
                            applied++
                            childDao.getChild(entry.childLocalId)?.let { child ->
                                childDao.upsert(
                                    child.copy(
                                        serverId = result.childServerId ?: child.serverId,
                                        syncVersion = result.newSyncVersion ?: child.syncVersion,
                                        syncState = ChildSyncState.SYNCED.name,
                                    ),
                                )
                            }
                            outboxDao.deleteByOpId(result.opId)
                        }

                        SyncOperationResultDto.OUTCOME_CONFLICT -> {
                            conflicts++
                            outboxDao.markAttempt(result.opId, OutboxState.CONFLICT.name, null)
                            conflictDao.upsert(
                                ConflictEntity(
                                    opId = result.opId,
                                    childLocalId = entry.childLocalId,
                                    localJson = entry.payloadJson,
                                    serverJson = RolfJson.encodeToString(
                                        ChildFields.serializer(),
                                        result.serverFields ?: ChildFields(),
                                    ),
                                    serverSyncVersion = result.serverSyncVersion ?: 0L,
                                    detectedAt = clock(),
                                ),
                            )
                            childDao.getChild(entry.childLocalId)?.let { child ->
                                childDao.upsert(child.copy(syncState = ChildSyncState.CONFLICT.name))
                            }
                        }

                        else -> {
                            rejected++
                            outboxDao.markAttempt(
                                result.opId,
                                OutboxState.FAILED.name,
                                result.reason ?: "Rejected by server",
                            )
                        }
                    }
                }
            }

            // 4b. Link + clean up media whose child now exists server-side.
            confirmUploadedMedia()

            // 5. Fresh scoped snapshot.
            val snapshot = api.bootstrap(bootstrapRequest)
            applySnapshot(snapshot.children.map { dto ->
                childEntityOf(
                    localId = dto.id,
                    fields = dto.fields,
                    serverId = dto.id,
                    rolfId = dto.rolfId,
                    syncVersion = dto.syncVersion,
                    syncState = ChildSyncState.SYNCED,
                    updatedAt = dto.updatedAt,
                )
            })
            session.recordEnrollment(snapshot.staffEmail, snapshot.staffCountries, clock())

            // 6. Lease + bookkeeping.
            session.recordSyncSuccess(clock())
            SyncResult.Success(applied, conflicts, rejected, mediaUploaded)
        } catch (e: DeviceRevokedException) {
            wipeAfterRevocation()
            SyncResult.Revoked
        } catch (e: ApiUnavailableException) {
            SyncResult.Unavailable(e.message ?: "Network unavailable")
        }
    }

    private suspend fun applySnapshot(snapshot: List<org.rolf.field.core.db.ChildEntity>) {
        // A server row may correspond to a local row we created offline (the
        // create was applied in step 3): match on serverId so the local UUID
        // row does not survive as a duplicate of the snapshot row.
        val byServerId = childDao.getAll()
            .filter { it.serverId != null && it.serverId != it.localId }
            .associateBy { it.serverId }
        val remapped = snapshot.map { row ->
            val localTwin = byServerId[row.serverId]
            if (localTwin != null && localTwin.syncState == ChildSyncState.SYNCED.name) {
                row.copy(localId = localTwin.localId)
            } else {
                row
            }
        }
        childDao.applySnapshot(remapped)
    }

    private suspend fun uploadQueuedMedia(deviceId: String): Int {
        var uploaded = 0
        for (item in media.uploadableItems()) {
            val opened = api.openMediaSession(
                MediaSessionRequest(
                    deviceInstallationId = deviceId,
                    mediaId = item.id,
                    type = item.type,
                    sizeBytes = item.sizeBytes,
                    checksumSha256 = item.checksumSha256,
                ),
            )
            var offset = opened.receivedBytes
            media.openForUpload(item).use { stream ->
                // Skip what the server already holds (resume support).
                var toSkip = offset
                while (toSkip > 0) {
                    val skipped = stream.skip(toSkip)
                    if (skipped <= 0) break
                    toSkip -= skipped
                }
                val buffer = ByteArray(MediaLimits.UPLOAD_CHUNK_BYTES)
                while (true) {
                    val read = readFully(stream, buffer)
                    if (read <= 0) break
                    offset = api.uploadMediaChunk(opened.sessionId, offset, buffer.copyOf(read))
                    media.markProgress(item.id, PendingMediaState.UPLOADING, offset, opened.sessionId)
                }
            }
            val completed = api.completeMediaSession(opened.sessionId)
            if (completed.verified) {
                media.markProgress(item.id, PendingMediaState.UPLOADED, item.sizeBytes, opened.sessionId)
                uploaded++
            } else {
                media.markProgress(item.id, PendingMediaState.FAILED, offset, opened.sessionId)
            }
        }
        return uploaded
    }

    /** Fills [buffer] as far as the stream allows; returns bytes read. */
    private fun readFully(stream: java.io.InputStream, buffer: ByteArray): Int {
        var filled = 0
        while (filled < buffer.size) {
            val read = stream.read(buffer, filled, buffer.size - filled)
            if (read == -1) break
            filled += read
        }
        return filled
    }

    /** Deletes ciphertext for media whose child record is confirmed server-side. */
    private suspend fun confirmUploadedMedia() {
        for (item in media.uploadableItems()) {
            if (item.state != PendingMediaState.UPLOADED.name) continue
            val child = childDao.getChild(item.childLocalId)
            if (child?.serverId != null) {
                media.confirmAndDelete(item.id)
            }
        }
    }

    private suspend fun wipeAfterRevocation() {
        // Revoked and lease-expired devices clear the local cache immediately.
        for (item in media.uploadableItems()) media.discard(item.id)
        session.clear()
        onRevoked()
    }
}
