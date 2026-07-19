package org.rolf.field.core.sync

import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.rolf.field.core.data.ChildRepository
import org.rolf.field.core.data.CreateChildResult
import org.rolf.field.core.data.IntakeAnswerDraft
import org.rolf.field.core.data.IntakeRepository
import org.rolf.field.core.data.MediaLibraryRepository
import org.rolf.field.core.data.MediaRepository
import org.rolf.field.core.data.toDomain
import org.rolf.field.core.data.toFields
import org.rolf.field.core.model.ChildFields
import org.rolf.field.core.model.ChildSyncState
import org.rolf.field.core.model.PendingMediaType
import org.rolf.field.core.model.PendingMediaUsage
import org.rolf.field.core.model.StaffPermissions
import org.rolf.field.core.security.MediaCipher
import org.rolf.field.core.sync.api.MockRolfApi
import org.rolf.field.fakes.FakeChildDao
import org.rolf.field.fakes.FakeChildMediaDao
import org.rolf.field.fakes.FakeConflictDao
import org.rolf.field.fakes.FakeCountryDao
import org.rolf.field.fakes.FakeIntakeDao
import org.rolf.field.fakes.FakeMediaOpDao
import org.rolf.field.fakes.FakeOutboxDao
import org.rolf.field.fakes.FakePendingMediaDao
import org.rolf.field.fakes.FakeSessionStore

class SyncEngineTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private data class Harness(
        val api: MockRolfApi,
        val childDao: FakeChildDao,
        val countryDao: FakeCountryDao,
        val outboxDao: FakeOutboxDao,
        val conflictDao: FakeConflictDao,
        val mediaDao: FakePendingMediaDao,
        val intakeDao: FakeIntakeDao,
        val childMediaDao: FakeChildMediaDao,
        val mediaOpDao: FakeMediaOpDao,
        val children: ChildRepository,
        val media: MediaRepository,
        val intake: IntakeRepository,
        val library: MediaLibraryRepository,
        val session: FakeSessionStore,
        val engine: SyncEngine,
    )

    private val staffPermissions = StaffPermissions("staff", listOf("Kenya", "Uganda"))

    private fun harness(): Harness {
        val api = MockRolfApi(simulatedLatencyMs = 0)
        val childDao = FakeChildDao()
        val countryDao = FakeCountryDao()
        val outboxDao = FakeOutboxDao()
        val conflictDao = FakeConflictDao()
        val mediaDao = FakePendingMediaDao()
        val intakeDao = FakeIntakeDao()
        val childMediaDao = FakeChildMediaDao()
        val mediaOpDao = FakeMediaOpDao()
        val children = ChildRepository(childDao, countryDao, outboxDao)
        val session = FakeSessionStore()
        val media = MediaRepository(
            dao = mediaDao,
            cipher = MediaCipher { SecretKeySpec(ByteArray(32) { it.toByte() }, "AES") },
            mediaDir = tmp.newFolder("media"),
        )
        val intake = IntakeRepository(intakeDao)
        val library = MediaLibraryRepository(childMediaDao, mediaOpDao, intake)
        val engine = SyncEngine(
            api = api,
            childDao = childDao,
            countryDao = countryDao,
            outboxDao = outboxDao,
            conflictDao = conflictDao,
            mediaOpDao = mediaOpDao,
            children = children,
            media = media,
            intake = intake,
            library = library,
            session = session,
        )
        return Harness(
            api, childDao, countryDao, outboxDao, conflictDao, mediaDao,
            intakeDao, childMediaDao, mediaOpDao,
            children, media, intake, library, session, engine,
        )
    }

    @Test
    fun `bootstrap seeds snapshot country config and session`() = runTest {
        val h = harness()

        val result = h.engine.runSync("Pixel", "test")

        assertTrue(result is SyncResult.Success)
        assertEquals(5, h.childDao.observeChildren("").first().size)
        assertEquals(2, h.countryDao.getAll().size)
        assertTrue(h.session.current().enrolled)
    }

    @Test
    fun `applied offline create clears outbox and preserves local id after snapshot`() = runTest {
        val h = harness()
        h.engine.runSync("Pixel", "test")

        val created = h.children.createChild(
            ChildFields(
                firstName = "New",
                lastName = "Child",
                birthYear = 2016,
                birthMonth = 4,
                birthDay = 3,
                country = "Kenya",
                dateJoined = "2024-02-01",
                careerAspiration = "Teacher",
                favoriteSubject = "Language",
                hobby = "Reading",
            ),
        )
        val localId = (created as CreateChildResult.Queued).localId

        val result = h.engine.runSync("Pixel", "test") as SyncResult.Success

        val child = h.childDao.getChild(localId)
        assertEquals(1, result.applied)
        assertTrue(h.outboxDao.pendingInOrder().isEmpty())
        assertNotNull(child?.serverId)
        assertEquals("KE-0019", child?.rolfId)
        assertEquals(ChildSyncState.SYNCED.name, child?.syncState)
    }

    @Test
    fun `media for an offline-created child uploads after the create applies`() = runTest {
        val h = harness()
        h.engine.runSync("Pixel", "test")

        val created = h.children.createChild(
            ChildFields(
                firstName = "New",
                lastName = "Child",
                country = "Kenya",
                dateJoined = "2024-02-01",
                careerAspiration = "Teacher",
                favoriteSubject = "Language",
                hobby = "Reading",
            ),
        )
        val localId = (created as CreateChildResult.Queued).localId
        val plain = ByteArray(5 * 1024 * 1024 + 17) { it.toByte() } // spans two chunks
        val queued = h.media.queueCapture(
            childLocalId = localId,
            type = PendingMediaType.PHOTO,
            usage = PendingMediaUsage.PROFILE_PICTURE,
            plainSizeBytes = plain.size.toLong(),
            open = { java.io.ByteArrayInputStream(plain) },
        ) as org.rolf.field.core.data.QueueMediaResult.Queued

        val result = h.engine.runSync("Pixel", "test") as SyncResult.Success

        assertEquals(1, result.applied)
        assertEquals(1, result.mediaUploaded)
        assertEquals(0, result.mediaFailed)
        // Server accepted the file for the created child with profile usage.
        val serverId = h.childDao.getChild(localId)?.serverId
        assertEquals(
            listOf(serverId to "profile_picture"),
            h.api.completedUploads().map { it.first to it.second },
        )
        // Confirmed media is gone: row deleted and ciphertext removed.
        assertTrue(h.mediaDao.uploadable().isEmpty())
        assertTrue(!java.io.File(queued.media.encryptedPath).exists())
    }

    @Test
    fun `media stays queued while its child has not synced`() = runTest {
        val h = harness()
        h.engine.runSync("Pixel", "test")

        // A child edited only locally (no create queued -> never gets a serverId).
        val localOnly = org.rolf.field.core.data.childEntityOf(
            localId = "local-only",
            fields = ChildFields(firstName = "Off", lastName = "Line", country = "Kenya"),
            syncState = ChildSyncState.PENDING_CREATE,
        )
        h.childDao.upsert(localOnly)
        h.media.queueCapture(
            childLocalId = "local-only",
            type = PendingMediaType.PHOTO,
            usage = PendingMediaUsage.PROFILE_PICTURE,
            plainSizeBytes = 3,
            open = { java.io.ByteArrayInputStream(byteArrayOf(1, 2, 3)) },
        )

        val result = h.engine.runSync("Pixel", "test") as SyncResult.Success

        assertEquals(0, result.mediaUploaded)
        assertEquals(0, result.mediaFailed)
        assertEquals(1, h.mediaDao.uploadable().size)
    }

    @Test
    fun `a rejected media upload is marked failed without aborting the sync`() = runTest {
        val h = harness()
        h.engine.runSync("Pixel", "test")
        val child = h.childDao.observeChildren("KE-0001").first().single()

        // The mock rejects sessions for unknown children; fake a stale server id.
        h.childDao.upsert(child.copy(serverId = "missing-on-server"))
        h.media.queueCapture(
            childLocalId = child.localId,
            type = PendingMediaType.PHOTO,
            usage = PendingMediaUsage.LIBRARY,
            plainSizeBytes = 3,
            open = { java.io.ByteArrayInputStream(byteArrayOf(1, 2, 3)) },
        )

        val result = h.engine.runSync("Pixel", "test") as SyncResult.Success

        assertEquals(0, result.mediaUploaded)
        assertEquals(1, result.mediaFailed)
        val failedRow = h.mediaDao.observeAll().first().single()
        assertEquals("FAILED", failedRow.state)
        assertNotNull(failedRow.lastError)
    }

    @Test
    fun `bootstrap syncs intake catalog answers and media library down`() = runTest {
        val h = harness()

        h.engine.runSync("Pixel", "test")

        // Catalog includes the retired template too; eligibility filters it later.
        assertEquals(4, h.intakeDao.observeTemplates().first().size)
        // Zawadi's seeded report answers landed against her local row.
        val zawadi = h.childDao.observeChildren("KE-0002").first().single()
        val answers = h.intakeDao.answersForChild(zawadi.localId)
        assertEquals(3, answers.size)
        assertTrue(answers.none { it.dirty })
        // The media index mirrors the mock server's child_media rows.
        assertEquals(4, h.childMediaDao.getAll().size)
        assertEquals("staff", h.session.current().staffRole)
        // The server's profile_complete flag rides the snapshot down.
        val baraka = h.childDao.observeChildren("KE-0003").first().single()
        assertEquals(false, baraka.profileComplete)
        assertTrue(h.childDao.observeChildren("KE-0001").first().single().profileComplete)
    }

    @Test
    fun `dirty intake answers submit and mark clean`() = runTest {
        val h = harness()
        h.engine.runSync("Pixel", "test")
        val amani = h.childDao.observeChildren("KE-0001").first().single()

        h.intake.saveForm(
            permissions = staffPermissions,
            child = amani.toDomain(),
            templateId = "tpl-annual-current",
            drafts = mapOf(
                "q-cur-1" to IntakeAnswerDraft.Text("Grade 4"),
                "q-cur-4" to IntakeAnswerDraft.Text("Yes"),
            ),
        )

        h.engine.runSync("Pixel", "test")

        val saved = h.intakeDao.answersForChild(amani.localId)
        assertEquals(2, saved.size)
        assertTrue(saved.none { it.dirty })
        // The next snapshot round-trips the same values back from the server.
        assertEquals("Grade 4", saved.first { it.questionId == "q-cur-1" }.answerValue)
    }

    @Test
    fun `captured intake answer resolves to its server media id after upload`() = runTest {
        val h = harness()
        h.engine.runSync("Pixel", "test")
        val amani = h.childDao.observeChildren("KE-0001").first().single()

        val queued = h.media.queueCapture(
            childLocalId = amani.localId,
            type = PendingMediaType.PHOTO,
            usage = PendingMediaUsage.LIBRARY,
            plainSizeBytes = 3,
            open = { java.io.ByteArrayInputStream(byteArrayOf(1, 2, 3)) },
        ) as org.rolf.field.core.data.QueueMediaResult.Queued
        h.intake.saveForm(
            permissions = staffPermissions,
            child = amani.toDomain(),
            templateId = "tpl-annual-current",
            drafts = mapOf("q-cur-8" to IntakeAnswerDraft.Capture(queued.media.id)),
        )

        h.engine.runSync("Pixel", "test")

        val answer = h.intakeDao.answersForChild(amani.localId).single()
        assertTrue(!answer.dirty)
        assertTrue(answer.answerValue.startsWith("media-"))
        assertEquals(null, answer.localMediaId)
        // The uploaded file also joined the local library index.
        assertNotNull(h.childMediaDao.getById(answer.answerValue))
    }

    @Test
    fun `queued media ops apply server-side and drain`() = runTest {
        val h = harness()
        h.engine.runSync("Pixel", "test")
        val amani = h.childDao.observeChildren("KE-0001").first().single().toDomain()

        h.library.setAsProfile(staffPermissions, amani, "media-seed-amani-2")
        h.library.deleteMedia(staffPermissions, amani, "media-seed-amani-3")

        h.engine.runSync("Pixel", "test")

        assertTrue(h.mediaOpDao.pendingInOrder().isEmpty())
        // Snapshot confirms the promotion and the deletion.
        assertEquals(
            "profile_picture",
            h.childMediaDao.getById("media-seed-amani-2")?.usageType,
        )
        assertEquals("library", h.childMediaDao.getById("media-seed-amani-1")?.usageType)
        assertEquals(null, h.childMediaDao.getById("media-seed-amani-3"))
    }

    @Test
    fun `a rejected media op is marked failed and does not resubmit`() = runTest {
        val h = harness()
        h.engine.runSync("Pixel", "test")
        val amani = h.childDao.observeChildren("KE-0001").first().single().toDomain()
        // Zawadi's media does not belong to Amani; the local guard would catch
        // this, so fake a queued op directly to exercise the server rejection.
        h.mediaOpDao.insert(
            org.rolf.field.core.db.MediaOpEntity(
                opId = "bad-op",
                opType = "assign_profile_media",
                mediaId = "media-seed-zawadi-1",
                childServerId = amani.serverId!!,
                mediaType = "photo",
                state = "PENDING",
                createdAt = 0,
            ),
        )

        h.engine.runSync("Pixel", "test")

        val op = h.mediaOpDao.observeAll().first().single()
        assertEquals("FAILED", op.state)
        assertNotNull(op.lastError)

        // Sync-center retry requeues the op; the next sync attempts it again.
        h.mediaOpDao.requeue(op.opId, "retried-op")
        assertEquals(1, h.mediaOpDao.pendingInOrder().size)
        h.engine.runSync("Pixel", "test")
        assertEquals("FAILED", h.mediaOpDao.observeAll().first().single().state)
    }

    @Test
    fun `stale update becomes a conflict instead of last write wins`() = runTest {
        val h = harness()
        h.engine.runSync("Pixel", "test")
        val child = h.childDao.observeChildren("KE-0001").first().single()

        h.children.updateChild(child.localId, child.toFields().copy(hobby = "Chess"))
        h.api.simulateWebEdit("KE-0001") { it.copy(hobby = "Basketball") }

        val result = h.engine.runSync("Pixel", "test") as SyncResult.Success

        assertEquals(1, result.conflicts)
        assertNotNull(h.conflictDao.getForChild(child.localId))
        assertEquals(ChildSyncState.CONFLICT.name, h.childDao.getChild(child.localId)?.syncState)
    }
}
