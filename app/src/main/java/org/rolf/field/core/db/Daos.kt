package org.rolf.field.core.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface ChildDao {
    @Query(
        """
        SELECT * FROM children
        WHERE (:query = ''
            OR firstName LIKE '%' || :query || '%'
            OR lastName LIKE '%' || :query || '%'
            OR (firstName || ' ' || lastName) LIKE '%' || :query || '%'
            OR rolfId LIKE '%' || :query || '%')
        ORDER BY lastName COLLATE NOCASE, firstName COLLATE NOCASE
        """,
    )
    fun observeChildren(query: String): Flow<List<ChildEntity>>

    @Query("SELECT * FROM children WHERE localId = :localId")
    fun observeChild(localId: String): Flow<ChildEntity?>

    @Query("SELECT * FROM children WHERE localId = :localId")
    suspend fun getChild(localId: String): ChildEntity?

    @Query("SELECT * FROM children")
    suspend fun getAll(): List<ChildEntity>

    @Query("SELECT COUNT(*) FROM children")
    fun observeCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM children WHERE status = 'active'")
    fun observeActiveCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(child: ChildEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(children: List<ChildEntity>)

    @Query("DELETE FROM children WHERE syncState = 'SYNCED' AND localId NOT IN (:keepLocalIds)")
    suspend fun deleteSyncedNotIn(keepLocalIds: List<String>)

    @Query("SELECT * FROM children WHERE syncState != 'SYNCED'")
    suspend fun getUnsynced(): List<ChildEntity>

    /**
     * Snapshot replacement: overwrite server-backed rows and drop synced rows
     * the server no longer returns, while leaving locally edited rows intact.
     */
    @Transaction
    suspend fun applySnapshot(snapshot: List<ChildEntity>) {
        val dirtyIds = getUnsynced().map { it.localId }.toSet()
        val fresh = snapshot.filter { it.localId !in dirtyIds }
        upsertAll(fresh)
        deleteSyncedNotIn(snapshot.map { it.localId }.ifEmpty { listOf("") })
    }
}

@Dao
interface CountryDao {
    @Query("SELECT * FROM countries ORDER BY name")
    fun observeAll(): Flow<List<CountryEntity>>

    @Query("SELECT * FROM countries ORDER BY name")
    suspend fun getAll(): List<CountryEntity>

    @Query("SELECT * FROM countries WHERE name = :name")
    suspend fun getByName(name: String): CountryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(countries: List<CountryEntity>)

    @Query("DELETE FROM countries")
    suspend fun clear()
}

@Dao
interface RolfIdBlockDao {
    @Query("SELECT * FROM rolf_id_blocks WHERE isoCode = :isoCode AND next <= blockEnd ORDER BY blockStart LIMIT 1")
    suspend fun currentBlock(isoCode: String): RolfIdBlockEntity?

    @Query("SELECT * FROM rolf_id_blocks ORDER BY isoCode, blockStart")
    fun observeAll(): Flow<List<RolfIdBlockEntity>>

    @Query("UPDATE rolf_id_blocks SET next = :newNext WHERE isoCode = :isoCode AND blockStart = :blockStart")
    suspend fun advance(isoCode: String, blockStart: Int, newNext: Int)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(blocks: List<RolfIdBlockEntity>)

    @Query("DELETE FROM rolf_id_blocks WHERE next > blockEnd")
    suspend fun pruneExhausted()
}

@Dao
interface OutboxDao {
    @Query("SELECT * FROM outbox ORDER BY seq")
    fun observeAll(): Flow<List<OutboxEntity>>

    @Query("SELECT * FROM outbox WHERE state = 'PENDING' ORDER BY seq")
    suspend fun pendingInOrder(): List<OutboxEntity>

    @Query("SELECT * FROM outbox WHERE opId = :opId")
    suspend fun getByOpId(opId: String): OutboxEntity?

    @Query("SELECT * FROM outbox WHERE childLocalId = :childLocalId ORDER BY seq")
    suspend fun forChild(childLocalId: String): List<OutboxEntity>

    @Insert
    suspend fun insert(entry: OutboxEntity): Long

    @Query("DELETE FROM outbox WHERE opId = :opId")
    suspend fun deleteByOpId(opId: String)

    @Query("UPDATE outbox SET state = :state, attemptCount = attemptCount + 1, lastError = :error WHERE opId = :opId")
    suspend fun markAttempt(opId: String, state: String, error: String?)

    @Query("UPDATE outbox SET state = 'PENDING', lastError = NULL WHERE opId = :opId")
    suspend fun requeue(opId: String)

    @Query("UPDATE outbox SET payloadJson = :payloadJson WHERE opId = :opId")
    suspend fun updatePayload(opId: String, payloadJson: String)

    @Query("SELECT COUNT(*) FROM outbox WHERE state = 'PENDING'")
    fun observePendingCount(): Flow<Int>
}

@Dao
interface PendingMediaDao {
    @Query("SELECT * FROM pending_media ORDER BY createdAt")
    fun observeAll(): Flow<List<PendingMediaEntity>>

    @Query("SELECT * FROM pending_media WHERE state IN ('QUEUED', 'UPLOADING', 'UPLOADED') ORDER BY createdAt")
    suspend fun uploadable(): List<PendingMediaEntity>

    @Query("SELECT * FROM pending_media WHERE childLocalId = :childLocalId ORDER BY createdAt")
    suspend fun forChild(childLocalId: String): List<PendingMediaEntity>

    @Query("SELECT * FROM pending_media WHERE id = :id")
    suspend fun getById(id: String): PendingMediaEntity?

    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM pending_media WHERE state != 'CONFIRMED'")
    suspend fun queuedBytes(): Long

    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM pending_media WHERE state != 'CONFIRMED'")
    fun observeQueuedBytes(): Flow<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(media: PendingMediaEntity)

    @Query("UPDATE pending_media SET state = :state, uploadedBytes = :uploadedBytes, uploadSessionId = :sessionId WHERE id = :id")
    suspend fun updateProgress(id: String, state: String, uploadedBytes: Long, sessionId: String?)

    @Query("DELETE FROM pending_media WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface ConflictDao {
    @Query("SELECT * FROM conflicts ORDER BY detectedAt")
    fun observeAll(): Flow<List<ConflictEntity>>

    @Query("SELECT * FROM conflicts WHERE opId = :opId")
    suspend fun getByOpId(opId: String): ConflictEntity?

    @Query("SELECT * FROM conflicts WHERE childLocalId = :childLocalId")
    suspend fun getForChild(childLocalId: String): ConflictEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(conflict: ConflictEntity)

    @Query("DELETE FROM conflicts WHERE opId = :opId")
    suspend fun delete(opId: String)

    @Query("SELECT COUNT(*) FROM conflicts")
    fun observeCount(): Flow<Int>
}
