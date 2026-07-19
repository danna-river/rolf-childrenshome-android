package org.rolf.field.core.model

/** Operation kinds accepted by POST /api/mobile/v1/sync. */
enum class SyncOperationType(val wire: String) {
    CREATE_CHILD("create_child"),
    UPDATE_CHILD("update_child");

    companion object {
        fun fromWire(value: String): SyncOperationType =
            entries.first { it.wire == value }
    }
}

/** Lifecycle of a queued outbox operation. */
enum class OutboxState {
    /** Waiting to be submitted on the next Wi-Fi sync. */
    PENDING,

    /** Rejected by the server; needs staff attention, retry keeps it queued. */
    FAILED,

    /** Server reported a sync_version conflict; resolved via conflict review. */
    CONFLICT,
}

/** Lifecycle of an encrypted pending media file. */
enum class PendingMediaState {
    /** Encrypted locally, not yet uploaded. */
    QUEUED,

    /** Some chunks uploaded; resumable. */
    UPLOADING,

    /** All chunks uploaded and checksum confirmed; awaiting child-record link. */
    UPLOADED,

    /** Linked to the server record; the local ciphertext can be deleted. */
    CONFIRMED,

    /** Upload failed in a way that needs staff attention. */
    FAILED,
}

enum class PendingMediaType(val wire: String) {
    PHOTO("photo"),
    VIDEO("video"),
}

/** What the uploaded file becomes on the child record (mobile media API `usage_type`). */
enum class PendingMediaUsage(val wire: String) {
    PROFILE_PICTURE("profile_picture"),
    PROFILE_VIDEO("profile_video"),
    LIBRARY("library");

    companion object {
        fun fromWire(value: String?): PendingMediaUsage =
            entries.firstOrNull { it.wire == value } ?: LIBRARY
    }
}

/** Media size limits shared with the web app, plus the local queue cap. */
object MediaLimits {
    const val MAX_PHOTO_BYTES: Long = 15L * 1024 * 1024
    const val MAX_VIDEO_BYTES: Long = 50L * 1024 * 1024
    const val MAX_QUEUED_BYTES: Long = 500L * 1024 * 1024
    const val UPLOAD_CHUNK_BYTES: Int = 4 * 1024 * 1024
}

/** Offline access lease policy. */
object LeasePolicy {
    const val OFFLINE_LEASE_DAYS: Int = 90
    const val ROLF_ID_BLOCK_SIZE: Int = 50
}
