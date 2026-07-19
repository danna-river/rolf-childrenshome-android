package org.rolf.field.feature.sync

import android.os.Build
import java.util.UUID
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.rolf.field.core.db.PendingMediaEntity
import org.rolf.field.core.model.OutboxState
import org.rolf.field.core.sync.SyncResult
import org.rolf.field.di.AppContainer

data class OpRow(
    val opId: String,
    val opType: String,
    val childName: String,
    val lastError: String?,
)

data class ConflictRow(
    val opId: String,
    val childName: String,
)

/** A queued library mutation (set-as-profile / delete) awaiting sync. */
data class MediaOpRow(
    val opId: String,
    val opType: String,
    val childName: String,
    val failed: Boolean,
    val lastError: String?,
)

data class SyncCenterUiState(
    val pendingOps: List<OpRow> = emptyList(),
    val failedOps: List<OpRow> = emptyList(),
    val media: List<PendingMediaEntity> = emptyList(),
    val queuedBytes: Long = 0,
    val mediaOps: List<MediaOpRow> = emptyList(),
    val conflicts: List<ConflictRow> = emptyList(),
    val lastSync: Long = 0,
    val syncing: Boolean = false,
    val syncError: String? = null,
)

private data class ManualSyncState(
    val syncing: Boolean = false,
    val error: String? = null,
)

class SyncCenterViewModel(private val container: AppContainer) : ViewModel() {

    private val manualSyncState = MutableStateFlow(ManualSyncState())

    private val ops = combine(
        container.outboxDao.observeAll(),
        container.childRepository.observeChildren(""),
    ) { entries, children ->
        val nameByLocalId = children.associate { it.localId to it.displayName }
        entries.map { entry ->
            OpRow(
                opId = entry.opId,
                opType = entry.opType,
                childName = nameByLocalId[entry.childLocalId] ?: entry.rolfId ?: entry.childLocalId,
                lastError = entry.lastError,
            )
        } to entries
    }

    private val baseState: Flow<SyncCenterUiState> =
        combine(
            ops,
            container.mediaRepository.observeAll(),
            container.mediaRepository.observeQueuedBytes(),
            combine(
                container.conflictRepository.observeAll(),
                container.mediaOpDao.observeAll(),
            ) { conflicts, mediaOps -> conflicts to mediaOps },
            combine(
                container.sessionRepository.session,
                container.childRepository.observeChildren(""),
            ) { session, children -> session.lastSuccessfulSync to children },
        ) { (rows, entries), media, queuedBytes, (conflicts, mediaOps), (lastSync, children) ->
            val nameByLocalId = children.associate { it.localId to it.displayName }
            val nameByServerId = children
                .filter { it.serverId != null }
                .associate { it.serverId!! to it.displayName }
            SyncCenterUiState(
                pendingOps = rows.filterIndexed { index, _ ->
                    entries[index].state == OutboxState.PENDING.name
                },
                failedOps = rows.filterIndexed { index, _ ->
                    entries[index].state == OutboxState.FAILED.name
                },
                media = media,
                queuedBytes = queuedBytes,
                mediaOps = mediaOps.map { op ->
                    MediaOpRow(
                        opId = op.opId,
                        opType = op.opType,
                        childName = nameByServerId[op.childServerId] ?: op.childServerId,
                        failed = op.state == OutboxState.FAILED.name,
                        lastError = op.lastError,
                    )
                },
                conflicts = conflicts.map { conflict ->
                    ConflictRow(
                        opId = conflict.opId,
                        childName = nameByLocalId[conflict.childLocalId] ?: conflict.childLocalId,
                    )
                },
                lastSync = lastSync,
            )
        }

    val uiState: StateFlow<SyncCenterUiState> =
        combine(baseState, manualSyncState) { state, manual ->
            state.copy(syncing = manual.syncing, syncError = manual.error)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SyncCenterUiState())

    fun syncNow() {
        if (manualSyncState.value.syncing) return
        viewModelScope.launch {
            manualSyncState.value = ManualSyncState(syncing = true)
            val error = when (
                val result = container.syncEngine.runSync(
                    deviceLabel = "${Build.MANUFACTURER} ${Build.MODEL}",
                    appVersion = container.appVersionName,
                )
            ) {
                is SyncResult.Success -> null
                is SyncResult.Revoked -> "This device was revoked. Sign in again."
                is SyncResult.Unavailable -> result.message
            }
            manualSyncState.value = ManualSyncState(error = error)
        }
    }

    fun retry(opId: String) {
        viewModelScope.launch { container.outboxDao.requeue(opId, UUID.randomUUID().toString()) }
    }

    fun retryMedia(id: String) {
        viewModelScope.launch { container.mediaRepository.retry(id) }
    }

    fun discardMedia(id: String) {
        viewModelScope.launch { container.mediaRepository.discard(id) }
    }

    fun retryMediaOp(opId: String) {
        viewModelScope.launch { container.mediaOpDao.requeue(opId, UUID.randomUUID().toString()) }
    }

    /**
     * Drops a queued library mutation. The optimistic local change self-heals:
     * the next sync snapshot restores the server's view of the library.
     */
    fun discardMediaOp(opId: String) {
        viewModelScope.launch { container.mediaOpDao.deleteByOpId(opId) }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer { SyncCenterViewModel(container) }
        }
    }
}
