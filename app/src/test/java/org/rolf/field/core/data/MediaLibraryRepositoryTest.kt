package org.rolf.field.core.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.rolf.field.core.db.ChildMediaEntity
import org.rolf.field.core.model.Child
import org.rolf.field.core.model.ChildFields
import org.rolf.field.core.model.ChildSyncState
import org.rolf.field.core.model.StaffPermissions
import org.rolf.field.core.sync.api.ChildMediaDto
import org.rolf.field.fakes.FakeChildMediaDao
import org.rolf.field.fakes.FakeIntakeDao
import org.rolf.field.fakes.FakeMediaOpDao

class MediaLibraryRepositoryTest {

    private val childMediaDao = FakeChildMediaDao()
    private val mediaOpDao = FakeMediaOpDao()
    private val intakeDao = FakeIntakeDao()
    private val intake = IntakeRepository(intakeDao, clock = { 1_000L })
    private val repository = MediaLibraryRepository(childMediaDao, mediaOpDao, intake, clock = { 1_000L })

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

    private fun media(
        id: String,
        childServerId: String = "c1",
        mediaType: String = "photo",
        usageType: String = "library",
    ) = ChildMediaEntity(
        id = id,
        childServerId = childServerId,
        mediaType = mediaType,
        usageType = usageType,
        filename = "$id.jpg",
        createdAtMillis = 0,
    )

    @Test
    fun `set as profile promotes the item and demotes the old profile media`() = runTest {
        childMediaDao.upsertAll(
            listOf(
                media("m1", usageType = "profile_picture"),
                media("m2"),
            ),
        )

        val result = repository.setAsProfile(kenyaStaff, child, "m2")

        assertEquals(LibraryActionResult.Queued, result)
        assertEquals("profile_picture", childMediaDao.getById("m2")?.usageType)
        assertEquals("library", childMediaDao.getById("m1")?.usageType)
        val op = mediaOpDao.pendingInOrder().single()
        assertEquals("assign_profile_media", op.opType)
        assertEquals("m2", op.mediaId)
    }

    @Test
    fun `set as profile video only demotes the video slot`() = runTest {
        childMediaDao.upsertAll(
            listOf(
                media("photo", usageType = "profile_picture"),
                media("v1", mediaType = "video", usageType = "profile_video"),
                media("v2", mediaType = "video"),
            ),
        )

        repository.setAsProfile(kenyaStaff, child, "v2")

        assertEquals("profile_video", childMediaDao.getById("v2")?.usageType)
        assertEquals("library", childMediaDao.getById("v1")?.usageType)
        assertEquals("profile_picture", childMediaDao.getById("photo")?.usageType)
    }

    @Test
    fun `media belonging to another child is rejected before queueing`() = runTest {
        childMediaDao.upsert(media("m1", childServerId = "someone-else"))

        val result = repository.setAsProfile(kenyaStaff, child, "m1")

        assertEquals(LibraryActionResult.Invalid, result)
        assertTrue(mediaOpDao.pendingInOrder().isEmpty())
    }

    @Test
    fun `staff outside the child country cannot mutate the library`() = runTest {
        childMediaDao.upsert(media("m1"))
        val ugandaStaff = StaffPermissions("staff", listOf("Uganda"))

        assertEquals(LibraryActionResult.Unauthorized, repository.setAsProfile(ugandaStaff, child, "m1"))
        assertEquals(LibraryActionResult.Unauthorized, repository.deleteMedia(ugandaStaff, child, "m1"))
        assertTrue(mediaOpDao.pendingInOrder().isEmpty())
        assertEquals("library", childMediaDao.getById("m1")?.usageType)
    }

    @Test
    fun `delete removes the row, clears intake answers, and queues the op`() = runTest {
        childMediaDao.upsert(media("m1"))
        intake.saveForm(
            permissions = kenyaStaff,
            child = child,
            templateId = "t1",
            drafts = mapOf("q-media" to IntakeAnswerDraft.ExistingMedia("m1")),
        )

        val result = repository.deleteMedia(kenyaStaff, child, "m1")

        assertEquals(LibraryActionResult.Queued, result)
        assertNull(childMediaDao.getById("m1"))
        assertEquals("", intakeDao.answersForChild("c1").single().answerValue)
        assertEquals("delete_media", mediaOpDao.pendingInOrder().single().opType)
    }

    @Test
    fun `snapshot keeps queued deletes hidden and reapplies queued assignments`() = runTest {
        childMediaDao.upsertAll(listOf(media("m1", usageType = "profile_picture"), media("m2")))
        repository.deleteMedia(kenyaStaff, child, "m1")
        repository.setAsProfile(kenyaStaff, child, "m2")

        // The server has not applied either op yet; its snapshot still says
        // m1 is the profile picture and m2 a library item.
        repository.applyServerMedia(
            listOf(
                ChildMediaDto("m1", "c1", "photo", "profile_picture", "m1.jpg", 0),
                ChildMediaDto("m2", "c1", "photo", "library", "m2.jpg", 0),
            ),
        )

        assertNull(childMediaDao.getById("m1"))
        assertEquals("profile_picture", childMediaDao.getById("m2")?.usageType)
    }
}
