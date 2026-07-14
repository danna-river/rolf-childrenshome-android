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
    /** Registered with a reserved ROLF ID; queued for sync. */
    data class Finalized(val localId: String, val rolfId: String) : CreateChildResult

    /** The ID block is exhausted: stored as a draft, finalized after reconnect. */
    data class SavedAsDraft(val localId: String) : CreateChildResult
}

/**
 * Offline-first child registry. Reads come straight from Room; every write
 * lands in Room first and appends a durable outbox entry for the sync worker.
 */
class ChildRepository(
    private val childDao: ChildDao,
    private val countryDao: CountryDao,
    private val outboxDao: OutboxDao,
    private val rolfIds: RolfIdRepository,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    fun observeChildren(query: String): Flow<List<Child>> =
        childDao.observeChildren(query.trim()).map { rows -> rows.map { it.toDomain() } }

    fun observeChild(localId: String): Flow<Child?> =
        childDao.observeChild(localId).map { it?.toDomain() }

    suspend fun getChild(localId: String): Child? = childDao.getChild(localId)?.toDomain()

    fun observeCounts(): Flow<Int> = childDao.observeCount()

    fun observeActiveCount(): Flow<Int> = childDao.observeActiveCount()

    fun observeCountries(): Flow<List<CountryConfig>> =
        countryDao.observeAll().map { rows -> rows.map { CountryConfig(it.name, it.isoCode) } }

    /**
     * Registers a child fully offline. Consumes the next reserved ROLF ID for
     * the chosen country; if none remain the record is kept as a local draft
     * (visible and editable, but not queued until an ID can be attached).
     */
    suspend fun createChild(fields: ChildFields): CreateChildResult {
        val localId = UUID.randomUUID().toString()
        val now = clock()
        val isoCode = countryDao.getByName(fields.country)?.isoCode

        val rolfId = isoCode?.let { rolfIds.consumeNext(it) }
        return if (rolfId == null) {
            childDao.upsert(
                childEntityOf(
                    localId = localId,
                    fields = fields,
                    syncState = ChildSyncState.DRAFT,
                    updatedAt = now,
                ),
            )
            CreateChildResult.SavedAsDraft(localId)
        } else {
            childDao.upsert(
                childEntityOf(
                    localId = localId,
                    fields = fields,
                    rolfId = rolfId,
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
                    rolfId = rolfId,
                    baseSyncVersion = 0L,
                    state = OutboxState.PENDING.name,
                    createdAt = now,
                ),
            )
            CreateChildResult.Finalized(localId, rolfId)
        }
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
            ChildSyncState.DRAFT -> ChildSyncState.DRAFT
            ChildSyncState.PENDING_CREATE -> ChildSyncState.PENDING_CREATE
            else -> ChildSyncState.PENDING_SYNC
        }
        childDao.upsert(existing.withFields(fields).copy(syncState = state.name, updatedAt = now))

        when (state) {
            // Drafts have nothing on the server yet and no reserved ID — the
            // local row is the whole record until the phone reconnects.
            ChildSyncState.DRAFT -> Unit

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

    /**
     * Promotes a draft once bootstrap granted fresh ID blocks: attaches a
     * reserved ID and queues the create. Returns the assigned ID, or null if
     * the blocks are still exhausted.
     */
    suspend fun finalizeDraft(localId: String): String? {
        val draft = childDao.getChild(localId) ?: return null
        if (draft.syncState != ChildSyncState.DRAFT.name) return draft.rolfId
        val isoCode = countryDao.getByName(draft.country)?.isoCode ?: return null
        val rolfId = rolfIds.consumeNext(isoCode) ?: return null
        val now = clock()
        childDao.upsert(
            draft.copy(rolfId = rolfId, syncState = ChildSyncState.PENDING_CREATE.name, updatedAt = now),
        )
        outboxDao.insert(
            OutboxEntity(
                opId = UUID.randomUUID().toString(),
                opType = SyncOperationType.CREATE_CHILD.wire,
                childLocalId = localId,
                payloadJson = RolfJson.encodeToString(ChildFields.serializer(), draft.toFields()),
                rolfId = rolfId,
                baseSyncVersion = 0L,
                state = OutboxState.PENDING.name,
                createdAt = now,
            ),
        )
        return rolfId
    }

    /** Every draft awaiting an ID block, oldest first. */
    suspend fun draftLocalIds(): List<String> =
        childDao.getUnsynced()
            .filter { it.syncState == ChildSyncState.DRAFT.name }
            .sortedBy { it.updatedAt }
            .map { it.localId }
}
