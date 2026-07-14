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
import kotlinx.coroutines.flow.stateIn
import org.rolf.field.core.model.Child
import org.rolf.field.di.AppContainer

data class RegistryUiState(
    val query: String = "",
    val children: List<Child> = emptyList(),
    val totalCount: Int = 0,
    val activeCount: Int = 0,
    val countryCount: Int = 0,
    val lastSync: Long = 0,
)

@OptIn(ExperimentalCoroutinesApi::class)
class RegistryViewModel(private val container: AppContainer) : ViewModel() {

    private val query = MutableStateFlow("")

    val uiState: StateFlow<RegistryUiState> =
        combine(
            query,
            query.flatMapLatest { container.childRepository.observeChildren(it) },
            container.childRepository.observeCounts(),
            container.childRepository.observeActiveCount(),
            combine(
                container.childRepository.observeCountries(),
                container.sessionRepository.session,
            ) { countries, session -> countries.size to session.lastSuccessfulSync },
        ) { q, children, total, active, (countries, lastSync) ->
            RegistryUiState(
                query = q,
                children = children,
                totalCount = total,
                activeCount = active,
                countryCount = countries,
                lastSync = lastSync,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RegistryUiState())

    fun onQueryChange(value: String) {
        query.value = value
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer { RegistryViewModel(container) }
        }
    }
}
