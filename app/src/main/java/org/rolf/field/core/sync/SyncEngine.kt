package org.rolf.field.core.sync

import java.util.UUID
import org.rolf.field.core.data.ChildRepository
import org.rolf.field.core.data.IntakeRepository
import org.rolf.field.core.data.MediaLibraryRepository
import org.rolf.field.core.data.MediaRepository
import org.rolf.field.core.data.RolfJson
import org.rolf.field.core.data.SessionStore
import org.rolf.field.core.data.childEntityOf
import org.rolf.field.core.db.ChildDao
import org.rolf.field.core.db.ChildEntity
import org.rolf.field.core.db.ConflictDao
import org.rolf.field.core.db.ConflictEntity
import org.rolf.field.core.db.CountryDao
import org.rolf.field.core.db.CountryEntity
import org.rolf.field.core.db.MediaOpDao
import org.rolf.field.core.db.PendingMediaEntity
import org.rolf.field.core.model.ChildFields
import org.rolf.field.core.model.ChildSyncState
import org.rolf.field.core.model.MediaLimits
import org.rolf.field.core.model.MediaOpType
import org.rolf.field.core.model.OutboxState
import org.rolf.field.core.model.PendingMediaState
import org.rolf.field.core.model.PendingMediaType
import org.rolf.field.core.model.PendingMediaUsage
import org.rolf.field.core.db.OutboxDao
import org.rolf.field.core.sync.api.ApiRequestException
import org.rolf.field.core.sync.api.ApiUnavailableException
import org.rolf.field.core.sync.api.BootstrapRequest
import org.rolf.field.core.sync.api.DeviceRevokedException
import org.rolf.field.core.sync.api.IntakeSubmissionDto
import org.rolf.field.core.sync.api.IntakeSubmitRequest
import org.rolf.field.core.sync.api.IntakeSubmitResultDto
import org.rolf.field.core.sync.api.MediaAssignRequest
import org.rolf.field.core.sync.api.MediaCompleteRequest
import org.rolf.field.core.sync.api.MediaDeleteRequest
import org.rolf.field.core.sync.api.MediaSessionRequest
import org.rolf.field.core.sync.api.ReportAnswerDto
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
        val mediaFailed: Int = 0,
    ) : SyncResult

    /** Device revoked or lease refused: local cache has been cleared. */
    data object Revoked : SyncResult

    /** Transient failure; WorkManager retries with backoff. */
    data class Unavailable(val message: String) : SyncResult
}

/**
 * Runs the full sync sequence against the mobile API:
 *
 * 1. Bootstrap — renew the device lease and refresh country config.
 * 2. Submit child creates and updates in outbox order, recording per-operation
 *    outcomes: applied, conflict (never auto-merged), or rejected.
 * 3. Upload queued media for children that now exist server-side, chunked to
 *    the server-controlled Drive staging. One bad file never blocks the rest.
 *    Confirmed uploads resolve intake answers and the local library index,
 *    then queued library mutations and dirty intake answers submit.
 * 4. Pull a fresh scoped snapshot and reconcile Room (stale synced rows drop
 *    out; locally edited rows are preserved) — children, intake catalog,
 *    server answers, and the media library index.
 * 5. Securely delete confirmed media ciphertext and renew the offline lease.
 */
