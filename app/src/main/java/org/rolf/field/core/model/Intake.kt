package org.rolf.field.core.model

/**
 * Intake form field types, exactly the set the web settings editor can create
 * (settings/components/intake-types.ts). `media_*` uploads go to the child's
 * library only; `profile_*` uploads additionally become the child's profile
 * photo / video on save.
 */
enum class IntakeFieldType(val wire: String) {
    TEXT("text"),
    NUMBER("number"),
    DATE("date"),
    BOOLEAN("boolean"),
    SELECT("select"),
    MEDIA_PHOTO("media_photo"),
    MEDIA_VIDEO("media_video"),
    PROFILE_PHOTO("profile_photo"),
    PROFILE_VIDEO("profile_video");

    val isMedia: Boolean
        get() = this in setOf(MEDIA_PHOTO, MEDIA_VIDEO, PROFILE_PHOTO, PROFILE_VIDEO)

    val isProfileMedia: Boolean
        get() = this == PROFILE_PHOTO || this == PROFILE_VIDEO

    val isVideo: Boolean
        get() = this == MEDIA_VIDEO || this == PROFILE_VIDEO

    /** What a capture for this field becomes on the child record. */
    val mediaUsage: PendingMediaUsage
        get() = when (this) {
            PROFILE_PHOTO -> PendingMediaUsage.PROFILE_PICTURE
            PROFILE_VIDEO -> PendingMediaUsage.PROFILE_VIDEO
            else -> PendingMediaUsage.LIBRARY
        }

    val mediaType: PendingMediaType
        get() = if (isVideo) PendingMediaType.VIDEO else PendingMediaType.PHOTO

    companion object {
        fun fromWire(value: String): IntakeFieldType =
            entries.firstOrNull { it.wire == value } ?: TEXT
    }
}

/** One question of an intake template, ordered by sortOrder. */
data class IntakeQuestion(
    val id: String,
    val templateId: String,
    val questionText: String,
    val fieldType: IntakeFieldType,
    val choices: List<String>,
    val sortOrder: Int,
)

/** An intake template with its questions, as synced from the server. */
data class IntakeTemplate(
    val id: String,
    val title: String,
    /** Country name, or "all". */
    val country: String,
    /** active | inactive. */
    val status: String,
    val createdAtMillis: Long,
    val questions: List<IntakeQuestion>,
)

/** How one saved answer is displayed and locked in the form. */
data class IntakeAnswer(
    val questionId: String,
    /** Server answer value: text, or a child_media id for media questions. */
    val value: String,
    /** Pending-media id when the answer is a capture still waiting to upload. */
    val localMediaId: String?,
) {
    val isAnswered: Boolean get() = value.isNotBlank() || localMediaId != null
}

/**
 * One form on a child profile after eligibility evaluation — the Android
 * equivalent of the web's EligibleIntakeForm rows.
 */
data class EligibleIntakeForm(
    val template: IntakeTemplate,
    val answers: Map<String, IntakeAnswer>,
    /** Question ids whose saved answers are locked (non-blank saved value). */
    val lockedQuestionIds: Set<String>,
    /** questionId → capture time for answers pre-filled from a recent profile upload. */
    val suggestedMedia: Map<String, Long>,
    val isCompleted: Boolean,
    val isLatest: Boolean,
) {
    val answeredCount: Int
        get() = template.questions.count { answers[it.id]?.isAnswered == true }
}

/** Full intake evaluation for one child. */
data class IntakeEvaluation(
    val eligibleForms: List<EligibleIntakeForm>,
    /** True when every eligible form from this or last year is completed. */
    val latestCompleted: Boolean,
) {
    companion object {
        val EMPTY = IntakeEvaluation(emptyList(), latestCompleted = true)
    }
}
