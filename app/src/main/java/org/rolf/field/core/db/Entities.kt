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
 * A device-owned block of reserved ROLF IDs for one country. Offline
 * registrations consume [next] until it passes [blockEnd].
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
    /** Reserved ROLF ID for creates; null for drafts and updates. */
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
    val encryptedPath: String,
    /** Plaintext size in bytes (what the server will receive). */
    val sizeBytes: Long,
    /** SHA-256 of the plaintext, hex-encoded. */
    val checksumSha256: String,
    /** One of [org.rolf.field.core.model.PendingMediaState].name. */
    val state: String,
    /** Server-issued upload session, once one is open. */
    val uploadSessionId: String?,
    val uploadedBytes: Long,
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
