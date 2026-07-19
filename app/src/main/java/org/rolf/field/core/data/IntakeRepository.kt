package org.rolf.field.core.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import org.rolf.field.core.db.IntakeAnswerEntity
import org.rolf.field.core.db.IntakeDao
import org.rolf.field.core.db.IntakeQuestionEntity
import org.rolf.field.core.db.IntakeTemplateEntity
import org.rolf.field.core.model.Child
import org.rolf.field.core.model.IntakeFieldType
import org.rolf.field.core.model.IntakeQuestion
import org.rolf.field.core.model.IntakeTemplate
import org.rolf.field.core.model.StaffPermissions
import org.rolf.field.core.sync.api.IntakeTemplateDto
import org.rolf.field.core.sync.api.ProgressReportDto

/** One answer as staged by the form UI before saving. */
sealed interface IntakeAnswerDraft {
    /** Text-like answers: text, number, date, boolean (Yes/No), select. */
    data class Text(val value: String) : IntakeAnswerDraft

    /** An answer pointing at media the server already has (suggestion or library pick). */
    data class ExistingMedia(val serverMediaId: String) : IntakeAnswerDraft

    /** A fresh capture already queued in pending_media. */
    data class Capture(val localMediaId: String) : IntakeAnswerDraft
}

sealed interface SaveIntakeResult {
    data object Saved : SaveIntakeResult
    data object Unauthorized : SaveIntakeResult
}

/**
 * Offline intake forms: templates/questions sync down with bootstrap, answers
 * save locally first and upload during sync. Saved answers lock exactly like
 * the web form; media answers link to pending captures until upload confirms.
 */
