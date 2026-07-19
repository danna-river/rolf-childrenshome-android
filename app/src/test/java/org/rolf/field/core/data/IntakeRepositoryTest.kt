package org.rolf.field.core.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.rolf.field.core.model.Child
import org.rolf.field.core.model.ChildFields
import org.rolf.field.core.model.ChildSyncState
import org.rolf.field.core.model.StaffPermissions
import org.rolf.field.core.sync.api.ProgressReportDto
import org.rolf.field.core.sync.api.ReportAnswerDto
import org.rolf.field.fakes.FakeIntakeDao

class IntakeRepositoryTest {

    private val dao = FakeIntakeDao()
    private val repository = IntakeRepository(dao, clock = { 1_000L })

    private val kenyaStaff = StaffPermissions("staff", listOf("Kenya"))
    private val child = Child(
        localId = "c1",
        serverId = "c1",
        rolfId = "KE-0001",
        fields = ChildFields(firstName = "Amani", lastName = "Ochieng", country = "Kenya"),
        photoThumbPath = null,
        syncVersion = 1,
        syncState = ChildSyncState.SYNCED,
        updatedAt = 0,
    )

    @Test
    fun `saveForm persists changed answers as dirty and skips unchanged ones`() = runTest {
        repository.saveForm(
            permissions = kenyaStaff,
            child = child,
            templateId = "t1",
            drafts = mapOf("q1" to IntakeAnswerDraft.Text("Grade 4")),
        )
        // Second save with the same value and one new answer.
        repository.markSubmitted("c1", listOf("q1"))
        repository.saveForm(
            permissions = kenyaStaff,
            child = child,
            templateId = "t1",
            drafts = mapOf(
                "q1" to IntakeAnswerDraft.Text("Grade 4"),
                "q2" to IntakeAnswerDraft.Text("Yes"),
            ),
        )

        val rows = dao.answersForChild("c1").associateBy { it.questionId }
        assertEquals("Grade 4", rows.getValue("q1").answerValue)
        assertTrue(!rows.getValue("q1").dirty) // unchanged answer kept its clean state
        assertTrue(rows.getValue("q2").dirty)
    }

    @Test
    fun `saveForm refuses staff outside the child country`() = runTest {
        val result = repository.saveForm(
            permissions = StaffPermissions("staff", listOf("Uganda")),
            child = child,
            templateId = "t1",
            drafts = mapOf("q1" to IntakeAnswerDraft.Text("Nope")),
        )
        assertEquals(SaveIntakeResult.Unauthorized, result)
        assertTrue(dao.answersForChild("c1").isEmpty())
    }

    @Test
    fun `admin can save regardless of country`() = runTest {
        val result = repository.saveForm(
            permissions = StaffPermissions("admin", emptyList()),
            child = child,
            templateId = "t1",
            drafts = mapOf("q1" to IntakeAnswerDraft.Text("Ok")),
        )
        assertEquals(SaveIntakeResult.Saved, result)
    }

    @Test
    fun `captured answers wait for their upload before submitting`() = runTest {
        repository.saveForm(
            permissions = kenyaStaff,
            child = child,
            templateId = "t1",
            drafts = mapOf(
                "q-text" to IntakeAnswerDraft.Text("Hello"),
                "q-media" to IntakeAnswerDraft.Capture("pending-1"),
            ),
        )

        // Before the upload confirms only the text answer is sendable.
        val first = repository.pendingSubmissions().single()
        assertEquals(mapOf("q-text" to "Hello"), first.answers)

        repository.recordUploadedMedia("pending-1", "media-9")
        val second = repository.pendingSubmissions().single()
        assertEquals("media-9", second.answers.getValue("q-media"))

        repository.markSubmitted("c1", second.answers.keys)
        val settled = dao.answersForChild("c1").first { it.questionId == "q-media" }
        assertEquals("media-9", settled.answerValue)
        assertNull(settled.localMediaId)
        assertTrue(!settled.dirty)
        assertTrue(repository.pendingSubmissions().isEmpty())
    }

    @Test
    fun `clearAnswersForMedia blanks and unlocks referencing answers`() = runTest {
        repository.saveForm(
            permissions = kenyaStaff,
            child = child,
            templateId = "t1",
            drafts = mapOf("q-media" to IntakeAnswerDraft.ExistingMedia("media-7")),
        )

        repository.clearAnswersForMedia("media-7")

        val row = dao.answersForChild("c1").single()
        assertEquals("", row.answerValue)
        assertTrue(!row.dirty)
    }

    @Test
    fun `server answers merge without clobbering dirty local rows`() = runTest {
        repository.saveForm(
            permissions = kenyaStaff,
            child = child,
            templateId = "t1",
            drafts = mapOf("q1" to IntakeAnswerDraft.Text("Local edit")),
        )

        repository.applyServerAnswers(
            listOf(
                ProgressReportDto(
                    id = "r1",
                    childId = "c1",
                    templateId = "t1",
                    answers = listOf(
                        ReportAnswerDto("q1", "Server value"),
                        ReportAnswerDto("q2", "New from web"),
                    ),
                ),
            ),
            localIdForServerId = { it },
        )

        val rows = dao.answersForChild("c1").associateBy { it.questionId }
        assertEquals("Local edit", rows.getValue("q1").answerValue)
        assertEquals("New from web", rows.getValue("q2").answerValue)
        assertTrue(!rows.getValue("q2").dirty)
    }
}
