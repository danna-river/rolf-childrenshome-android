package org.rolf.field.core.sync.api

/**
 * The mobile API surface the app depends on — the authenticated Next.js route
 * handlers under /api/mobile/v1 in the web repository. Nothing in the app ever
 * touches Supabase service-role or Google Drive credentials — media moves
 * through the server's staging endpoints only.
 */
interface RolfApi {

    /** Enroll/renew this device and pull the scoped snapshot + country config. */
    suspend fun bootstrap(request: BootstrapRequest): BootstrapResponse

    /** Apply ordered child operations; per-op applied/conflict/rejected results. */
    suspend fun sync(request: SyncRequest): SyncResponse

    /** Open a staged Drive upload for one file; the child must exist server-side. */
    suspend fun openMediaSession(request: MediaSessionRequest): MediaSessionResponse

    /**
     * Upload one binary chunk. Identity travels in headers
     * (x-rolf-upload-id, x-rolf-device-installation-id, Content-Range);
     * the response reports the next offset the server expects.
     */
    suspend fun uploadMediaChunk(
        deviceInstallationId: String,
        uploadId: String,
        mimeType: String,
        totalBytes: Long,
        offset: Long,
        chunk: ByteArray,
    ): MediaChunkResponse

    /** Finalize an upload: the server files it into child_media / profile slots. */
    suspend fun completeMediaUpload(request: MediaCompleteRequest): MediaCompleteResponse

    /** Upsert intake answers per child+template, mirroring the web save action. */
    suspend fun submitIntake(request: IntakeSubmitRequest): IntakeSubmitResponse

    /** Promote a library item to the child's profile photo/video. */
    suspend fun assignProfileMedia(request: MediaAssignRequest): MediaMutationResponse

    /** Delete a media item (server clears profile slots and intake answers). */
    suspend fun deleteMedia(request: MediaDeleteRequest): MediaMutationResponse
}

/** Thrown when the server reports this device as revoked or its lease expired. */
class DeviceRevokedException(message: String) : Exception(message)

/** Thrown when the network is unreachable; the worker retries with backoff. */
class ApiUnavailableException(message: String, cause: Throwable? = null) :
    Exception(message, cause)

/**
 * A non-2xx response with a structured mobile-API error body. Unlike
 * [ApiUnavailableException] this is not transient: retrying the same request
 * unchanged will fail again (e.g. child_not_found, upload_expired).
 */
class ApiRequestException(
    val status: Int,
    val code: String,
    message: String,
) : Exception(message)