class IntakeRepository(
    private val intakeDao: IntakeDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    fun observeTemplates(): Flow<List<IntakeTemplate>> =
        combine(intakeDao.observeTemplates(), intakeDao.observeQuestions()) { templates, questions ->
            val questionsByTemplate = questions.groupBy { it.templateId }
            templates.map { it.toDomain(questionsByTemplate[it.id].orEmpty()) }
        }

    fun observeAnswers(childLocalId: String): Flow<List<IntakeAnswerEntity>> =
        intakeDao.observeAnswers(childLocalId)

    /**
     * Persists one form save: every changed answer becomes a locked local row
     * queued for the next sync. Media captures must already be queued in
     * pending_media by the caller; suggestions save their server media id.
     */
    suspend fun saveForm(
        permissions: StaffPermissions,
        child: Child,
        templateId: String,
        drafts: Map<String, IntakeAnswerDraft>,
    ): SaveIntakeResult {
        if (!permissions.canManageCountry(child.fields.country)) return SaveIntakeResult.Unauthorized

        val existing = intakeDao.answersForChild(child.localId).associateBy { it.questionId }
        val now = clock()
        val rows = drafts.mapNotNull { (questionId, draft) ->
            val current = existing[questionId]
            when (draft) {
                is IntakeAnswerDraft.Text -> {
                    if (current != null && current.answerValue == draft.value && current.localMediaId == null) {
                        null // Unchanged; keep its sync state.
                    } else {
                        IntakeAnswerEntity(
                            childLocalId = child.localId,
                            questionId = questionId,
                            templateId = templateId,
                            answerValue = draft.value,
                            localMediaId = null,
                            serverMediaId = null,
                            dirty = true,
                            updatedAt = now,
                        )
                    }
                }

                is IntakeAnswerDraft.ExistingMedia -> {
                    if (current != null && current.answerValue == draft.serverMediaId) {
                        null
                    } else {
                        IntakeAnswerEntity(
                            childLocalId = child.localId,
                            questionId = questionId,
                            templateId = templateId,
                            answerValue = draft.serverMediaId,
                            localMediaId = null,
                            serverMediaId = null,
                            dirty = true,
                            updatedAt = now,
                        )
                    }
                }

                is IntakeAnswerDraft.Capture -> IntakeAnswerEntity(
                    childLocalId = child.localId,
                    questionId = questionId,
                    templateId = templateId,
                    answerValue = "",
                    localMediaId = draft.localMediaId,
                    serverMediaId = null,
                    dirty = true,
                    updatedAt = now,
                )
            }
        }
        if (rows.isNotEmpty()) intakeDao.upsertAnswers(rows)
        return SaveIntakeResult.Saved
    }

    /** Called when a queued capture finishes uploading and has a server id. */
    suspend fun recordUploadedMedia(localMediaId: String, serverMediaId: String) {
        val rows = intakeDao.answersForLocalMedia(localMediaId)
        if (rows.isEmpty()) return
        intakeDao.upsertAnswers(rows.map { it.copy(serverMediaId = serverMediaId) })
    }

    /** Mirror of the web delete cascade: blank answers referencing the file. */
    suspend fun clearAnswersForMedia(serverMediaId: String) {
        val rows = intakeDao.answersForServerMedia(serverMediaId)
        if (rows.isEmpty()) return
        intakeDao.upsertAnswers(
            rows.map {
                it.copy(
                    answerValue = "",
                    localMediaId = null,
                    serverMediaId = null,
                    dirty = false,
                    updatedAt = clock(),
                )
            },
        )
    }

    /**
     * Dirty answers ready for upload, grouped per (child, template). Captures
     * whose upload has not confirmed yet stay back until they resolve.
     */
    suspend fun pendingSubmissions(): List<PendingIntakeSubmission> =
        intakeDao.dirtyAnswers()
            .filter { it.localMediaId == null || it.serverMediaId != null }
            .groupBy { it.childLocalId to it.templateId }
            .map { (key, rows) ->
                PendingIntakeSubmission(
                    childLocalId = key.first,
                    templateId = key.second,
                    answers = rows.associate {
                        it.questionId to (it.serverMediaId ?: it.answerValue)
                    },
                )
            }

    /** Marks a submitted batch clean; uploaded captures settle on their server id. */
    suspend fun markSubmitted(childLocalId: String, questionIds: Collection<String>) {
        val rows = intakeDao.answersForChild(childLocalId)
            .filter { it.questionId in questionIds }
            .map {
                it.copy(
                    answerValue = it.serverMediaId ?: it.answerValue,
                    localMediaId = null,
                    serverMediaId = null,
                    dirty = false,
                )
            }
        if (rows.isNotEmpty()) intakeDao.upsertAnswers(rows)
    }

    /** Replaces the local template/question catalog with the bootstrap copy. */
    suspend fun applyServerCatalog(templates: List<IntakeTemplateDto>) {
        intakeDao.replaceCatalog(
            templates.map {
                IntakeTemplateEntity(
                    id = it.id,
                    title = it.title,
                    country = it.country,
                    status = it.status,
                    createdAtMillis = it.createdAt,
                )
            },
            templates.flatMap { template ->
                template.questions.map { question ->
                    IntakeQuestionEntity(
                        id = question.id,
                        templateId = template.id,
                        questionText = question.questionText,
                        fieldType = question.fieldType,
                        choicesJson = RolfJson.encodeToString(
                            ListSerializer(String.serializer()),
                            question.choices.orEmpty(),
                        ),
                        sortOrder = question.sortOrder,
                    )
                }
            },
        )
    }

    /**
     * Merges server-saved answers into the local store. Dirty local rows win
     * until they upload, exactly like child snapshots preserve local edits.
     */
    suspend fun applyServerAnswers(
        reports: List<ProgressReportDto>,
        localIdForServerId: (String) -> String?,
    ) {
        val now = clock()
        for (report in reports) {
            val childLocalId = localIdForServerId(report.childId) ?: continue
            val dirtyQuestionIds = intakeDao.answersForChild(childLocalId)
                .filter { it.dirty }
                .map { it.questionId }
                .toSet()
            val rows = report.answers
                .filter { it.questionId !in dirtyQuestionIds }
                .map {
                    IntakeAnswerEntity(
                        childLocalId = childLocalId,
                        questionId = it.questionId,
                        templateId = report.templateId,
                        answerValue = it.answerValue,
                        localMediaId = null,
                        serverMediaId = null,
                        dirty = false,
                        updatedAt = now,
                    )
                }
            if (rows.isNotEmpty()) intakeDao.upsertAnswers(rows)
        }
    }
}

data class PendingIntakeSubmission(
    val childLocalId: String,
    val templateId: String,
    /** questionId → final answer value (text or server media id). */
    val answers: Map<String, String>,
)

private fun IntakeTemplateEntity.toDomain(questions: List<IntakeQuestionEntity>): IntakeTemplate =
    IntakeTemplate(
        id = id,
        title = title,
        country = country,
        status = status,
        createdAtMillis = createdAtMillis,
        questions = questions
            .sortedBy { it.sortOrder }
            .map {
                IntakeQuestion(
                    id = it.id,
                    templateId = it.templateId,
                    questionText = it.questionText,
                    fieldType = IntakeFieldType.fromWire(it.fieldType),
                    choices = runCatching {
                        RolfJson.decodeFromString(
                            ListSerializer(String.serializer()),
                            it.choicesJson,
                        )
                    }.getOrDefault(emptyList()),
                    sortOrder = it.sortOrder,
                )
            },
    )
