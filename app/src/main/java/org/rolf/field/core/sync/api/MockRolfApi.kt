package org.rolf.field.core.sync.api

import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.rolf.field.core.model.ChildFields
import org.rolf.field.core.model.SyncOperationType

/**
 * In-memory stand-in for the mobile API, faithful to the contract the backend
 * will implement: idempotent operations, sync_version checks that surface
 * conflicts instead of last-write-wins, country scoping, server-assigned ROLF
 * IDs for offline creates, and resumable staged media uploads.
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
        var profileComplete: Boolean = true,
    )

    private data class UploadSession(
        val uploadId: String,
        val childId: String,
        val filename: String,
        val mimeType: String,
        val usageType: String,
        val totalBytes: Long,
        var receivedBytes: Long,
        var completed: Boolean = false,
    )

    private data class ServerMedia(
        val id: String,
        val childId: String,
        val mediaType: String,
        var usageType: String,
        val filename: String,
        val createdAt: Long,
    )

    private val children = linkedMapOf<String, ServerChild>()
    private val seenOperations = mutableMapOf<String, SyncOperationResultDto>()
    private val sessions = mutableMapOf<String, UploadSession>()
    private val nextCounter = mutableMapOf("KE" to 18, "UG" to 32)
    private val countryIso = mapOf("Kenya" to "KE", "Uganda" to "UG")
    private val intakeTemplates = mutableListOf<IntakeTemplateDto>()

    /** (childId, templateId) → questionId → answer value, like report_answers. */
    private val reportAnswers = mutableMapOf<Pair<String, String>, MutableMap<String, String>>()
    private val media = linkedMapOf<String, ServerMedia>()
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
        add(2, "UG", "Uganda", "Kato", "Ssemanda", 2007, 5, 9, "2018-04-23", "Engineer", "Math", "Building models")

        // One incomplete profile so the Missing Fields badge/filter is demoable.
        children.values.first { it.rolfId == "KE-0003" }.profileComplete = false

        seedIntake()
        seedMedia()
    }

    private fun yearMillis(year: Int): Long {
        val calendar = java.util.Calendar.getInstance()
        calendar.set(year, java.util.Calendar.FEBRUARY, 1, 12, 0, 0)
        return calendar.timeInMillis
    }

    private fun seedIntake() {
        val currentYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)

        fun question(id: String, text: String, type: String, choices: List<String>? = null, order: Int) =
            IntakeQuestionDto(id = id, questionText = text, fieldType = type, choices = choices, sortOrder = order)

        intakeTemplates += IntakeTemplateDto(
            id = "tpl-annual-current",
            title = "$currentYear Annual Intake",
            country = "all",
            status = "active",
            createdAt = yearMillis(currentYear),
            questions = listOf(
                question("q-cur-1", "What grade is the child in this year?", "text", order = 0),
                question("q-cur-2", "How many siblings does the child have?", "number", order = 1),
                question("q-cur-3", "Date of last medical checkup", "date", order = 2),
                question("q-cur-4", "Is the child enrolled in school?", "boolean", order = 3),
                question(
                    "q-cur-5", "Overall wellbeing assessment", "select",
                    choices = listOf("Thriving", "Stable", "Needs support"), order = 4,
                ),
                question("q-cur-6", "Updated profile photo", "profile_photo", order = 5),
                question("q-cur-7", "Updated profile video", "profile_video", order = 6),
                question("q-cur-8", "Photo of a recent activity", "media_photo", order = 7),
                question("q-cur-9", "What does the child enjoy most at the home?", "text", order = 8),
                question("q-cur-10", "Height in centimeters", "number", order = 9),
            ),
        )
        intakeTemplates += IntakeTemplateDto(
            id = "tpl-annual-previous",
            title = "${currentYear - 1} Annual Intake",
            country = "all",
            status = "active",
            createdAt = yearMillis(currentYear - 1),
            questions = listOf(
                question("q-prev-1", "What grade was the child in?", "text", order = 0),
                question("q-prev-2", "Was the child enrolled in school?", "boolean", order = 1),
                question("q-prev-3", "Photo from the school year", "media_photo", order = 2),
            ),
        )
        intakeTemplates += IntakeTemplateDto(
            id = "tpl-kenya-welcome",
            title = "Kenya Welcome Assessment",
            country = "Kenya",
            status = "active",
            createdAt = yearMillis(currentYear - 1),
            questions = listOf(
                question("q-ke-1", "Preferred language at home", "text", order = 0),
                question("q-ke-2", "Welcome video message", "media_video", order = 1),
            ),
        )
        intakeTemplates += IntakeTemplateDto(
            id = "tpl-retired",
            title = "Legacy Assessment (retired)",
            country = "all",
            status = "inactive",
            createdAt = yearMillis(currentYear - 2),
            questions = listOf(question("q-old-1", "Legacy question", "text", order = 0)),
        )

        // One child already finished last year's form, like a real registry.
        val zawadi = children.values.firstOrNull { it.rolfId == "KE-0002" } ?: return
        reportAnswers[zawadi.id to "tpl-annual-previous"] = mutableMapOf(
            "q-prev-1" to "Grade 5",
            "q-prev-2" to "Yes",
            "q-prev-3" to "media-seed-zawadi-1",
        )
    }

    private fun seedMedia() {
        val amani = children.values.firstOrNull { it.rolfId == "KE-0001" }
        val zawadi = children.values.firstOrNull { it.rolfId == "KE-0002" }
        val now = System.currentTimeMillis()
        val day = 24L * 60 * 60 * 1000

        fun addMedia(id: String, child: ServerChild?, type: String, usage: String, ageDays: Long) {
            child ?: return
            media[id] = ServerMedia(
                id = id,
                childId = child.id,
                mediaType = type,
                usageType = usage,
                filename = "${child.rolfId}_${type}_$id.${if (type == "video") "mp4" else "jpg"}",
                createdAt = now - ageDays * day,
            )
        }

        addMedia("media-seed-amani-1", amani, "photo", "profile_picture", ageDays = 12)
        addMedia("media-seed-amani-2", amani, "photo", "library", ageDays = 90)
        addMedia("media-seed-amani-3", amani, "video", "library", ageDays = 45)
        addMedia("media-seed-zawadi-1", zawadi, "photo", "library", ageDays = 200)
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
            BootstrapResponse(
                deviceStatus = "active",
                staffEmail = "staff@rolf.example",
                staffRole = "staff",
                staffCountries = listOf("Kenya", "Uganda"),
                countries = listOf(
                    CountryDto("Kenya", "KE"),
                    CountryDto("Uganda", "UG"),
                ),
                idBlocks = emptyList(),
                children = children.values.map { it.toSnapshot() },
                intakeTemplates = intakeTemplates.toList(),
                progressReports = reportAnswers.map { (key, answers) ->
                    ProgressReportDto(
                        id = "report-${key.first.take(8)}-${key.second}",
                        childId = key.first,
                        templateId = key.second,
                        answers = answers.map { ReportAnswerDto(it.key, it.value) },
                    )
                },
                media = media.values.map {
                    ChildMediaDto(
                        id = it.id,
                        childId = it.childId,
                        mediaType = it.mediaType,
                        usageType = it.usageType,
                        filename = it.filename,
                        createdAt = it.createdAt,
                    )
                },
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
                val rolfId = nextRolfId(op.fields.country)
                if (rolfId == null) {
                    SyncOperationResultDto(
                        opId = op.opId,
                        outcome = SyncOperationResultDto.OUTCOME_REJECTED,
                        reason = "Unknown country ${op.fields.country}",
                    )
                } else {
                    // Like the real backend, the phone's local UUID becomes the
                    // server row id, so later media/update operations line up.
                    val serverId = op.childLocalId
                    children[serverId] = ServerChild(
                        id = serverId,
                        rolfId = rolfId,
                        fields = op.fields,
                        syncVersion = 1L,
                        updatedAt = System.currentTimeMillis(),
                        // Like the real backend: new rows start incomplete until
                        // recalculate_profile_complete runs against their intake.
                        profileComplete = false,
                    )
                    SyncOperationResultDto(
                        opId = op.opId,
                        outcome = SyncOperationResultDto.OUTCOME_APPLIED,
                        childServerId = serverId,
                        rolfId = rolfId,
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

    private fun nextRolfId(country: String): String? {
        val iso = countryIso[country] ?: return null
        val number = (nextCounter[iso] ?: 0) + 1
        nextCounter[iso] = number
        return "$iso-${number.toString().padStart(4, '0')}"
    }

    override suspend fun openMediaSession(request: MediaSessionRequest): MediaSessionResponse {
        delay(simulatedLatencyMs)
        return mutex.withLock {
            if (request.childId !in children) {
                throw ApiRequestException(404, "child_not_found", "The child must sync before media can upload.")
            }
            val session = UploadSession(
                uploadId = UUID.randomUUID().toString(),
                childId = request.childId,
                filename = request.filename,
                mimeType = request.mimeType,
                usageType = request.usageType,
                totalBytes = request.totalBytes,
                receivedBytes = 0,
            ).also { sessions[it.uploadId] = it }
            MediaSessionResponse(
                uploadId = session.uploadId,
                chunkSizeBytes = 4 * 1024 * 1024,
                nextOffset = 0,
            )
        }
    }

    override suspend fun uploadMediaChunk(
        deviceInstallationId: String,
        uploadId: String,
        mimeType: String,
        totalBytes: Long,
        offset: Long,
        chunk: ByteArray,
    ): MediaChunkResponse {
        delay(simulatedLatencyMs / 4)
        return mutex.withLock {
            val session = sessions[uploadId]
                ?: throw ApiRequestException(404, "upload_not_found", "The media upload was not found for this device.")
            if (mimeType != session.mimeType || totalBytes != session.totalBytes) {
                throw ApiRequestException(400, "upload_metadata_mismatch", "The upload chunk does not match its session metadata.")
            }
            // A replayed chunk is acknowledged without re-writing, like the server.
            if (offset < session.receivedBytes) {
                return@withLock MediaChunkResponse(
                    uploadId = session.uploadId,
                    done = session.receivedBytes == session.totalBytes,
                    nextOffset = session.receivedBytes,
                )
            }
            if (offset != session.receivedBytes) {
                throw ApiRequestException(409, "unexpected_chunk_offset", "The chunk does not begin at the expected upload offset.")
            }
            session.receivedBytes += chunk.size
            MediaChunkResponse(
                uploadId = session.uploadId,
                done = session.receivedBytes == session.totalBytes,
                nextOffset = session.receivedBytes,
                fileId = if (session.receivedBytes == session.totalBytes) "drive-${session.uploadId}" else null,
            )
        }
    }

    override suspend fun completeMediaUpload(request: MediaCompleteRequest): MediaCompleteResponse {
        delay(simulatedLatencyMs / 2)
        return mutex.withLock {
            val session = sessions[request.uploadId]
                ?: throw ApiRequestException(404, "upload_not_found", "The media upload was not found for this device.")
            if (session.receivedBytes != session.totalBytes) {
                throw ApiRequestException(409, "upload_incomplete", "All media chunks must finish before completing the upload.")
            }
            session.completed = true
            val mediaId = "media-${session.uploadId}"
            // Like the real backend: file the upload into child_media, demoting
            // any previous profile media of the same slot to the library.
            if (session.usageType == "profile_picture" || session.usageType == "profile_video") {
                media.values
                    .filter { it.childId == session.childId && it.usageType == session.usageType }
                    .forEach { it.usageType = "library" }
            }
            media[mediaId] = ServerMedia(
                id = mediaId,
                childId = session.childId,
                mediaType = if (session.mimeType.startsWith("video/")) "video" else "photo",
                usageType = session.usageType,
                filename = session.filename,
                createdAt = System.currentTimeMillis(),
            )
            MediaCompleteResponse(
                uploadId = session.uploadId,
                completed = true,
                mediaId = mediaId,
                url = "https://drive.example/${session.uploadId}",
            )
        }
    }

    override suspend fun submitIntake(request: IntakeSubmitRequest): IntakeSubmitResponse {
        delay(simulatedLatencyMs)
        return mutex.withLock {
            if (request.deviceInstallationId in revokedDeviceIds) {
                throw DeviceRevokedException("Device has been revoked by an administrator.")
            }
            val results = request.submissions.map { submission ->
                val template = intakeTemplates.firstOrNull { it.id == submission.templateId }
                when {
                    submission.childId !in children -> IntakeSubmitResultDto(
                        opId = submission.opId,
                        outcome = IntakeSubmitResultDto.OUTCOME_REJECTED,
                        reason = "Child not found on server",
                    )

                    template == null -> IntakeSubmitResultDto(
                        opId = submission.opId,
                        outcome = IntakeSubmitResultDto.OUTCOME_REJECTED,
                        reason = "Intake template not found",
                    )

                    else -> {
                        val saved = reportAnswers.getOrPut(submission.childId to submission.templateId) {
                            mutableMapOf()
                        }
                        submission.answers.forEach { saved[it.questionId] = it.answerValue }
                        // Profile media answers promote the referenced item, like
                        // the web save action's profile assignment.
                        template.questions
                            .filter { it.fieldType == "profile_photo" || it.fieldType == "profile_video" }
                            .forEach { question ->
                                val answered = submission.answers.firstOrNull { it.questionId == question.id }
                                val item = answered?.answerValue?.let { media[it] } ?: return@forEach
                                val usage = if (question.fieldType == "profile_video") "profile_video" else "profile_picture"
                                media.values
                                    .filter { it.childId == submission.childId && it.usageType == usage && it.id != item.id }
                                    .forEach { it.usageType = "library" }
                                item.usageType = usage
                            }
                        IntakeSubmitResultDto(
                            opId = submission.opId,
                            outcome = IntakeSubmitResultDto.OUTCOME_APPLIED,
                        )
                    }
                }
            }
            IntakeSubmitResponse(results)
        }
    }

    override suspend fun assignProfileMedia(request: MediaAssignRequest): MediaMutationResponse {
        delay(simulatedLatencyMs)
        return mutex.withLock {
            val item = media[request.mediaId]
            if (item == null || item.childId != request.childId || item.mediaType != request.mediaType) {
                throw ApiRequestException(403, "unauthorized", "Unauthorized")
            }
            val usage = if (request.mediaType == "video") "profile_video" else "profile_picture"
            media.values
                .filter { it.childId == request.childId && it.usageType == usage && it.id != item.id }
                .forEach { it.usageType = "library" }
            item.usageType = usage
            MediaMutationResponse(applied = true)
        }
    }

    override suspend fun deleteMedia(request: MediaDeleteRequest): MediaMutationResponse {
        delay(simulatedLatencyMs)
        return mutex.withLock {
            val item = media[request.mediaId]
                ?: throw ApiRequestException(404, "media_not_found", "Media item could not be found.")
            // Cascade like the web delete action: blank intake answers that
            // referenced the file; the profile slot clears via usage removal.
            reportAnswers.values.forEach { answers ->
                answers.entries.filter { it.value == item.id }.forEach { it.setValue("") }
            }
            media.remove(item.id)
            MediaMutationResponse(applied = true)
        }
    }

    /** Test hook: uploads the mock server accepted, keyed by upload id. */
    fun completedUploads(): List<Triple<String, String, String>> =
        sessions.values.filter { it.completed }.map { Triple(it.childId, it.usageType, it.filename) }

    private fun ServerChild.toSnapshot(): ChildSnapshotDto =
        ChildSnapshotDto(
            id = id,
            rolfId = rolfId,
            fields = fields,
            syncVersion = syncVersion,
            profileComplete = profileComplete,
            updatedAt = updatedAt,
        )
}
