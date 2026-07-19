package org.rolf.field.core.data

import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.rolf.field.core.db.ChildDao
import org.rolf.field.core.db.CountryDao
import org.rolf.field.core.db.OutboxDao
import org.rolf.field.core.db.OutboxEntity
import org.rolf.field.core.model.Child
import org.rolf.field.core.model.ChildFields
import org.rolf.field.core.model.ChildSyncState
import org.rolf.field.core.model.CountryConfig
import org.rolf.field.core.model.OutboxState
import org.rolf.field.core.model.SyncOperationType

/** Outcome of an offline registration. */
sealed interface CreateChildResult {
    /** Saved locally and queued; the server assigns the ROLF ID during sync. */
    data class Queued(val localId: String) : CreateChildResult
}

/**
 * Offline-first child registry. Reads come straight from Room; every write
 * lands in Room first and appends a durable outbox entry for the sync worker.
 */
class ChildRepository(
    private val childDao: ChildDao,
    private val countryDao: CountryDao,
    private val outboxDao: OutboxDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    fun observeChildren(query: String): Flow<List<Child>> =
        childDao.observeChildren(query.trim()).map { rows -> rows.map { it.toDomain() } }

    fun observeChild(localId: String): Flow<Child?> =
        childDao.observeChild(localId).map { it?.toDomain() }

    suspend fun getChild(localId: String): Child? = childDao.getChild(localId)?.toDomain()

    fun observeCounts(): Flow<Int> = childDao.observeCount()

    fun observeActiveCount(): Flow<Int> = childDao.observeActiveCount()

    fun observeInactiveCount(): Flow<Int> = childDao.observeInactiveCount()

    fun observeCountries(): Flow<List<CountryConfig>> =
        countryDao.observeAll().map { rows -> rows.map { CountryConfig(it.name, it.isoCode) } }

    /**
     * Registers a child fully offline. The phone keeps only its local UUID; the
     * server assigns the official ROLF ID when the create operation syncs.
     */
    suspend fun createChild(fields: ChildFields): CreateChildResult {
        val localId = UUID.randomUUID().toString()
        val now = clock()
        childDao.upsert(
            childEntityOf(
                localId = localId,
                fields = fields,
                rolfId = null,
                syncState = ChildSyncState.PENDING_CREATE,
                updatedAt = now,
            ),
        )
        outboxDao.insert(
            OutboxEntity(
                opId = UUID.randomUUID().toString(),
                opType = SyncOperationType.CREATE_CHILD.wire,
                childLocalId = localId,
                payloadJson = RolfJson.encodeToString(ChildFields.serializer(), fields),
                rolfId = null,
                baseSyncVersion = 0L,
                state = OutboxState.PENDING.name,
                createdAt = now,
            ),
        )
        return CreateChildResult.Queued(localId)
    }

    /**
     * Saves a local edit and queues an update operation carrying the
     * sync_version the edit was based on, so the server can detect races
     * against web edits instead of overwriting them.
     */
    suspend fun updateChild(localId: String, fields: ChildFields) {
        val existing = childDao.getChild(localId) ?: return
        val now = clock()
        val state = when (ChildSyncState.valueOf(existing.syncState)) {
            ChildSyncState.DRAFT -> ChildSyncState.PENDING_CREATE
            ChildSyncState.PENDING_CREATE -> ChildSyncState.PENDING_CREATE
            else -> ChildSyncState.PENDING_SYNC
        }
        childDao.upsert(existing.withFields(fields).copy(syncState = state.name, updatedAt = now))

        when (state) {
            // The create operation has not been applied yet; fold the edit
            // into the queued create payload instead of queueing an update
            // the server could not resolve.
            ChildSyncState.PENDING_CREATE -> {
                val create = outboxDao.forChild(localId)
                    .firstOrNull { it.opType == SyncOperationType.CREATE_CHILD.wire }
                if (create != null) {
                    outboxDao.updatePayload(
                        create.opId,
                        RolfJson.encodeToString(ChildFields.serializer(), fields),
                    )
                } else {
                    outboxDao.insert(
                        OutboxEntity(
                            opId = UUID.randomUUID().toString(),
                            opType = SyncOperationType.CREATE_CHILD.wire,
                            childLocalId = localId,
                            payloadJson = RolfJson.encodeToString(ChildFields.serializer(), fields),
                            rolfId = null,
                            baseSyncVersion = 0L,
                            state = OutboxState.PENDING.name,
                            createdAt = now,
                        ),
                    )
                }
            }

            else -> {
                outboxDao.insert(
                    OutboxEntity(
                        opId = UUID.randomUUID().toString(),
                        opType = SyncOperationType.UPDATE_CHILD.wire,
                        childLocalId = localId,
                        payloadJson = RolfJson.encodeToString(ChildFields.serializer(), fields),
                        rolfId = existing.rolfId,
                        baseSyncVersion = existing.syncVersion,
                        state = OutboxState.PENDING.name,
                        createdAt = now,
                    ),
                )
            }
        }
    }

    /** Legacy drafts are converted to pending creates when staff edits them. */
    suspend fun draftLocalIds(): List<String> = emptyList()
}
