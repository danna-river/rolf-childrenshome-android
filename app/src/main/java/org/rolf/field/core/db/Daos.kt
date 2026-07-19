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

    @Query("SELECT COUNT(*) FROM children WHERE status = 'inactive'")
    fun observeInactiveCount(): Flow<Int>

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

    @Query("UPDATE outbox SET opId = :newOpId, state = 'PENDING', lastError = NULL WHERE opId = :opId")
    suspend fun requeue(opId: String, newOpId: String)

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

    @Query("UPDATE pending_media SET state = :state, uploadedBytes = :uploadedBytes, uploadSessionId = :sessionId, lastError = NULL WHERE id = :id")
    suspend fun updateProgress(id: String, state: String, uploadedBytes: Long, sessionId: String?)

    @Query("UPDATE pending_media SET state = 'FAILED', lastError = :error WHERE id = :id")
    suspend fun markFailed(id: String, error: String?)

    @Query("UPDATE pending_media SET state = 'QUEUED', uploadedBytes = 0, uploadSessionId = NULL, lastError = NULL WHERE id = :id")
    suspend fun requeue(id: String)

    @Query("DELETE FROM pending_media WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface IntakeDao {
    @Query("SELECT * FROM intake_templates ORDER BY createdAtMillis DESC")
    fun observeTemplates(): Flow<List<IntakeTemplateEntity>>

    @Query("SELECT * FROM intake_questions ORDER BY sortOrder")
    fun observeQuestions(): Flow<List<IntakeQuestionEntity>>

    @Query("SELECT * FROM intake_answers WHERE childLocalId = :childLocalId")
    fun observeAnswers(childLocalId: String): Flow<List<IntakeAnswerEntity>>

    @Query("SELECT * FROM intake_answers WHERE childLocalId = :childLocalId")
    suspend fun answersForChild(childLocalId: String): List<IntakeAnswerEntity>

    @Query("SELECT * FROM intake_answers WHERE dirty = 1")
    suspend fun dirtyAnswers(): List<IntakeAnswerEntity>

    @Query("SELECT * FROM intake_answers WHERE localMediaId = :localMediaId")
    suspend fun answersForLocalMedia(localMediaId: String): List<IntakeAnswerEntity>

    @Query("SELECT * FROM intake_answers WHERE answerValue = :serverMediaId OR serverMediaId = :serverMediaId")
    suspend fun answersForServerMedia(serverMediaId: String): List<IntakeAnswerEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTemplates(templates: List<IntakeTemplateEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertQuestions(questions: List<IntakeQuestionEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAnswers(answers: List<IntakeAnswerEntity>)

    @Query("DELETE FROM intake_templates WHERE id NOT IN (:keepIds)")
    suspend fun deleteTemplatesNotIn(keepIds: List<String>)

    @Query("DELETE FROM intake_questions WHERE id NOT IN (:keepIds)")
    suspend fun deleteQuestionsNotIn(keepIds: List<String>)

    /** Replaces the template/question catalog with the latest server copy. */
    @Transaction
    suspend fun replaceCatalog(
        templates: List<IntakeTemplateEntity>,
        questions: List<IntakeQuestionEntity>,
    ) {
        upsertTemplates(templates)
        upsertQuestions(questions)
        deleteTemplatesNotIn(templates.map { it.id }.ifEmpty { listOf("") })
        deleteQuestionsNotIn(questions.map { it.id }.ifEmpty { listOf("") })
    }
}

@Dao
interface ChildMediaDao {
    @Query("SELECT * FROM child_media WHERE childServerId = :childServerId ORDER BY createdAtMillis DESC")
    fun observeForChild(childServerId: String): Flow<List<ChildMediaEntity>>

    @Query("SELECT * FROM child_media WHERE childServerId = :childServerId")
    suspend fun forChild(childServerId: String): List<ChildMediaEntity>

    @Query("SELECT * FROM child_media WHERE id = :id")
    suspend fun getById(id: String): ChildMediaEntity?

    @Query("SELECT * FROM child_media")
    suspend fun getAll(): List<ChildMediaEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(media: ChildMediaEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(media: List<ChildMediaEntity>)

    @Query("UPDATE child_media SET usageType = :usageType WHERE id = :id")
    suspend fun updateUsage(id: String, usageType: String)

    @Query("DELETE FROM child_media WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM child_media WHERE id NOT IN (:keepIds)")
    suspend fun deleteNotIn(keepIds: List<String>)
}

@Dao
interface MediaOpDao {
    @Query("SELECT * FROM media_ops ORDER BY seq")
    fun observeAll(): Flow<List<MediaOpEntity>>

    @Query("SELECT * FROM media_ops WHERE state = 'PENDING' ORDER BY seq")
    suspend fun pendingInOrder(): List<MediaOpEntity>

    @Query("SELECT * FROM media_ops WHERE mediaId = :mediaId")
    suspend fun forMedia(mediaId: String): List<MediaOpEntity>

    @Query("SELECT mediaId FROM media_ops WHERE opType = 'delete_media'")
    suspend fun pendingDeleteMediaIds(): List<String>

    @Insert
    suspend fun insert(op: MediaOpEntity): Long

    @Query("DELETE FROM media_ops WHERE opId = :opId")
    suspend fun deleteByOpId(opId: String)

    @Query("UPDATE media_ops SET state = 'FAILED', lastError = :error WHERE opId = :opId")
    suspend fun markFailed(opId: String, error: String?)

    @Query("UPDATE media_ops SET opId = :newOpId, state = 'PENDING', lastError = NULL WHERE opId = :opId")
    suspend fun requeue(opId: String, newOpId: String)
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
