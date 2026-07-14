package org.rolf.field.core.sync.api

import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.rolf.field.core.model.ChildFields
import org.rolf.field.core.model.LeasePolicy
import org.rolf.field.core.model.SyncOperationType

/**
 * In-memory stand-in for the mobile API, faithful to the contract the backend
 * will implement: idempotent operations, sync_version checks that surface
 * conflicts instead of last-write-wins, country scoping, per-device ID block
 * reservations, and resumable staged media uploads.
 */
class MockRolfApi(
    private val simulatedLatencyMs: Long = 350L,
) : RolfApi {

    private val mutex = Mutex()

    /** Server-side child rows keyed by server id. */
    private data class ServerChild(
        val id: String,
        var rolfId: String?,
        var fields: ChildFields,
        var syncVersion: Long,
        var updatedAt: Long,
    )

    private data class UploadSession(
        val sessionId: String,
        val mediaId: String,
        val sizeBytes: Long,
        var receivedBytes: Long,
    )

    private val children = linkedMapOf<String, ServerChild>()
    private val seenOperations = mutableMapOf<String, SyncOperationResultDto>()
    private val sessions = mutableMapOf<String, UploadSession>()
    private val nextCounter = mutableMapOf("KE" to 18, "UG" to 32)
    private val blockCursor = mutableMapOf<String, Int>()
    var revokedDeviceIds: MutableSet<String> = mutableSetOf()

    init {
        seed()
    }

    private fun seed() {
        fun add(
            rolfNumber: Int,
            iso: String,
            country: String,
            first: String,
            last: String,
            birthYear: Int,
            birthMonth: Int,
            birthDay: Int,
            joined: String,
            career: String,
            subject: String,
            hobby: String,
        ) {
            val id = UUID.randomUUID().toString()
            children[id] = ServerChild(
                id = id,
                rolfId = "$iso-${rolfNumber.toString().padStart(4, '0')}",
                fields = ChildFields(
                    firstName = first,
                    lastName = last,
                    birthYear = birthYear,
                    birthMonth = birthMonth,
                    birthDay = birthDay,
                    country = country,
                    dateJoined = joined,
                    careerAspiration = career,
                    favoriteSubject = subject,
                    hobby = hobby,
                    bio = "$first loves learning and playing with friends at the home.",
                ),
                syncVersion = 1L,
                updatedAt = System.currentTimeMillis(),
            )
        }

        add(1, "KE", "Kenya", "Amani", "Ochieng", 2015, 3, 14, "2021-06-01", "Doctor", "Science", "Football")
        add(2, "KE", "Kenya", "Zawadi", "Mwangi", 2013, 11, 2, "2020-02-17", "Teacher", "Language", "Singing")
        add(3, "KE", "Kenya", "Baraka", "Otieno", 2016, 7, 25, "2022-09-05", "Pilot", "Math", "Drawing")
        add(1, "UG", "Uganda", "Namono", "Okello", 2014, 1, 30, "2019-08-12", "Nurse", "Science", "Netball")
        add(2, "UG", "Uganda", "Kato", "Ssemanda", 2012, 5, 9, "2018-04-23", "Engineer", "Math", "Building models")
    }

    /**
     * Test/demo hook: mutate a child on the "server" the way a web dashboard
     * edit would, bumping sync_version so the phone's queued edit conflicts.
     */
    suspend fun simulateWebEdit(rolfId: String, mutate: (ChildFields) -> ChildFields) {
        mutex.withLock {
            val child = children.values.firstOrNull { it.rolfId == rolfId } ?: return
            child.fields = mutate(child.fields)
            child.syncVersion += 1
            child.updatedAt = System.currentTimeMillis()
        }
    }

    override suspend fun bootstrap(request: BootstrapRequest): BootstrapResponse {
        delay(simulatedLatencyMs)
        return mutex.withLock {
            if (request.deviceInstallationId in revokedDeviceIds) {
                throw DeviceRevokedException("Device has been revoked by an administrator.")
            }
            val blocks = listOf("KE", "UG").map { iso ->
                // Each bootstrap reserves the next 50-ID block after both the
                // highest committed ID and any block already granted.
                val committed = nextCounter.getValue(iso)
                val start = maxOf(committed + 1, blockCursor[iso] ?: 0)
                blockCursor[iso] = start + LeasePolicy.ROLF_ID_BLOCK_SIZE
                IdBlockDto(
                    isoCode = iso,
                    blockStart = start,
                    blockEnd = start + LeasePolicy.ROLF_ID_BLOCK_SIZE - 1,
                )
            }
            BootstrapResponse(
                deviceStatus = "active",
                staffEmail = "staff@rolf.example",
                staffCountries = listOf("Kenya", "Uganda"),
                countries = listOf(
                    CountryDto("Kenya", "KE"),
                    CountryDto("Uganda", "UG"),
                ),
                idBlocks = blocks,
                children = children.values.map { it.toSnapshot() },
            )
        }
    }

    override suspend fun sync(request: SyncRequest): SyncResponse {
        delay(simulatedLatencyMs)
        return mutex.withLock {
            if (request.deviceInstallationId in revokedDeviceIds) {
                throw DeviceRevokedException("Device has been revoked by an administrator.")
            }
            val results = request.operations.map { op ->
                // Idempotency: a retried operation returns its original outcome.
                seenOperations[op.opId]?.let { return@map it }
                val result = apply(op)
                seenOperations[op.opId] = result
                result
            }
            SyncResponse(results)
        }
    }

    private fun apply(op: SyncOperationDto): SyncOperationResultDto =
        when (SyncOperationType.fromWire(op.opType)) {
            SyncOperationType.CREATE_CHILD -> {
                val rolfId = op.rolfId
                if (rolfId == null) {
                    SyncOperationResultDto(
                        opId = op.opId,
                        outcome = SyncOperationResultDto.OUTCOME_REJECTED,
                        reason = "create_child requires a reserved ROLF ID",
                    )
                } else if (children.values.any { it.rolfId == rolfId }) {
                    SyncOperationResultDto(
                        opId = op.opId,
                        outcome = SyncOperationResultDto.OUTCOME_REJECTED,
                        reason = "ROLF ID $rolfId already exists",
                    )
                } else {
                    val serverId = UUID.randomUUID().toString()
                    children[serverId] = ServerChild(
                        id = serverId,
                        rolfId = rolfId,
                        fields = op.fields,
                        syncVersion = 1L,
                        updatedAt = System.currentTimeMillis(),
                    )
                    rolfId.substringBefore('-').let { iso ->
                        val number = rolfId.substringAfter('-').toIntOrNull() ?: 0
                        nextCounter[iso] = maxOf(nextCounter[iso] ?: 0, number)
                    }
                    SyncOperationResultDto(
                        opId = op.opId,
                        outcome = SyncOperationResultDto.OUTCOME_APPLIED,
                        childServerId = serverId,
                        newSyncVersion = 1L,
                    )
                }
            }

            SyncOperationType.UPDATE_CHILD -> {
                val target = op.childServerId?.let { children[it] }
                    ?: children.values.firstOrNull { it.rolfId != null && it.rolfId == op.rolfId }
                when {
                    target == null -> SyncOperationResultDto(
                        opId = op.opId,
                        outcome = SyncOperationResultDto.OUTCOME_REJECTED,
                        reason = "Child not found on server",
                    )

                    target.syncVersion != op.baseSyncVersion -> SyncOperationResultDto(
                        opId = op.opId,
                        outcome = SyncOperationResultDto.OUTCOME_CONFLICT,
                        childServerId = target.id,
                        serverFields = target.fields,
                        serverSyncVersion = target.syncVersion,
                    )

                    else -> {
                        target.fields = op.fields
                        target.syncVersion += 1
                        target.updatedAt = System.currentTimeMillis()
                        SyncOperationResultDto(
                            opId = op.opId,
                            outcome = SyncOperationResultDto.OUTCOME_APPLIED,
                            childServerId = target.id,
                            newSyncVersion = target.syncVersion,
                        )
                    }
                }
            }
        }

    override suspend fun openMediaSession(request: MediaSessionRequest): MediaSessionResponse {
        delay(simulatedLatencyMs)
        return mutex.withLock {
            val existing = sessions.values.firstOrNull { it.mediaId == request.mediaId }
            val session = existing ?: UploadSession(
                sessionId = UUID.randomUUID().toString(),
                mediaId = request.mediaId,
                sizeBytes = request.sizeBytes,
                receivedBytes = 0,
            ).also { sessions[it.sessionId] = it }
            MediaSessionResponse(session.sessionId, session.receivedBytes)
        }
    }

    override suspend fun uploadMediaChunk(sessionId: String, offset: Long, chunk: ByteArray): Long {
        delay(simulatedLatencyMs / 4)
        return mutex.withLock {
            val session = sessions[sessionId]
                ?: throw ApiUnavailableException("Unknown media session")
            require(offset == session.receivedBytes) {
                "Chunk offset $offset does not match server offset ${session.receivedBytes}"
            }
            session.receivedBytes += chunk.size
            session.receivedBytes
        }
    }

    override suspend fun completeMediaSession(sessionId: String): MediaCompleteResponse {
        delay(simulatedLatencyMs / 2)
        return mutex.withLock {
            val session = sessions[sessionId]
                ?: throw ApiUnavailableException("Unknown media session")
            MediaCompleteResponse(
                mediaId = session.mediaId,
                verified = session.receivedBytes == session.sizeBytes,
            )
        }
    }

    private fun ServerChild.toSnapshot(): ChildSnapshotDto =
        ChildSnapshotDto(
            id = id,
            rolfId = rolfId,
            fields = fields,
            syncVersion = syncVersion,
            updatedAt = updatedAt,
        )
}
