package org.rolf.field.core.model

/**
 * One synced child media item, mirrored from the server's child_media table
 * during bootstrap. The current profile photo/video is marked by usage type,
 * exactly how the web LibraryViewer decides its "Current Profile" indicator.
 */
data class ChildMediaItem(
    /** Server child_media id. */
    val id: String,
    /** Server child id (equals the phone's localId for synced children). */
    val childServerId: String,
    /** photo | video. */
    val mediaType: String,
    /** profile_picture | profile_video | library | intake. */
    val usageType: String,
    val filename: String,
    val createdAtMillis: Long,
) {
    val isPhoto: Boolean get() = mediaType == PendingMediaType.PHOTO.wire

    val isCurrentProfile: Boolean
        get() = usageType == PendingMediaUsage.PROFILE_PICTURE.wire ||
            usageType == PendingMediaUsage.PROFILE_VIDEO.wire
}

/** Queued library mutations, uploaded during sync after media uploads. */
enum class MediaOpType(val wire: String) {
    /** Make a library item the child's profile photo/video. */
    ASSIGN_PROFILE("assign_profile_media"),

    /** Delete a media item (clears profile slots and intake answers server-side). */
    DELETE_MEDIA("delete_media");

    companion object {
        fun fromWire(value: String): MediaOpType = entries.first { it.wire == value }
    }
}
