package org.rolf.field.core.sync.api

/**
 * The mobile API surface the app depends on. The production implementation
 * will call the authenticated Next.js route handlers with a Supabase bearer
 * token; [MockRolfApi] stands in until those endpoints ship. Nothing in the
 * app ever touches Supabase service-role or Google Drive credentials — media
 * moves through the server's staging endpoints only.
 */
interface RolfApi {

    /** Enroll/renew this device and pull the scoped snapshot + ID blocks. */
    suspend fun bootstrap(request: BootstrapRequest): BootstrapResponse

    /** Apply ordered child operations; per-op applied/conflict/rejected results. */
    suspend fun sync(request: SyncRequest): SyncResponse

    /** Open or resume a staged media upload session. */
    suspend fun openMediaSession(request: MediaSessionRequest): MediaSessionResponse

    /** Upload one chunk at [offset]; returns bytes the server now holds. */
    suspend fun uploadMediaChunk(sessionId: String, offset: Long, chunk: ByteArray): Long

    /** Finish a staged upload; the server verifies the checksum. */
    suspend fun completeMediaSession(sessionId: String): MediaCompleteResponse
}

/** Thrown when the server reports this device as revoked or its lease expired. */
class DeviceRevokedException(message: String) : Exception(message)

/** Thrown when the network is unreachable; the worker retries with backoff. */
class ApiUnavailableException(message: String, cause: Throwable? = null) :
    Exception(message, cause)
