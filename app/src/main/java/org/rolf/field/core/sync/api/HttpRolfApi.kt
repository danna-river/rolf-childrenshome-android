package org.rolf.field.core.sync.api

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.rolf.field.core.data.RolfJson

/**
 * Production implementation of the server-owned mobile API. The bearer token
 * is a Supabase Auth access token for the signed-in staff member; the backend
 * validates staff role, device lease, country scope, and sync versions.
 */
class HttpRolfApi(
    baseUrl: String,
    private val accessToken: suspend () -> String,
) : RolfApi {

    private val root = baseUrl.trim().trimEnd('/')

    override suspend fun bootstrap(request: BootstrapRequest): BootstrapResponse =
        postJson("/api/mobile/v1/bootstrap", request)

    override suspend fun sync(request: SyncRequest): SyncResponse =
        postJson("/api/mobile/v1/sync", request)

    override suspend fun openMediaSession(request: MediaSessionRequest): MediaSessionResponse =
        postJson("/api/mobile/v1/media/session", request)

    override suspend fun uploadMediaChunk(
        deviceInstallationId: String,
        uploadId: String,
        mimeType: String,
        totalBytes: Long,
        offset: Long,
        chunk: ByteArray,
    ): MediaChunkResponse = withContext(Dispatchers.IO) {
        val connection = open("/api/mobile/v1/media/chunk")
        try {
            connection.requestMethod = "POST"
            connection.setRequestProperty("Content-Type", mimeType)
            connection.setRequestProperty("x-rolf-upload-id", uploadId)
            connection.setRequestProperty("x-rolf-device-installation-id", deviceInstallationId)
            connection.setRequestProperty(
                "Content-Range",
                "bytes $offset-${offset + chunk.size - 1}/$totalBytes",
            )
            connection.doOutput = true
            connection.outputStream.use { it.write(chunk) }
            RolfJson.decodeFromString(MediaChunkResponse.serializer(), readResponse(connection))
        } catch (e: IOException) {
            throw ApiUnavailableException("Media chunk upload failed: ${e.message}", e)
        }
    }

    override suspend fun completeMediaUpload(request: MediaCompleteRequest): MediaCompleteResponse =
        postJson("/api/mobile/v1/media/complete", request)

    override suspend fun submitIntake(request: IntakeSubmitRequest): IntakeSubmitResponse =
        postJson("/api/mobile/v1/intake/submit", request)

    override suspend fun assignProfileMedia(request: MediaAssignRequest): MediaMutationResponse =
        postJson("/api/mobile/v1/media/assign", request)

    override suspend fun deleteMedia(request: MediaDeleteRequest): MediaMutationResponse =
        postJson("/api/mobile/v1/media/delete", request)

    private suspend inline fun <reified Request : Any, reified Response : Any> postJson(
        path: String,
        request: Request,
    ): Response = withContext(Dispatchers.IO) {
        val connection = open(path)
        try {
            connection.requestMethod = "POST"
            connection.setRequestProperty("Content-Type", "application/json")
            connection.doOutput = true
            connection.outputStream.bufferedWriter().use {
                it.write(RolfJson.encodeToString(request))
            }
            RolfJson.decodeFromString(readResponse(connection))
        } catch (e: IOException) {
            throw ApiUnavailableException("Could not reach the ROLF server: ${e.message}", e)
        }
    }

    private suspend fun open(path: String): HttpURLConnection {
        if (root.isBlank()) {
            throw ApiUnavailableException("ROLF_API_BASE_URL is not configured in local.properties.")
        }
        return (URL("$root$path").openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Authorization", "Bearer ${accessToken()}")
        }
    }

    private fun readResponse(connection: HttpURLConnection): String {
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code in 200..299) return body

        val error = parseError(body)
        val errorCode = error?.code ?: "http_$code"
        val message = error?.message
            ?: body.ifBlank { connection.responseMessage ?: "Request failed" }

        // The backend only returns these codes when the device itself is no
        // longer allowed to sync — the account must bootstrap again online.
        if (errorCode in REVOKED_CODES) throw DeviceRevokedException(message)
        throw ApiRequestException(code, errorCode, message)
    }

    private fun parseError(body: String): ErrorPayload? =
        runCatching {
            RolfJson.decodeFromString(ErrorEnvelope.serializer(), body).error
        }.getOrNull()

    private companion object {
        val REVOKED_CODES = setOf(
            "device_not_registered",
            "device_lease_expired",
            "staff_access_required",
        )
    }
}

@Serializable
private data class ErrorEnvelope(val error: ErrorPayload? = null)

@Serializable
private data class ErrorPayload(
    val code: String? = null,
    @SerialName("message") val message: String? = null,
)
