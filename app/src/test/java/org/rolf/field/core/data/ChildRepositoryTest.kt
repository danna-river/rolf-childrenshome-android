package org.rolf.field.core.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.rolf.field.core.db.CountryEntity
import org.rolf.field.core.db.RolfIdBlockEntity
import org.rolf.field.core.model.ChildFields
import org.rolf.field.core.model.ChildSyncState
import org.rolf.field.core.model.SyncOperationType
import org.rolf.field.fakes.FakeChildDao
import org.rolf.field.fakes.FakeCountryDao
import org.rolf.field.fakes.FakeOutboxDao
import org.rolf.field.fakes.FakeRolfIdBlockDao

class ChildRepositoryTest {

    private lateinit var childDao: FakeChildDao
    private lateinit var countryDao: FakeCountryDao
    private lateinit var outboxDao: FakeOutboxDao
    private lateinit var blockDao: FakeRolfIdBlockDao
    private lateinit var repo: ChildRepository

    private val fields = ChildFields(
        firstName = "Test",
        lastName = "Child",
        birthYear = 2015,
        birthMonth = 6,
        birthDay = 1,
        country = "Kenya",
        dateJoined = "2024-01-15",
        careerAspiration = "Doctor",
        favoriteSubject = "Science",
        hobby = "Football",
    )

    @Before
    fun setUp() = runTest {
        childDao = FakeChildDao()
        countryDao = FakeCountryDao().apply {
            upsertAll(listOf(CountryEntity("Kenya", "KE"), CountryEntity("Uganda", "UG")))
        }
        outboxDao = FakeOutboxDao()
        blockDao = FakeRolfIdBlockDao()
        repo = ChildRepository(childDao, countryDao, outboxDao, RolfIdRepository(blockDao))
    }

    private suspend fun grantBlock(iso: String = "KE", start: Int = 19, end: Int = 68) {
        blockDao.upsertAll(
            listOf(RolfIdBlockEntity(isoCode = iso, blockStart = start, blockEnd = end, next = start, reservedAt = 0L)),
        )
    }

    @Test
    fun `create with reserved block finalizes and queues a create op`() = runTest {
        grantBlock()
        val result = repo.createChild(fields)

        val finalized = result as CreateChildResult.Finalized
        assertEquals("KE-0019", finalized.rolfId)

        val child = childDao.getChild(finalized.localId)!!
        assertEquals(ChildSyncState.PENDING_CREATE.name, child.syncState)
        assertEquals("KE-0019", child.rolfId)

        val pending = outboxDao.pendingInOrder()
        assertEquals(1, pending.size)
        assertEquals(SyncOperationType.CREATE_CHILD.wire, pending[0].opType)
        assertEquals("KE-0019", pending[0].rolfId)
        assertEquals(0L, pending[0].baseSyncVersion)
    }

    @Test
    fun `create with exhausted block saves a draft without an outbox entry`() = runTest {
        val result = repo.createChild(fields)

        val draft = result as CreateChildResult.SavedAsDraft
        val child = childDao.getChild(draft.localId)!!
        assertEquals(ChildSyncState.DRAFT.name, child.syncState)
        assertNull(child.rolfId)
        assertTrue(outboxDao.pendingInOrder().isEmpty())
    }

    @Test
    fun `update on a synced child queues an update with its base version`() = runTest {
        val synced = childEntityOf(
            localId = "server-1",
            fields = fields,
            serverId = "server-1",
            rolfId = "KE-0001",
            syncVersion = 7L,
            syncState = ChildSyncState.SYNCED,
        )
        childDao.upsert(synced)

        repo.updateChild("server-1", fields.copy(hobby = "Chess"))

        val child = childDao.getChild("server-1")!!
        assertEquals(ChildSyncState.PENDING_SYNC.name, child.syncState)
        assertEquals("Chess", child.hobby)

        val pending = outboxDao.pendingInOrder()
        assertEquals(1, pending.size)
        assertEquals(SyncOperationType.UPDATE_CHILD.wire, pending[0].opType)
        assertEquals(7L, pending[0].baseSyncVersion)
    }

    @Test
    fun `edit before first sync folds into the queued create`() = runTest {
        grantBlock()
        val created = repo.createChild(fields) as CreateChildResult.Finalized

        repo.updateChild(created.localId, fields.copy(bio = "Updated bio"))

        val pending = outboxDao.pendingInOrder()
        assertEquals(1, pending.size)
        assertEquals(SyncOperationType.CREATE_CHILD.wire, pending[0].opType)
        val payload = RolfJson.decodeFromString(ChildFields.serializer(), pending[0].payloadJson)
        assertEquals("Updated bio", payload.bio)
    }

    @Test
    fun `finalizeDraft attaches an id once a block arrives`() = runTest {
        val draft = repo.createChild(fields) as CreateChildResult.SavedAsDraft
        assertNull(repo.finalizeDraft(draft.localId)) // still no block

        grantBlock()
        val rolfId = repo.finalizeDraft(draft.localId)
        assertEquals("KE-0019", rolfId)

        val child = childDao.getChild(draft.localId)!!
        assertEquals(ChildSyncState.PENDING_CREATE.name, child.syncState)
        assertNotNull(outboxDao.pendingInOrder().singleOrNull())
    }

    @Test
    fun `outbox preserves the order edits were made in`() = runTest {
        grantBlock()
        val a = repo.createChild(fields) as CreateChildResult.Finalized
        val b = repo.createChild(fields.copy(firstName = "Second")) as CreateChildResult.Finalized
        val synced = childEntityOf(
            localId = "server-1",
            fields = fields,
            serverId = "server-1",
            rolfId = "KE-0001",
            syncVersion = 1L,
            syncState = ChildSyncState.SYNCED,
        )
        childDao.upsert(synced)
        repo.updateChild("server-1", fields.copy(hobby = "Chess"))

        val pending = outboxDao.pendingInOrder()
        assertEquals(3, pending.size)
        assertEquals(a.localId, pending[0].childLocalId)
        assertEquals(b.localId, pending[1].childLocalId)
        assertEquals("server-1", pending[2].childLocalId)
        assertTrue(pending[0].seq < pending[1].seq && pending[1].seq < pending[2].seq)
    }
}
