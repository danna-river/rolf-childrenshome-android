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
import org.rolf.field.core.data.MediaRepository
import org.rolf.field.core.data.RolfIdRepository
import org.rolf.field.core.data.toFields
import org.rolf.field.core.model.ChildFields
import org.rolf.field.core.model.ChildSyncState
import org.rolf.field.core.security.MediaCipher
import org.rolf.field.core.sync.api.MockRolfApi
import org.rolf.field.fakes.FakeChildDao
import org.rolf.field.fakes.FakeConflictDao
import org.rolf.field.fakes.FakeCountryDao
import org.rolf.field.fakes.FakeOutboxDao
import org.rolf.field.fakes.FakePendingMediaDao
import org.rolf.field.fakes.FakeRolfIdBlockDao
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
        val blockDao: FakeRolfIdBlockDao,
        val children: ChildRepository,
        val session: FakeSessionStore,
        val engine: SyncEngine,
    )

    private fun harness(): Harness {
        val api = MockRolfApi(simulatedLatencyMs = 0)
        val childDao = FakeChildDao()
        val countryDao = FakeCountryDao()
        val outboxDao = FakeOutboxDao()
        val conflictDao = FakeConflictDao()
        val blockDao = FakeRolfIdBlockDao()
        val mediaDao = FakePendingMediaDao()
        val rolfIds = RolfIdRepository(blockDao)
        val children = ChildRepository(childDao, countryDao, outboxDao, rolfIds)
        val session = FakeSessionStore()
        val media = MediaRepository(
            dao = mediaDao,
            cipher = MediaCipher { SecretKeySpec(ByteArray(32) { it.toByte() }, "AES") },
            mediaDir = tmp.newFolder("media"),
        )
        val engine = SyncEngine(
            api = api,
            childDao = childDao,
            countryDao = countryDao,
            outboxDao = outboxDao,
            conflictDao = conflictDao,
            children = children,
            rolfIds = rolfIds,
            media = media,
            session = session,
        )
        return Harness(api, childDao, countryDao, outboxDao, conflictDao, blockDao, children, session, engine)
    }

    @Test
    fun `bootstrap seeds snapshot country config id blocks and session`() = runTest {
        val h = harness()

        val result = h.engine.runSync("Pixel", "test")

        assertTrue(result is SyncResult.Success)
        assertEquals(5, h.childDao.observeChildren("").first().size)
        assertEquals(2, h.countryDao.getAll().size)
        assertTrue(h.blockDao.observeAll().first().isNotEmpty())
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
        val localId = (created as CreateChildResult.Finalized).localId

        val result = h.engine.runSync("Pixel", "test") as SyncResult.Success

        val child = h.childDao.getChild(localId)
        assertEquals(1, result.applied)
        assertTrue(h.outboxDao.pendingInOrder().isEmpty())
        assertNotNull(child?.serverId)
        assertEquals(ChildSyncState.SYNCED.name, child?.syncState)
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
