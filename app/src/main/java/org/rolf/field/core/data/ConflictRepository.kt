package org.rolf.field.core.data

import java.util.UUID
import kotlinx.coroutines.flow.Flow
import org.rolf.field.core.db.ChildDao
import org.rolf.field.core.db.ConflictDao
import org.rolf.field.core.db.ConflictEntity
import org.rolf.field.core.db.OutboxDao
import org.rolf.field.core.db.OutboxEntity
import org.rolf.field.core.model.ChildFields
import org.rolf.field.core.model.ChildSyncState
import org.rolf.field.core.model.OutboxState
import org.rolf.field.core.model.SyncOperationType

/** One field that differs between the phone's edit and the server record. */
data class ConflictField(
    val key: String,
    val localValue: String,
    val serverValue: String,
)

/** A conflict prepared for the review screen. */
data class ConflictReview(
    val opId: String,
    val childLocalId: String,
    val local: ChildFields,
    val server: ChildFields,
    val serverSyncVersion: Long,
    val fields: List<ConflictField>,
)

/**
 * Field-by-field conflict resolution. There is deliberately no automatic
 * last-write-wins path: a stopped record stays stopped until staff picks a
 * value for every differing field, then the merge is resubmitted against the
 * server's latest sync_version.
 */
class ConflictRepository(
    private val conflictDao: ConflictDao,
    private val outboxDao: OutboxDao,
    private val childDao: ChildDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    fun observeAll(): Flow<List<ConflictEntity>> = conflictDao.observeAll()

    fun observeCount(): Flow<Int> = conflictDao.observeCount()

    suspend fun review(opId: String): ConflictReview? {
        val conflict = conflictDao.getByOpId(opId) ?: return null
        val local = RolfJson.decodeFromString(ChildFields.serializer(), conflict.localJson)
        val server = RolfJson.decodeFromString(ChildFields.serializer(), conflict.serverJson)
        return ConflictReview(
            opId = conflict.opId,
            childLocalId = conflict.childLocalId,
            local = local,
            server = server,
            serverSyncVersion = conflict.serverSyncVersion,
            fields = diff(local, server),
        )
    }

    /**
     * Applies the staff member's per-field choices ([useLocal] holds the keys
     * that keep the phone's value) and requeues the merged record against the
     * server version the conflict reported.
     */
    suspend fun resolve(opId: String, useLocal: Set<String>) {
        val conflict = conflictDao.getByOpId(opId) ?: return
        val local = RolfJson.decodeFromString(ChildFields.serializer(), conflict.localJson)
        val server = RolfJson.decodeFromString(ChildFields.serializer(), conflict.serverJson)
        val merged = merge(local, server, useLocal)
        val now = clock()

        val child = childDao.getChild(conflict.childLocalId)
        if (child != null) {
            childDao.upsert(
                child.withFields(merged).copy(
                    syncVersion = conflict.serverSyncVersion,
                    syncState = ChildSyncState.PENDING_SYNC.name,
                    updatedAt = now,
                ),
            )
        }

        outboxDao.deleteByOpId(opId)
        outboxDao.insert(
            OutboxEntity(
                opId = UUID.randomUUID().toString(),
                opType = SyncOperationType.UPDATE_CHILD.wire,
                childLocalId = conflict.childLocalId,
                payloadJson = RolfJson.encodeToString(ChildFields.serializer(), merged),
                rolfId = child?.rolfId,
                baseSyncVersion = conflict.serverSyncVersion,
                state = OutboxState.PENDING.name,
                createdAt = now,
            ),
        )
        conflictDao.delete(opId)
    }

    companion object {
        /** Field keys ordered the way the edit form presents them. */
        fun diff(local: ChildFields, server: ChildFields): List<ConflictField> {
            fun row(key: String, l: String?, s: String?): ConflictField? =
                if ((l ?: "") != (s ?: "")) ConflictField(key, l ?: "", s ?: "") else null

            return listOfNotNull(
                row("firstName", local.firstName, server.firstName),
                row("lastName", local.lastName, server.lastName),
                row("birthDate", birthString(local), birthString(server)),
                row("country", local.country, server.country),
                row("dateJoined", local.dateJoined, server.dateJoined),
                row("careerAspiration", local.careerAspiration, server.careerAspiration),
                row("favoriteSubject", local.favoriteSubject, server.favoriteSubject),
                row("hobby", local.hobby, server.hobby),
                row("bio", local.bio, server.bio),
                row("notes", local.notes, server.notes),
                row("status", local.status, server.status),
            )
        }

        fun merge(local: ChildFields, server: ChildFields, useLocal: Set<String>): ChildFields {
            fun <T> pick(key: String, l: T, s: T): T = if (key in useLocal) l else s
            return ChildFields(
                firstName = pick("firstName", local.firstName, server.firstName),
                lastName = pick("lastName", local.lastName, server.lastName),
                birthYear = pick("birthDate", local.birthYear, server.birthYear),
                birthMonth = pick("birthDate", local.birthMonth, server.birthMonth),
                birthDay = pick("birthDate", local.birthDay, server.birthDay),
                country = pick("country", local.country, server.country),
                dateJoined = pick("dateJoined", local.dateJoined, server.dateJoined),
                careerAspiration = pick("careerAspiration", local.careerAspiration, server.careerAspiration),
                favoriteSubject = pick("favoriteSubject", local.favoriteSubject, server.favoriteSubject),
                hobby = pick("hobby", local.hobby, server.hobby),
                bio = pick("bio", local.bio, server.bio),
                notes = pick("notes", local.notes, server.notes),
                status = pick("status", local.status, server.status),
            )
        }

        private fun birthString(fields: ChildFields): String =
            listOfNotNull(fields.birthYear, fields.birthMonth, fields.birthDay)
                .joinToString("-")
    }
}
