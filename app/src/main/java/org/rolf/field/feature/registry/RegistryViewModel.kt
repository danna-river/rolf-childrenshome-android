package org.rolf.field.feature.registry

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import org.rolf.field.core.model.Child
import org.rolf.field.di.AppContainer

data class RegistryUiState(
    val filters: RegistryFilterState = RegistryFilterState(),
    val children: List<Child> = emptyList(),
    val totalCount: Int = 0,
    val activeCount: Int = 0,
    val inactiveCount: Int = 0,
    /** The staff member's assigned countries, listed in the header and filter. */
    val countries: List<String> = emptyList(),
    /** Distinct joined years across the cache, for the Year joined pills. */
    val joinedYears: List<Int> = emptyList(),
    val lastSync: Long = 0,
)

@OptIn(ExperimentalCoroutinesApi::class)
class RegistryViewModel(private val container: AppContainer) : ViewModel() {

    private val filters = MutableStateFlow(RegistryFilterState())

    val uiState: StateFlow<RegistryUiState> =
        combine(
            filters,
            filters
                .map { it.query }
                .flatMapLatest { container.childRepository.observeChildren(it) },
            combine(
                container.childRepository.observeCounts(),
                container.childRepository.observeActiveCount(),
                container.childRepository.observeInactiveCount(),
            ) { total, active, inactive -> Triple(total, active, inactive) },
            combine(
                container.childRepository.observeCountries(),
                container.sessionRepository.session,
            ) { countries, session ->
                // The bootstrap country table is the full config (ISO prefixes);
                // the header list and filter only show the staff member's
                // assigned set. Admin sessions carry every country anyway.
                val assigned = session.staffCountries.ifEmpty { countries.map { it.name } }
                assigned to session.lastSuccessfulSync
            },
        ) { currentFilters, searched, (total, active, inactive), (countries, lastSync) ->
            RegistryUiState(
                filters = currentFilters,
                children = applyRegistryFilters(searched, currentFilters),
                totalCount = total,
                activeCount = active,
                inactiveCount = inactive,
                countries = countries,
                joinedYears = joinedYears(searched),
                lastSync = lastSync,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RegistryUiState())

    fun onQueryChange(value: String) = updateFilters { it.copy(query = value) }

    fun onStatusChange(value: StatusFilterOption) = updateFilters { it.copy(status = value) }

    fun onCountryChange(value: String?) = updateFilters { it.copy(country = value) }

    fun onYearJoinedChange(value: YearJoinedSelection) =
        updateFilters { it.copy(yearJoined = value) }

    fun onUpdatedChange(value: UpdatedFilterOption) = updateFilters { it.copy(updated = value) }

    fun onSortChange(value: RegistrySortOption) = updateFilters { it.copy(sort = value) }

    private fun updateFilters(transform: (RegistryFilterState) -> RegistryFilterState) {
        filters.update(transform)
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer { RegistryViewModel(container) }
        }
    }
}
