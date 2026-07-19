package org.rolf.field.core.data

import java.util.Calendar
import org.rolf.field.core.db.IntakeAnswerEntity
import org.rolf.field.core.model.ChildMediaItem
import org.rolf.field.core.model.EligibleIntakeForm
import org.rolf.field.core.model.IntakeAnswer
import org.rolf.field.core.model.IntakeEvaluation
import org.rolf.field.core.model.IntakeFieldType
import org.rolf.field.core.model.IntakeTemplate
import org.rolf.field.core.model.PendingMediaUsage

/*
 * Intake form eligibility, ported from the web's getEligibleIntakeForms
 * (children/[id]/intake-actions.ts) so both apps agree on which forms a child
 * gets, which answers are locked, and whether the latest window is complete.
 * Pure functions over the offline cache, unit-tested on the JVM.
 */

private const val SUGGESTION_WINDOW_MS: Long = 1000L * 60 * 60 * 24 * 30

fun evaluateIntake(
    templates: List<IntakeTemplate>,
    answers: List<IntakeAnswerEntity>,
    childCountry: String,
    joinedYear: Int?,
    childMedia: List<ChildMediaItem>,
    nowEpochMillis: Long = System.currentTimeMillis(),
): IntakeEvaluation {
    val now = Calendar.getInstance().apply { timeInMillis = nowEpochMillis }
    val currentYear = now.get(Calendar.YEAR)
    val answersByQuestion = answers.associateBy { it.questionId }

    // Most recent profile photo/video uploaded within the last month, offered
    // as a pre-fill for blank profile_* questions like on the web.
    fun recentProfile(usage: PendingMediaUsage): ChildMediaItem? =
        childMedia
            .filter { it.usageType == usage.wire }
            .filter { nowEpochMillis - it.createdAtMillis <= SUGGESTION_WINDOW_MS }
            .maxByOrNull { it.createdAtMillis }

    val recentPhoto = recentProfile(PendingMediaUsage.PROFILE_PICTURE)
    val recentVideo = recentProfile(PendingMediaUsage.PROFILE_VIDEO)

    val eligible = templates
        .sortedByDescending { it.createdAtMillis }
        .mapNotNull { template ->
            if (template.status == "inactive") return@mapNotNull null

            val isTargetRegion = template.country == "all" || template.country == childCountry
            val templateYear = Calendar.getInstance()
                .apply { timeInMillis = template.createdAtMillis }
                .get(Calendar.YEAR)
            val isTimelineEligible = joinedYear == null || templateYear >= joinedYear
            if (!isTargetRegion || !isTimelineEligible) return@mapNotNull null

            val viewAnswers = mutableMapOf<String, IntakeAnswer>()
            val locked = mutableSetOf<String>()
            val suggested = mutableMapOf<String, Long>()

            template.questions.forEach { question ->
                val saved = answersByQuestion[question.id]
                val savedAnswer = IntakeAnswer(
                    questionId = question.id,
                    value = saved?.answerValue.orEmpty(),
                    localMediaId = saved?.localMediaId,
                )
                if (savedAnswer.isAnswered) locked += question.id

                if (question.fieldType.isMedia && !savedAnswer.isAnswered &&
                    question.fieldType.isProfileMedia
                ) {
                    val suggestion =
                        if (question.fieldType == IntakeFieldType.PROFILE_PHOTO) recentPhoto else recentVideo
                    if (suggestion != null) {
                        viewAnswers[question.id] = IntakeAnswer(
                            questionId = question.id,
                            value = suggestion.id,
                            localMediaId = null,
                        )
                        suggested[question.id] = suggestion.createdAtMillis
                        return@forEach
                    }
                }
                viewAnswers[question.id] = savedAnswer
            }

            // Completion counts saved answers only — a suggested pre-fill does
            // not finish a form until staff saves it.
            val isCompleted = template.questions.isNotEmpty() && template.questions.all { question ->
                val saved = answersByQuestion[question.id]
                saved != null && (saved.answerValue.isNotBlank() || saved.localMediaId != null)
            }

            EligibleIntakeForm(
                template = template,
                answers = viewAnswers,
                lockedQuestionIds = locked,
                suggestedMedia = suggested,
                isCompleted = isCompleted,
                isLatest = false,
            )
        }
        .mapIndexed { index, form -> if (index == 0) form.copy(isLatest = true) else form }

    val templateYearOf = { form: EligibleIntakeForm ->
        Calendar.getInstance()
            .apply { timeInMillis = form.template.createdAtMillis }
            .get(Calendar.YEAR)
    }
    val targetWindow = eligible.filter {
        val year = templateYearOf(it)
        year == currentYear || year == currentYear - 1
    }
    val latestCompleted = targetWindow.isEmpty() || targetWindow.all { it.isCompleted }

    return IntakeEvaluation(eligibleForms = eligible, latestCompleted = latestCompleted)
}
