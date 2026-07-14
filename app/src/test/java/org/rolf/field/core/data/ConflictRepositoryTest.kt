package org.rolf.field.core.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.rolf.field.core.db.ConflictEntity
import org.rolf.field.core.model.ChildFields
import org.rolf.field.core.model.ChildSyncState
import org.rolf.field.core.model.SyncOperationType
import org.rolf.field.fakes.FakeChildDao
import org.rolf.field.fakes.FakeConflictDao
import org.rolf.field.fakes.FakeOutboxDao

class ConflictRepositoryTest {

    private val local = ChildFields(
        firstName = "Amani",
        lastName = "Ochieng",
        country = "Kenya",
        careerAspiration = "Doctor",
        favoriteSubject = "Science",
        hobby = "Football",
        notes = "Edited offline on the phone",
    )
    private val server = local.copy(
        careerAspiration = "Surgeon",
        notes = "Edited on the web dashboard",
    )

    @Test
    fun `diff lists only the differing fields`() {
        val diff = ConflictRepository.diff(local, server)
        assertEquals(listOf("careerAspiration", "notes"), diff.map { it.key })
        assertEquals("Doctor", diff[0].localValue)
        assertEquals("Surgeon", diff[0].serverValue)
    }

    @Test
    fun `merge honors per-field choices`() {
        val merged = ConflictRepository.merge(local, server, useLocal = setOf("careerAspiration"))
        assertEquals("Doctor", merged.careerAspiration) // phone kept
        assertEquals("Edited on the web dashboard", merged.notes) // server kept
    }

    @Test
    fun `resolve requeues the merge against the server version`() = runTest {
        val childDao = FakeChildDao()
        val outboxDao = FakeOutboxDao()
        val conflictDao = FakeConflictDao()
        val repo = ConflictRepository(conflictDao, outboxDao, childDao)

        childDao.upsert(
            childEntityOf(
                localId = "child-1",
                fields = local,
                serverId = "srv-1",
                rolfId = "KE-0001",
                syncVersion = 1L,
                syncState = ChildSyncState.CONFLICT,
            ),
        )
        conflictDao.upsert(
            ConflictEntity(
                opId = "op-1",
                childLocalId = "child-1",
                localJson = RolfJson.encodeToString(ChildFields.serializer(), local),
                serverJson = RolfJson.encodeToString(ChildFields.serializer(), server),
                serverSyncVersion = 2L,
                detectedAt = 0L,
            ),
        )

        repo.resolve("op-1", useLocal = setOf("notes"))

        assertNull(conflictDao.getByOpId("op-1"))
        val requeued = outboxDao.pendingInOrder().single()
        assertEquals(SyncOperationType.UPDATE_CHILD.wire, requeued.opType)
        assertEquals(2L, requeued.baseSyncVersion)
        val payload = RolfJson.decodeFromString(ChildFields.serializer(), requeued.payloadJson)
        assertEquals("Edited offline on the phone", payload.notes)
        assertEquals("Surgeon", payload.careerAspiration)

        val child = childDao.getChild("child-1")!!
        assertEquals(ChildSyncState.PENDING_SYNC.name, child.syncState)
        assertEquals(2L, child.syncVersion)
    }
}
