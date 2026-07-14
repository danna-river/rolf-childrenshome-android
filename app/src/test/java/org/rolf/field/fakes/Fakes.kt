package org.rolf.field.fakes

import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import org.rolf.field.core.data.Session
import org.rolf.field.core.data.SessionStore
import org.rolf.field.core.db.ChildDao
import org.rolf.field.core.db.ChildEntity
import org.rolf.field.core.db.ConflictDao
import org.rolf.field.core.db.ConflictEntity
import org.rolf.field.core.db.CountryDao
import org.rolf.field.core.db.CountryEntity
import org.rolf.field.core.db.OutboxDao
import org.rolf.field.core.db.OutboxEntity
import org.rolf.field.core.db.PendingMediaDao
import org.rolf.field.core.db.PendingMediaEntity
import org.rolf.field.core.db.RolfIdBlockDao
import org.rolf.field.core.db.RolfIdBlockEntity
import org.rolf.field.core.model.LeasePolicy
import java.util.concurrent.TimeUnit

/* In-memory DAO fakes mirroring the Room queries, so repository and sync
 * logic tests run on the plain JVM. The SQL itself is exercised separately
 * by the Robolectric database test. */

class FakeChildDao : ChildDao {
    private val rows = MutableStateFlow<Map<String, ChildEntity>>(emptyMap())

    override fun observeChildren(query: String): Flow<List<ChildEntity>> =
        rows.map { filter(it.values, query).sortedWith(compareBy({ it.lastName.lowercase() }, { it.firstName.lowercase() })) }

    private fun filter(all: Collection<ChildEntity>, query: String): List<ChildEntity> {
        if (query.isBlank()) return all.toList()
        val q = query.lowercase()
        return all.filter {
            it.firstName.lowercase().contains(q) ||
                it.lastName.lowercase().contains(q) ||
                "${it.firstName} ${it.lastName}".lowercase().contains(q) ||
                (it.rolfId?.lowercase()?.contains(q) ?: false)
        }
    }

    override fun observeChild(localId: String): Flow<ChildEntity?> = rows.map { it[localId] }

    override suspend fun getChild(localId: String): ChildEntity? = rows.value[localId]

    override suspend fun getAll(): List<ChildEntity> = rows.value.values.toList()

    override fun observeCount(): Flow<Int> = rows.map { it.size }

    override fun observeActiveCount(): Flow<Int> =
        rows.map { map -> map.values.count { it.status == "active" } }

    override suspend fun upsert(child: ChildEntity) {
        rows.value = rows.value + (child.localId to child)
    }

    override suspend fun upsertAll(children: List<ChildEntity>) {
        rows.value = rows.value + children.associateBy { it.localId }
    }

    override suspend fun deleteSyncedNotIn(keepLocalIds: List<String>) {
        rows.value = rows.value.filterValues {
            it.syncState != "SYNCED" || it.localId in keepLocalIds
        }
    }

    override suspend fun getUnsynced(): List<ChildEntity> =
        rows.value.values.filter { it.syncState != "SYNCED" }
}

class FakeCountryDao : CountryDao {
    private val rows = MutableStateFlow<Map<String, CountryEntity>>(emptyMap())

    override fun observeAll(): Flow<List<CountryEntity>> =
        rows.map { it.values.sortedBy { c -> c.name } }

    override suspend fun getAll(): List<CountryEntity> = rows.value.values.sortedBy { it.name }

    override suspend fun getByName(name: String): CountryEntity? = rows.value[name]

    override suspend fun upsertAll(countries: List<CountryEntity>) {
        rows.value = rows.value + countries.associateBy { it.name }
    }

    override suspend fun clear() {
        rows.value = emptyMap()
    }
}

class FakeRolfIdBlockDao : RolfIdBlockDao {
    private val rows = MutableStateFlow<Map<Pair<String, Int>, RolfIdBlockEntity>>(emptyMap())

    override suspend fun currentBlock(isoCode: String): RolfIdBlockEntity? =
        rows.value.values
            .filter { it.isoCode == isoCode && it.next <= it.blockEnd }
            .minByOrNull { it.blockStart }

    override fun observeAll(): Flow<List<RolfIdBlockEntity>> =
        rows.map { it.values.sortedWith(compareBy({ b -> b.isoCode }, { b -> b.blockStart })) }

    override suspend fun advance(isoCode: String, blockStart: Int, newNext: Int) {
        val key = isoCode to blockStart
        rows.value[key]?.let {
            rows.value = rows.value + (key to it.copy(next = newNext))
        }
    }

    override suspend fun upsertAll(blocks: List<RolfIdBlockEntity>) {
        rows.value = rows.value + blocks.associateBy { it.isoCode to it.blockStart }
    }

    override suspend fun pruneExhausted() {
        rows.value = rows.value.filterValues { it.next <= it.blockEnd }
    }
}

class FakeOutboxDao : OutboxDao {
    private var nextSeq = 1L
    private val rows = MutableStateFlow<List<OutboxEntity>>(emptyList())

    override fun observeAll(): Flow<List<OutboxEntity>> = rows.map { it.sortedBy { e -> e.seq } }

    override suspend fun pendingInOrder(): List<OutboxEntity> =
        rows.value.filter { it.state == "PENDING" }.sortedBy { it.seq }

    override suspend fun getByOpId(opId: String): OutboxEntity? =
        rows.value.firstOrNull { it.opId == opId }

