package org.rolf.field.core.data

import java.util.Calendar
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.rolf.field.core.db.IntakeAnswerEntity
import org.rolf.field.core.model.ChildMediaItem
import org.rolf.field.core.model.IntakeFieldType
import org.rolf.field.core.model.IntakeQuestion
import org.rolf.field.core.model.IntakeTemplate

class IntakeEligibilityTest {

    private val now: Long = Calendar.getInstance().apply {
        clear()
        set(2026, Calendar.JULY, 18, 12, 0, 0)
    }.timeInMillis

    private fun yearMillis(year: Int): Long = Calendar.getInstance().apply {
        clear()
        set(year, Calendar.FEBRUARY, 1, 12, 0, 0)
    }.timeInMillis

    private fun question(
        id: String,
        templateId: String,
        type: IntakeFieldType = IntakeFieldType.TEXT,
        order: Int = 0,
    ) = IntakeQuestion(
        id = id,
        templateId = templateId,
        questionText = "Q $id",
        fieldType = type,
        choices = emptyList(),
        sortOrder = order,
    )

    private fun template(
        id: String,
        year: Int,
        country: String = "all",
        status: String = "active",
        questions: List<IntakeQuestion>,
    ) = IntakeTemplate(
        id = id,
        title = "Form $id",
        country = country,
        status = status,
        createdAtMillis = yearMillis(year),
        questions = questions,
    )

    private fun answer(
        questionId: String,
        value: String,
        templateId: String = "t",
        localMediaId: String? = null,
    ) = IntakeAnswerEntity(
        childLocalId = "c1",
        questionId = questionId,
        templateId = templateId,
        answerValue = value,
        localMediaId = localMediaId,
        serverMediaId = null,
        dirty = false,
        updatedAt = 0,
    )

    @Test
    fun `inactive and other-country templates are excluded`() {
        val result = evaluateIntake(
            templates = listOf(
                template("a", 2026, questions = listOf(question("q1", "a"))),
                template("b", 2026, country = "Kenya", questions = listOf(question("q2", "b"))),
                template("c", 2026, country = "Uganda", questions = listOf(question("q3", "c"))),
                template("d", 2026, status = "inactive", questions = listOf(question("q4", "d"))),
            ),
            answers = emptyList(),
            childCountry = "Kenya",
            joinedYear = null,
            childMedia = emptyList(),
            nowEpochMillis = now,
        )
        assertEquals(listOf("a", "b"), result.eligibleForms.map { it.template.id })
    }

    @Test
    fun `templates older than the join year are excluded`() {
        val result = evaluateIntake(
            templates = listOf(
                template("old", 2021, questions = listOf(question("q1", "old"))),
                template("new", 2024, questions = listOf(question("q2", "new"))),
            ),
            answers = emptyList(),
            childCountry = "Kenya",
            joinedYear = 2022,
            childMedia = emptyList(),
            nowEpochMillis = now,
        )
        assertEquals(listOf("new"), result.eligibleForms.map { it.template.id })
    }

    @Test
    fun `newest eligible form is marked latest`() {
        val result = evaluateIntake(
            templates = listOf(
                template("older", 2024, questions = listOf(question("q1", "older"))),
                template("newest", 2026, questions = listOf(question("q2", "newest"))),
            ),
            answers = emptyList(),
            childCountry = "Kenya",
            joinedYear = null,
            childMedia = emptyList(),
            nowEpochMillis = now,
        )
        assertEquals("newest", result.eligibleForms.first().template.id)
        assertTrue(result.eligibleForms.first().isLatest)
        assertFalse(result.eligibleForms.last().isLatest)
    }

    @Test
    fun `saved answers lock questions and complete forms`() {
        val questions = listOf(
            question("q1", "t", order = 0),
            question("q2", "t", type = IntakeFieldType.MEDIA_PHOTO, order = 1),
        )
        val result = evaluateIntake(
            templates = listOf(template("t", 2026, questions = questions)),
            answers = listOf(
                answer("q1", "Grade 4"),
                // A capture still waiting to upload counts as answered.
                answer("q2", "", localMediaId = "pending-1"),
            ),
            childCountry = "Kenya",
            joinedYear = null,
            childMedia = emptyList(),
            nowEpochMillis = now,
        )
        val form = result.eligibleForms.single()
        assertEquals(setOf("q1", "q2"), form.lockedQuestionIds)
        assertTrue(form.isCompleted)
        assertEquals(2, form.answeredCount)
        assertTrue(result.latestCompleted)
    }

    @Test
    fun `latest completed only considers current and previous year forms`() {
        val incompleteOld = template("old", 2023, questions = listOf(question("q1", "old")))
        val completeCurrent = template("cur", 2026, questions = listOf(question("q2", "cur")))
        val result = evaluateIntake(
            templates = listOf(incompleteOld, completeCurrent),
            answers = listOf(answer("q2", "Done", templateId = "cur")),
            childCountry = "Kenya",
            joinedYear = null,
            childMedia = emptyList(),
            nowEpochMillis = now,
        )
        // The 2023 form is still pending, but it sits outside the two-year
        // window, so the header pill stays green.
        assertFalse(result.eligibleForms.first { it.template.id == "old" }.isCompleted)
        assertTrue(result.latestCompleted)
    }

    @Test
    fun `recent profile media prefills blank profile questions`() {
        val questions = listOf(
            question("photo", "t", type = IntakeFieldType.PROFILE_PHOTO),
            question("video", "t", type = IntakeFieldType.PROFILE_VIDEO),
        )
        val recent = ChildMediaItem(
            id = "m-new",
            childServerId = "c1",
            mediaType = "photo",
            usageType = "profile_picture",
            filename = "new.jpg",
            createdAtMillis = now - TimeUnit.DAYS.toMillis(10),
        )
        val stale = ChildMediaItem(
            id = "m-old",
            childServerId = "c1",
            mediaType = "video",
            usageType = "profile_video",
            filename = "old.mp4",
            createdAtMillis = now - TimeUnit.DAYS.toMillis(90),
        )
        val result = evaluateIntake(
            templates = listOf(template("t", 2026, questions = questions)),
            answers = emptyList(),
            childCountry = "Kenya",
            joinedYear = null,
            childMedia = listOf(recent, stale),
            nowEpochMillis = now,
        )
        val form = result.eligibleForms.single()
        assertEquals("m-new", form.answers.getValue("photo").value)
        assertTrue(form.suggestedMedia.containsKey("photo"))
        // The 90-day-old video is outside the one-month suggestion window.
        assertEquals("", form.answers.getValue("video").value)
        assertFalse(form.suggestedMedia.containsKey("video"))
        // Suggestions do not lock or complete anything until saved.
        assertTrue(form.lockedQuestionIds.isEmpty())
        assertFalse(form.isCompleted)
    }
}
