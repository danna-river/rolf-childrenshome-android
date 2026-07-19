package org.rolf.field.core.db

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.rolf.field.core.data.childEntityOf
import org.rolf.field.core.model.ChildFields
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class RolfDatabaseSmokeTest {

    private lateinit var db: RolfDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, RolfDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `stores and searches child rows`() = runTest {
        db.countryDao().upsertAll(listOf(CountryEntity("Kenya", "KE")))
        db.childDao().upsert(
            childEntityOf(
                localId = "child-1",
                serverId = "child-1",
                rolfId = "KE-0001",
                fields = ChildFields(
                    firstName = "Amani",
                    lastName = "Ochieng",
                    country = "Kenya",
                    careerAspiration = "Doctor",
                    favoriteSubject = "Science",
                    hobby = "Football",
                ),
            ),
        )

        assertEquals("Amani", db.childDao().getChild("child-1")?.firstName)
        assertEquals(1, db.childDao().observeChildren("KE-0001").first().size)
        assertEquals(1, db.countryDao().getAll().size)
    }

    @Test
    fun `stores intake catalog answers and media library rows`() = runTest {
        db.intakeDao().replaceCatalog(
            templates = listOf(
                IntakeTemplateEntity("t1", "2026 Intake", "all", "active", 1_000L),
            ),
            questions = listOf(
                IntakeQuestionEntity("q1", "t1", "Grade?", "text", "[]", 0),
            ),
        )
        db.intakeDao().upsertAnswers(
            listOf(
                IntakeAnswerEntity(
                    childLocalId = "child-1",
                    questionId = "q1",
                    templateId = "t1",
                    answerValue = "Grade 4",
                    localMediaId = null,
                    serverMediaId = null,
                    dirty = true,
                    updatedAt = 2_000L,
                ),
            ),
        )
        db.childMediaDao().upsert(
            ChildMediaEntity("m1", "child-1", "photo", "profile_picture", "m1.jpg", 3_000L),
        )
        db.mediaOpDao().insert(
            MediaOpEntity(
                opId = "op-1",
                opType = "delete_media",
                mediaId = "m1",
                childServerId = "child-1",
                mediaType = "photo",
                state = "PENDING",
                createdAt = 4_000L,
            ),
        )

        assertEquals(1, db.intakeDao().observeTemplates().first().size)
        assertEquals("Grade 4", db.intakeDao().answersForChild("child-1").single().answerValue)
        assertEquals(1, db.intakeDao().dirtyAnswers().size)
        assertEquals("m1", db.childMediaDao().forChild("child-1").single().id)
        assertEquals(listOf("m1"), db.mediaOpDao().pendingDeleteMediaIds())
    }
}
