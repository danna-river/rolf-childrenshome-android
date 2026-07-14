package org.rolf.field.feature.sync

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.rolf.field.core.db.PendingMediaEntity
import org.rolf.field.core.model.OutboxState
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

data class SyncCenterUiState(
    val pendingOps: List<OpRow> = emptyList(),
    val failedOps: List<OpRow> = emptyList(),
    val media: List<PendingMediaEntity> = emptyList(),
    val queuedBytes: Long = 0,
    val idBlocks: List<Pair<String, Int>> = emptyList(),
    val conflicts: List<ConflictRow> = emptyList(),
    val lastSync: Long = 0,
)

class SyncCenterViewModel(private val container: AppContainer) : ViewModel() {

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

    val uiState: StateFlow<SyncCenterUiState> =
        combine(
            ops,
            container.mediaRepository.observeAll(),
            container.mediaRepository.observeQueuedBytes(),
            combine(
                container.rolfIdRepository.observeBlocks(),
                container.conflictRepository.observeAll(),
            ) { blocks, conflicts -> blocks to conflicts },
            combine(
                container.sessionRepository.session,
                container.childRepository.observeChildren(""),
            ) { session, children -> session.lastSuccessfulSync to children },
        ) { (rows, entries), media, queuedBytes, (blocks, conflicts), (lastSync, children) ->
            val nameByLocalId = children.associate { it.localId to it.displayName }
            SyncCenterUiState(
                pendingOps = rows.filterIndexed { index, _ ->
                    entries[index].state == OutboxState.PENDING.name
                },
                failedOps = rows.filterIndexed { index, _ ->
                    entries[index].state == OutboxState.FAILED.name
                },
                media = media,
                queuedBytes = queuedBytes,
                idBlocks = blocks
                    .groupBy { it.isoCode }
                    .map { (iso, group) ->
                        iso to group.sumOf { (it.blockEnd - it.next + 1).coerceAtLeast(0) }
                    },
                conflicts = conflicts.map { conflict ->
                    ConflictRow(
                        opId = conflict.opId,
                        childName = nameByLocalId[conflict.childLocalId] ?: conflict.childLocalId,
                    )
                },
                lastSync = lastSync,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SyncCenterUiState())

    fun retry(opId: String) {
        viewModelScope.launch { container.outboxDao.requeue(opId) }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer { SyncCenterViewModel(container) }
        }
    }
}
