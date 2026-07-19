package org.rolf.field.core.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Offline copy of a child record, scoped to the staff member's assigned
 * countries. Column names track the editable field set; the sync layer maps
 * them to the backend's snake_case columns.
 */
@Entity(
    tableName = "children",
    indices = [
        Index("rolfId", unique = false),
        Index("country"),
        Index("syncState"),
    ],
)
data class ChildEntity(
    /** App-generated UUID. Equals [serverId] for rows pulled from snapshots. */
    @PrimaryKey val localId: String,
    val serverId: String?,
    val rolfId: String?,
    val firstName: String,
    val lastName: String,
    val birthYear: Int?,
    val birthMonth: Int?,
    val birthDay: Int?,
    val country: String,
    val dateJoined: String?,
    val careerAspiration: String,
    val favoriteSubject: String,
    val hobby: String,
    val bio: String,
    val notes: String,
    val status: String,
    /** Server-computed completeness flag (children.profile_complete). */
    val profileComplete: Boolean = false,
    /** Path to the 512px profile thumbnail inside app-private storage. */
    val photoThumbPath: String?,
    /** Server sync_version this row was based on. 0 for local-only creates. */
    val syncVersion: Long,
    /** One of [org.rolf.field.core.model.ChildSyncState].name. */
    val syncState: String,
    val updatedAt: Long,
)

/** Country configuration from bootstrap (name + ROLF ID prefix). */
@Entity(tableName = "countries")
data class CountryEntity(
    @PrimaryKey val name: String,
    val isoCode: String,
)

/**
 * Legacy local ID reservation cache kept for installed databases. New records
 * use local UUIDs until the server assigns the official ROLF ID during sync.
 */
@Entity(tableName = "rolf_id_blocks", primaryKeys = ["isoCode", "blockStart"])
data class RolfIdBlockEntity(
    val isoCode: String,
    val blockStart: Int,
    val blockEnd: Int,
    val next: Int,
    val reservedAt: Long,
)

/**
 * Durable outbox. Every local write appends one row; rows are submitted in
 * [seq] order and removed only after the server confirms them.
 */
@Entity(
    tableName = "outbox",
    indices = [Index("opId", unique = true), Index("childLocalId")],
)
data class OutboxEntity(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    /** Idempotency UUID sent with the operation. */
    val opId: String,
    /** One of [org.rolf.field.core.model.SyncOperationType].wire. */
    val opType: String,
    val childLocalId: String,
    /** JSON-encoded ChildFields payload. */
    val payloadJson: String,
    /** Official ROLF ID when already known; null for local-only creates. */
    val rolfId: String?,
    /** children.sync_version the edit was based on; 0 for creates. */
    val baseSyncVersion: Long,
    /** One of [org.rolf.field.core.model.OutboxState].name. */
    val state: String,
    val attemptCount: Int = 0,
    val lastError: String? = null,
    val createdAt: Long,
)

/**
 * An encrypted photo/video captured offline, waiting for a resumable upload.
 * The file at [encryptedPath] is AES-GCM ciphertext under a Keystore key.
 */
@Entity(
    tableName = "pending_media",
    indices = [Index("childLocalId"), Index("state")],
)
data class PendingMediaEntity(
    @PrimaryKey val id: String,
    val childLocalId: String,
    /** One of [org.rolf.field.core.model.PendingMediaType].wire. */
    val type: String,
    /** One of [org.rolf.field.core.model.PendingMediaUsage].wire — what the file
     *  becomes on the child record (profile photo/video or library item). */
    val usageType: String,
    val encryptedPath: String,
    /** Plaintext size in bytes (what the server will receive). */
    val sizeBytes: Long,
    /** SHA-256 of the plaintext, hex-encoded. */
    val checksumSha256: String,
    /** One of [org.rolf.field.core.model.PendingMediaState].name. */
    val state: String,
    /** Server-issued upload id (`mobile_media_uploads.id`), once a session opened. */
    val uploadSessionId: String?,
    val uploadedBytes: Long,
    /** Human-readable reason when [state] is FAILED. */
    val lastError: String? = null,
    val createdAt: Long,
)

/**
 * A stopped operation whose server sync_version moved past the version the
 * phone edited. Staff resolves field by field, then the app resubmits.
 */
@Entity(tableName = "conflicts", indices = [Index("childLocalId", unique = true)])
data class ConflictEntity(
    @PrimaryKey val opId: String,
    val childLocalId: String,
    /** JSON ChildFields as edited on this phone. */
    val localJson: String,
    /** JSON ChildFields as they exist on the server right now. */
    val serverJson: String,
    val serverSyncVersion: Long,
    val detectedAt: Long,
)

/** Offline copy of an intake template (web intake_templates), from bootstrap. */
@Entity(tableName = "intake_templates")
data class IntakeTemplateEntity(
    @PrimaryKey val id: String,
    val title: String,
    /** Country name, or "all". */
    val country: String,
    /** active | inactive. */
    val status: String,
    val createdAtMillis: Long,
)

/** Offline copy of a template question (web template_questions). */
@Entity(
    tableName = "intake_questions",
    indices = [Index("templateId")],
)
data class IntakeQuestionEntity(
    @PrimaryKey val id: String,
    val templateId: String,
    val questionText: String,
    /** One of [org.rolf.field.core.model.IntakeFieldType].wire. */
    val fieldType: String,
    /** JSON-encoded List<String> of select choices. */
    val choicesJson: String,
    val sortOrder: Int,
)

/**
 * A saved intake answer for one child+question. Rows double as the upload
 * queue: [dirty] answers are submitted on the next sync. Media answers keep
 * the pending-media id in [localMediaId] until the upload confirms and the
 * server child_media id lands in [serverMediaId].
 */
@Entity(
    tableName = "intake_answers",
    primaryKeys = ["childLocalId", "questionId"],
    indices = [Index("childLocalId"), Index("templateId"), Index("dirty")],
)
data class IntakeAnswerEntity(
    val childLocalId: String,
    val questionId: String,
    val templateId: String,
    /** Server answer value: text, or a child_media id for media questions. */
    val answerValue: String,
    /** pending_media id while a captured answer waits to upload. */
    val localMediaId: String?,
    /** Server child_media id once the referenced capture uploaded. */
    val serverMediaId: String?,
    /** True while the answer still needs to reach the server. */
    val dirty: Boolean,
    val updatedAt: Long,
)

/** Synced index of the child's server-side media library (web child_media). */
@Entity(
    tableName = "child_media",
    indices = [Index("childServerId")],
)
data class ChildMediaEntity(
    /** Server child_media id. */
    @PrimaryKey val id: String,
    val childServerId: String,
    /** photo | video. */
    val mediaType: String,
    /** profile_picture | profile_video | library | intake. */
    val usageType: String,
    val filename: String,
    val createdAtMillis: Long,
)

/**
 * Queued library mutations (set-as-profile, delete) made offline. Submitted
 * after media uploads during sync; removed once the server applies them.
 */
@Entity(
    tableName = "media_ops",
    indices = [Index("opId", unique = true), Index("mediaId")],
)
data class MediaOpEntity(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    /** Idempotency UUID sent with the operation. */
    val opId: String,
    /** One of [org.rolf.field.core.model.MediaOpType].wire. */
    val opType: String,
    /** Server child_media id the operation targets. */
    val mediaId: String,
    val childServerId: String,
    /** photo | video — echoed so the server can validate the assignment. */
    val mediaType: String,
    /** PENDING or FAILED (see [org.rolf.field.core.model.OutboxState]). */
    val state: String,
    val lastError: String? = null,
    val createdAt: Long,
)
