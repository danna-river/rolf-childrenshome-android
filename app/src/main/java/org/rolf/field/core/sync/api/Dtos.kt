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
    /** Server-computed completeness flag behind the web "Missing Fields" badge. */
    @SerialName("profile_complete") val profileComplete: Boolean = false,
    @SerialName("thumb_url") val thumbUrl: String? = null,
    @SerialName("updated_at") val updatedAt: Long,
)

@Serializable
data class IntakeQuestionDto(
    val id: String,
    @SerialName("question_text") val questionText: String,
    @SerialName("field_type") val fieldType: String,
    val choices: List<String>? = null,
    @SerialName("sort_order") val sortOrder: Int = 0,
)

@Serializable
data class IntakeTemplateDto(
    val id: String,
    val title: String,
    /** Country name, or "all". */
    val country: String,
    /** active | inactive. */
    val status: String,
    @SerialName("created_at") val createdAt: Long,
    val questions: List<IntakeQuestionDto> = emptyList(),
)

@Serializable
data class ReportAnswerDto(
    @SerialName("question_id") val questionId: String,
    @SerialName("answer_value") val answerValue: String,
)

@Serializable
data class ProgressReportDto(
    val id: String,
    @SerialName("child_id") val childId: String,
    @SerialName("template_id") val templateId: String,
    val answers: List<ReportAnswerDto> = emptyList(),
)

@Serializable
data class ChildMediaDto(
    val id: String,
    @SerialName("child_id") val childId: String,
    @SerialName("media_type") val mediaType: String,
    @SerialName("usage_type") val usageType: String,
    val filename: String = "",
    @SerialName("created_at") val createdAt: Long = 0,
)

@Serializable
data class BootstrapResponse(
    @SerialName("device_status") val deviceStatus: String, // active | revoked
    @SerialName("staff_email") val staffEmail: String,
    /** admin | staff; older servers omit it, which degrades to staff rules. */
    @SerialName("staff_role") val staffRole: String = "staff",
    @SerialName("staff_countries") val staffCountries: List<String>,
    val countries: List<CountryDto>,
    @SerialName("id_blocks") val idBlocks: List<IdBlockDto>,
    val children: List<ChildSnapshotDto>,
    @SerialName("intake_templates") val intakeTemplates: List<IntakeTemplateDto> = emptyList(),
    @SerialName("progress_reports") val progressReports: List<ProgressReportDto> = emptyList(),
    val media: List<ChildMediaDto> = emptyList(),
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
    @SerialName("id_rolf") val rolfId: String? = null,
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
    /** Server child UUID — the child must exist server-side before media uploads. */
    @SerialName("child_id") val childId: String,
    val filename: String,
    @SerialName("mime_type") val mimeType: String,
    @SerialName("total_bytes") val totalBytes: Long,
    /** profile_picture | profile_video | library */
    @SerialName("usage_type") val usageType: String,
)

@Serializable
data class MediaSessionResponse(
    @SerialName("upload_id") val uploadId: String,
    @SerialName("chunk_size_bytes") val chunkSizeBytes: Int,
    @SerialName("next_offset") val nextOffset: Long,
    @SerialName("expires_at") val expiresAt: String? = null,
)

@Serializable
data class MediaChunkResponse(
    @SerialName("upload_id") val uploadId: String,
    val done: Boolean = false,
    @SerialName("next_offset") val nextOffset: Long,
    @SerialName("file_id") val fileId: String? = null,
)

@Serializable
data class MediaCompleteRequest(
    @SerialName("device_installation_id") val deviceInstallationId: String,
    @SerialName("upload_id") val uploadId: String,
)

@Serializable
data class MediaCompleteResponse(
    @SerialName("upload_id") val uploadId: String,
    val completed: Boolean,
    @SerialName("media_id") val mediaId: String? = null,
    val url: String? = null,
)

@Serializable
data class IntakeSubmissionDto(
    @SerialName("op_id") val opId: String,
    /** Server child UUID — the child must exist server-side first. */
    @SerialName("child_id") val childId: String,
    @SerialName("template_id") val templateId: String,
    /** Only the changed answers; the server upserts per question. */
    val answers: List<ReportAnswerDto>,
)

@Serializable
data class IntakeSubmitRequest(
    @SerialName("device_installation_id") val deviceInstallationId: String,
    val submissions: List<IntakeSubmissionDto>,
)

@Serializable
data class IntakeSubmitResultDto(
    @SerialName("op_id") val opId: String,
    /** applied | rejected */
    val outcome: String,
    val reason: String? = null,
) {
    companion object {
        const val OUTCOME_APPLIED = "applied"
        const val OUTCOME_REJECTED = "rejected"
    }
}

@Serializable
data class IntakeSubmitResponse(
    val results: List<IntakeSubmitResultDto>,
)

@Serializable
data class MediaAssignRequest(
    @SerialName("device_installation_id") val deviceInstallationId: String,
    @SerialName("op_id") val opId: String,
    @SerialName("child_id") val childId: String,
    @SerialName("media_id") val mediaId: String,
    /** photo | video — must match the stored media_type server-side. */
    @SerialName("media_type") val mediaType: String,
)

@Serializable
data class MediaDeleteRequest(
    @SerialName("device_installation_id") val deviceInstallationId: String,
    @SerialName("op_id") val opId: String,
    @SerialName("media_id") val mediaId: String,
)

@Serializable
data class MediaMutationResponse(
    val applied: Boolean,
)