class SyncEngine(
    private val api: RolfApi,
    private val childDao: ChildDao,
    private val countryDao: CountryDao,
    private val outboxDao: OutboxDao,
    private val conflictDao: ConflictDao,
    private val mediaOpDao: MediaOpDao,
    private val children: ChildRepository,
    private val media: MediaRepository,
    private val intake: IntakeRepository,
    private val library: MediaLibraryRepository,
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
            // 1. Lease renewal + config.
            val bootstrap = api.bootstrap(bootstrapRequest)
            if (bootstrap.deviceStatus != "active") {
                wipeAfterRevocation()
                return SyncResult.Revoked
            }
            countryDao.upsertAll(bootstrap.countries.map { CountryEntity(it.name, it.isoCode) })

            // 2. Ordered operations and their outcomes.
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
                                        rolfId = result.rolfId ?: child.rolfId,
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

            // 3. Media uploads — after operations, so children created offline
            // exist server-side before their files arrive.
            val (mediaUploaded, mediaFailed) = uploadQueuedMedia(deviceId)

            // 3b. Queued library mutations (set-as-profile, delete), then dirty
            // intake answers — after uploads so captured answers can reference
            // their freshly assigned server media ids.
            submitMediaOps(deviceId)
            submitIntakeAnswers(deviceId)

            // 4. Fresh scoped snapshot: children, intake catalog + answers,
            // and the media library index.
            val snapshot = api.bootstrap(bootstrapRequest)
            applySnapshot(snapshot.children.map { dto ->
                childEntityOf(
                    localId = dto.id,
                    fields = dto.fields,
                    serverId = dto.id,
                    rolfId = dto.rolfId,
                    profileComplete = dto.profileComplete,
                    syncVersion = dto.syncVersion,
                    syncState = ChildSyncState.SYNCED,
                    updatedAt = dto.updatedAt,
                )
            })
            intake.applyServerCatalog(snapshot.intakeTemplates)
            val localIdByServerId = childDao.getAll()
                .filter { it.serverId != null }
                .associate { it.serverId!! to it.localId }
            intake.applyServerAnswers(snapshot.progressReports) { localIdByServerId[it] }
            library.applyServerMedia(snapshot.media)
            session.recordEnrollment(
                snapshot.staffEmail,
                snapshot.staffCountries,
                snapshot.staffRole,
                clock(),
            )

            // 5. Lease + bookkeeping.
            session.recordSyncSuccess(clock())
            SyncResult.Success(applied, conflicts, rejected, mediaUploaded, mediaFailed)
        } catch (e: DeviceRevokedException) {
            wipeAfterRevocation()
            SyncResult.Revoked
        } catch (e: ApiUnavailableException) {
            SyncResult.Unavailable(e.message ?: "Network unavailable")
        } catch (e: ApiRequestException) {
            SyncResult.Unavailable(e.message ?: "The server rejected the request.")
        }
    }

    private suspend fun applySnapshot(snapshot: List<ChildEntity>) {
        // A server row may correspond to a local row we created offline (the
        // create was applied in step 2): match on serverId so the local UUID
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

    /**
     * Uploads every queued file whose child exists server-side. Uploads run in
     * capture order; a failed file is marked for the sync center and skipped
     * so the rest of the queue still drains. Returns uploaded/failed counts.
     */
    private suspend fun uploadQueuedMedia(deviceId: String): Pair<Int, Int> {
        var uploaded = 0
        var failed = 0
        for (item in media.uploadableItems()) {
            val child = childDao.getChild(item.childLocalId)
            // Children that have not synced yet keep their media queued.
            val serverChildId = child?.serverId ?: continue
            try {
                uploadOne(deviceId, serverChildId, child, item)
                uploaded++
            } catch (e: ApiRequestException) {
                failed++
                media.markFailed(item.id, e.message)
            }
        }
        return uploaded to failed
    }

    private suspend fun uploadOne(
        deviceId: String,
        serverChildId: String,
        child: ChildEntity,
        item: PendingMediaEntity,
    ) {
        val mimeType = when (item.type) {
            PendingMediaType.VIDEO.wire -> "video/mp4"
            else -> "image/jpeg"
        }
        // Drive staging sessions expire in 24h, so every sync opens a fresh
        // session and streams the whole file; progress is display-only.
        val session = api.openMediaSession(
            MediaSessionRequest(
                deviceInstallationId = deviceId,
                childId = serverChildId,
                filename = uploadFilename(child, item, mimeType),
                mimeType = mimeType,
                totalBytes = item.sizeBytes,
                usageType = item.usageType,
            ),
        )
        val chunkBytes = session.chunkSizeBytes
            .takeIf { it in 1..MediaLimits.UPLOAD_CHUNK_BYTES }
            ?: MediaLimits.UPLOAD_CHUNK_BYTES

        var offset = 0L
        media.openForUpload(item).use { stream ->
            val buffer = ByteArray(chunkBytes)
            while (offset < item.sizeBytes) {
                val read = readFully(stream, buffer)
                if (read <= 0) {
                    throw ApiRequestException(400, "media_truncated", "The stored file ended before its recorded size.")
                }
                val result = api.uploadMediaChunk(
                    deviceInstallationId = deviceId,
                    uploadId = session.uploadId,
                    mimeType = mimeType,
                    totalBytes = item.sizeBytes,
                    offset = offset,
                    chunk = buffer.copyOf(read),
                )
                if (result.nextOffset != offset + read) {
                    throw ApiRequestException(409, "offset_desync", "The server and phone disagree on upload progress. Retry to restart the upload.")
                }
                offset = result.nextOffset
                media.markProgress(item.id, PendingMediaState.UPLOADING, offset, session.uploadId)
            }
        }

        val completed = api.completeMediaUpload(MediaCompleteRequest(deviceId, session.uploadId))
        if (!completed.completed) {
            throw ApiRequestException(409, "upload_incomplete", "The server did not confirm the upload.")
        }
        media.markProgress(item.id, PendingMediaState.UPLOADED, item.sizeBytes, session.uploadId)

        // The server media id resolves intake answers waiting on this capture
        // and files the item into the local library index.
        completed.mediaId?.let { serverMediaId ->
            intake.recordUploadedMedia(item.id, serverMediaId)
            library.recordUploadedMedia(
                serverMediaId = serverMediaId,
                childServerId = serverChildId,
                mediaType = if (item.type == PendingMediaType.VIDEO.wire) {
                    PendingMediaType.VIDEO
                } else {
                    PendingMediaType.PHOTO
                },
                usage = PendingMediaUsage.fromWire(item.usageType),
                filename = uploadFilename(child, item, mimeType),
            )
        }
        media.confirmAndDelete(item.id)
    }

    /** Submits queued set-as-profile / delete ops; rejections need staff review. */
    private suspend fun submitMediaOps(deviceId: String) {
        for (op in mediaOpDao.pendingInOrder()) {
            try {
                when (MediaOpType.fromWire(op.opType)) {
                    MediaOpType.ASSIGN_PROFILE -> api.assignProfileMedia(
                        MediaAssignRequest(
                            deviceInstallationId = deviceId,
                            opId = op.opId,
                            childId = op.childServerId,
                            mediaId = op.mediaId,
                            mediaType = op.mediaType,
                        ),
                    )

                    MediaOpType.DELETE_MEDIA -> api.deleteMedia(
                        MediaDeleteRequest(
                            deviceInstallationId = deviceId,
                            opId = op.opId,
                            mediaId = op.mediaId,
                        ),
                    )
                }
                mediaOpDao.deleteByOpId(op.opId)
            } catch (e: ApiRequestException) {
                mediaOpDao.markFailed(op.opId, e.message)
            }
        }
    }

    /**
     * Uploads dirty intake answers grouped per child+template. Captures whose
     * upload has not confirmed stay back; answers stay dirty on rejection so
     * the next sync retries them.
     */
    private suspend fun submitIntakeAnswers(deviceId: String) {
        val submissions = intake.pendingSubmissions().mapNotNull { pending ->
            val serverChildId = childDao.getChild(pending.childLocalId)?.serverId
                ?: return@mapNotNull null
            Triple(
                pending,
                serverChildId,
                IntakeSubmissionDto(
                    opId = UUID.randomUUID().toString(),
                    childId = serverChildId,
                    templateId = pending.templateId,
                    answers = pending.answers.map { ReportAnswerDto(it.key, it.value) },
                ),
            )
        }
        if (submissions.isEmpty()) return

        val response = api.submitIntake(
            IntakeSubmitRequest(deviceId, submissions.map { it.third }),
        )
        for ((pending, _, dto) in submissions) {
            val result = response.results.firstOrNull { it.opId == dto.opId } ?: continue
            if (result.outcome == IntakeSubmitResultDto.OUTCOME_APPLIED) {
                intake.markSubmitted(pending.childLocalId, pending.answers.keys)
            }
        }
    }

    /** Mirrors the web app's server-side media naming so Drive stays tidy. */
    private fun uploadFilename(child: ChildEntity, item: PendingMediaEntity, mimeType: String): String {
        fun sanitize(value: String?): String =
            value.orEmpty().trim().replace(Regex("[^a-zA-Z0-9]"), "_").ifBlank { "unknown" }

        val extension = if (mimeType.startsWith("video/")) "mp4" else "jpg"
        return listOf(
            sanitize(child.rolfId),
            sanitize(child.lastName),
            sanitize(child.firstName),
            item.type,
            item.createdAt.toString(),
        ).joinToString("_") + ".$extension"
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

    private suspend fun wipeAfterRevocation() {
        // Revoked and lease-expired devices clear the local cache immediately.
        for (item in media.uploadableItems()) media.discard(item.id)
        session.clear()
        onRevoked()
    }
}