    override suspend fun forChild(childLocalId: String): List<OutboxEntity> =
        rows.value.filter { it.childLocalId == childLocalId }.sortedBy { it.seq }

    override suspend fun insert(entry: OutboxEntity): Long {
        val seq = nextSeq++
        rows.value = rows.value + entry.copy(seq = seq)
        return seq
    }

    override suspend fun deleteByOpId(opId: String) {
        rows.value = rows.value.filterNot { it.opId == opId }
    }

    override suspend fun markAttempt(opId: String, state: String, error: String?) {
        rows.value = rows.value.map {
            if (it.opId == opId) it.copy(state = state, attemptCount = it.attemptCount + 1, lastError = error) else it
        }
    }

    override suspend fun requeue(opId: String) {
        rows.value = rows.value.map {
            if (it.opId == opId) it.copy(state = "PENDING", lastError = null) else it
        }
    }

    override suspend fun updatePayload(opId: String, payloadJson: String) {
        rows.value = rows.value.map {
            if (it.opId == opId) it.copy(payloadJson = payloadJson) else it
        }
    }

    override fun observePendingCount(): Flow<Int> =
        rows.map { list -> list.count { it.state == "PENDING" } }
}

class FakePendingMediaDao : PendingMediaDao {
    private val rows = MutableStateFlow<Map<String, PendingMediaEntity>>(emptyMap())

    override fun observeAll(): Flow<List<PendingMediaEntity>> =
        rows.map { it.values.sortedBy { m -> m.createdAt } }

    override suspend fun uploadable(): List<PendingMediaEntity> =
        rows.value.values
            .filter { it.state in setOf("QUEUED", "UPLOADING", "UPLOADED") }
            .sortedBy { it.createdAt }

    override suspend fun forChild(childLocalId: String): List<PendingMediaEntity> =
        rows.value.values.filter { it.childLocalId == childLocalId }.sortedBy { it.createdAt }

    override suspend fun getById(id: String): PendingMediaEntity? = rows.value[id]

    override suspend fun queuedBytes(): Long =
        rows.value.values.filter { it.state != "CONFIRMED" }.sumOf { it.sizeBytes }

    override fun observeQueuedBytes(): Flow<Long> =
        rows.map { map -> map.values.filter { it.state != "CONFIRMED" }.sumOf { it.sizeBytes } }

    override suspend fun upsert(media: PendingMediaEntity) {
        rows.value = rows.value + (media.id to media)
    }

    override suspend fun updateProgress(id: String, state: String, uploadedBytes: Long, sessionId: String?) {
        rows.value[id]?.let {
            rows.value = rows.value +
                (id to it.copy(state = state, uploadedBytes = uploadedBytes, uploadSessionId = sessionId))
        }
    }

    override suspend fun delete(id: String) {
        rows.value = rows.value - id
    }
}

class FakeConflictDao : ConflictDao {
    private val rows = MutableStateFlow<Map<String, ConflictEntity>>(emptyMap())

    override fun observeAll(): Flow<List<ConflictEntity>> =
        rows.map { it.values.sortedBy { c -> c.detectedAt } }

    override suspend fun getByOpId(opId: String): ConflictEntity? = rows.value[opId]

    override suspend fun getForChild(childLocalId: String): ConflictEntity? =
        rows.value.values.firstOrNull { it.childLocalId == childLocalId }

    override suspend fun upsert(conflict: ConflictEntity) {
        rows.value = rows.value + (conflict.opId to conflict)
    }

    override suspend fun delete(opId: String) {
        rows.value = rows.value - opId
    }

    override fun observeCount(): Flow<Int> = rows.map { it.size }
}

class FakeSessionStore : SessionStore {
    private val state = MutableStateFlow(
        Session(
            enrolled = false,
            deviceInstallationId = null,
            staffEmail = null,
            staffCountries = emptyList(),
            lastOnlineVerification = 0,
            leaseExpiresAt = 0,
            lastSuccessfulSync = 0,
        ),
    )

    var cleared = 0
        private set

    override val session: Flow<Session> = state

    override suspend fun current(): Session = state.value

    override suspend fun deviceInstallationId(): String {
        state.value.deviceInstallationId?.let { return it }
        val minted = UUID.randomUUID().toString()
        state.value = state.value.copy(deviceInstallationId = minted)
        return minted
    }

    override suspend fun recordEnrollment(staffEmail: String, countries: List<String>, now: Long) {
        state.value = state.value.copy(
            enrolled = true,
            staffEmail = staffEmail,
            staffCountries = countries,
            lastOnlineVerification = now,
            leaseExpiresAt = now + TimeUnit.DAYS.toMillis(LeasePolicy.OFFLINE_LEASE_DAYS.toLong()),
        )
    }

    override suspend fun recordSyncSuccess(now: Long) {
        state.value = state.value.copy(
            lastSuccessfulSync = now,
            lastOnlineVerification = now,
            leaseExpiresAt = now + TimeUnit.DAYS.toMillis(LeasePolicy.OFFLINE_LEASE_DAYS.toLong()),
        )
    }

    override suspend fun clear() {
        cleared += 1
        state.value = Session(
            enrolled = false,
            deviceInstallationId = null,
            staffEmail = null,
            staffCountries = emptyList(),
            lastOnlineVerification = 0,
            leaseExpiresAt = 0,
            lastSuccessfulSync = 0,
        )
    }
}
