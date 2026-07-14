package org.rolf.field.core.sync.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.rolf.field.core.model.ChildFields

/*
 * Wire types for the versioned mobile API served by the web repository:
 *   POST /api/mobile/v1/bootstrap
 *   POST /api/mobile/v1/sync
 *   POST /api/mobile/v1/media/session | chunk | complete
 * The backend repo owns this contract; these DTOs mirror it.
 */

@Serializable
data class BootstrapRequest(
    @SerialName("device_installation_id") val deviceInstallationId: String,
    @SerialName("device_label") val deviceLabel: String,
    @SerialName("app_version") val appVersion: String,
)

@Serializable
data class CountryDto(
    val name: String,
    @SerialName("iso_code") val isoCode: String,
)

@Serializable
data class IdBlockDto(
    @SerialName("iso_code") val isoCode: String,
    @SerialName("block_start") val blockStart: Int,
    @SerialName("block_end") val blockEnd: Int,
)

@Serializable
data class ChildSnapshotDto(
    val id: String,
    @SerialName("id_rolf") val rolfId: String?,
    val fields: ChildFields,
    @SerialName("sync_version") val syncVersion: Long,
    @SerialName("thumb_url") val thumbUrl: String? = null,
    @SerialName("updated_at") val updatedAt: Long,
)

@Serializable
data class BootstrapResponse(
    @SerialName("device_status") val deviceStatus: String, // active | revoked
    @SerialName("staff_email") val staffEmail: String,
    @SerialName("staff_countries") val staffCountries: List<String>,
    val countries: List<CountryDto>,
    @SerialName("id_blocks") val idBlocks: List<IdBlockDto>,
    val children: List<ChildSnapshotDto>,
)

@Serializable
data class SyncOperationDto(
    @SerialName("op_id") val opId: String,
    @SerialName("op_type") val opType: String, // create_child | update_child
    @SerialName("child_local_id") val childLocalId: String,
    @SerialName("child_server_id") val childServerId: String? = null,
    @SerialName("id_rolf") val rolfId: String? = null,
    @SerialName("base_sync_version") val baseSyncVersion: Long,
    val fields: ChildFields,
)

@Serializable
data class SyncRequest(
    @SerialName("device_installation_id") val deviceInstallationId: String,
    val operations: List<SyncOperationDto>,
)

@Serializable
data class SyncOperationResultDto(
    @SerialName("op_id") val opId: String,
    /** applied | conflict | rejected */
    val outcome: String,
    @SerialName("child_server_id") val childServerId: String? = null,
    @SerialName("new_sync_version") val newSyncVersion: Long? = null,
    /** Present on conflict: the record as the server has it now. */
    @SerialName("server_fields") val serverFields: ChildFields? = null,
    @SerialName("server_sync_version") val serverSyncVersion: Long? = null,
    val reason: String? = null,
) {
    companion object {
        const val OUTCOME_APPLIED = "applied"
        const val OUTCOME_CONFLICT = "conflict"
        const val OUTCOME_REJECTED = "rejected"
    }
}

@Serializable
data class SyncResponse(
    val results: List<SyncOperationResultDto>,
)

@Serializable
data class MediaSessionRequest(
    @SerialName("device_installation_id") val deviceInstallationId: String,
    @SerialName("media_id") val mediaId: String,
    val type: String,
    @SerialName("size_bytes") val sizeBytes: Long,
    @SerialName("checksum_sha256") val checksumSha256: String,
)

@Serializable
data class MediaSessionResponse(
    @SerialName("session_id") val sessionId: String,
    /** Offset the server already holds, for resume after interruption. */
    @SerialName("received_bytes") val receivedBytes: Long,
)

@Serializable
data class MediaCompleteResponse(
    @SerialName("media_id") val mediaId: String,
    val verified: Boolean,
)
