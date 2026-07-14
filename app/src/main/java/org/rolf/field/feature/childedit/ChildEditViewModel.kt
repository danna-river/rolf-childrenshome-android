package org.rolf.field.feature.childedit

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.rolf.field.core.data.CreateChildResult
import org.rolf.field.core.data.QueueMediaResult
import org.rolf.field.core.model.ChildFields
import org.rolf.field.core.model.ChildStatus
import org.rolf.field.core.model.CountryConfig
import org.rolf.field.core.model.PendingMediaType
import org.rolf.field.di.AppContainer

/** Wizard steps for new registrations, mirroring the web form. */
enum class EditStep { BASIC, ABOUT, MEDIA, REVIEW }

data class CapturedMedia(
    val type: PendingMediaType,
    /** Plaintext capture waiting to be encrypted+queued on save. */
    val file: File,
    val sizeBytes: Long,
)

data class ChildEditUiState(
    val isNew: Boolean = true,
    val loaded: Boolean = false,
    val step: EditStep = EditStep.BASIC,
    val fields: ChildFields = ChildFields(),
    val birthDateText: String = "",
    val dateJoinedText: String = "",
    val countries: List<CountryConfig> = emptyList(),
    val rolfId: String? = null,
    val idsRemaining: Int? = null,
    val capturedPhoto: CapturedMedia? = null,
    val capturedVideo: CapturedMedia? = null,
    val validationError: Boolean = false,
    val mediaError: MediaError? = null,
    val saving: Boolean = false,
    val savedAsDraft: Boolean = false,
    val done: Boolean = false,
) {
    val requiredComplete: Boolean
        get() = fields.firstName.isNotBlank() &&
            fields.lastName.isNotBlank() &&
            parseIsoDate(birthDateText) != null &&
            parseIsoDate(dateJoinedText) != null &&
            fields.country.isNotBlank() &&
            fields.careerAspiration.isNotBlank() &&
            fields.favoriteSubject.isNotBlank() &&
            fields.hobby.isNotBlank()

    val basicComplete: Boolean
        get() = fields.firstName.isNotBlank() &&
            fields.lastName.isNotBlank() &&
            parseIsoDate(birthDateText) != null &&
            parseIsoDate(dateJoinedText) != null &&
            fields.country.isNotBlank()
}

enum class MediaError { PHOTO_TOO_LARGE, VIDEO_TOO_LARGE, STORAGE_FULL }

/** Parses a strict yyyy-MM-dd date; null when incomplete or invalid. */
fun parseIsoDate(text: String): Triple<Int, Int, Int>? {
    val match = Regex("""^(\d{4})-(\d{2})-(\d{2})$""").find(text.trim()) ?: return null
    val (y, m, d) = match.destructured
    val year = y.toInt()
    val month = m.toInt()
    val day = d.toInt()
    if (year < 1900 || month !in 1..12 || day !in 1..31) return null
    return Triple(year, month, day)
}

class ChildEditViewModel(
    private val container: AppContainer,
    private val localId: String?,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ChildEditUiState(isNew = localId == null))
    val uiState: StateFlow<ChildEditUiState> = _uiState

    init {
        viewModelScope.launch {
            container.childRepository.observeCountries().collect { countries ->
                _uiState.update { it.copy(countries = countries) }
                refreshIdsRemaining()
            }
        }
        if (localId != null) {
            viewModelScope.launch {
                val child = container.childRepository.getChild(localId)
                if (child != null) {
                    _uiState.update {
                        it.copy(
                            loaded = true,
                            fields = child.fields,
                            rolfId = child.rolfId,
                            birthDateText = child.fields.birthYear?.let { y ->
                                "%04d-%02d-%02d".format(
                                    y,
                                    child.fields.birthMonth ?: 1,
                                    child.fields.birthDay ?: 1,
                                )
                            } ?: "",
                            dateJoinedText = child.fields.dateJoined ?: "",
                        )
                    }
                }
            }
        } else {
            _uiState.update { it.copy(loaded = true) }
        }
    }

    fun updateFields(transform: (ChildFields) -> ChildFields) {
        _uiState.update { it.copy(fields = transform(it.fields), validationError = false) }
    }

    fun setBirthDateText(text: String) {
        _uiState.update { it.copy(birthDateText = text, validationError = false) }
    }

    fun setDateJoinedText(text: String) {
        _uiState.update { it.copy(dateJoinedText = text, validationError = false) }
    }

    fun setCountry(name: String) {
        updateFields { it.copy(country = name) }
        refreshIdsRemaining()
    }

    private fun refreshIdsRemaining() {
        val country = _uiState.value.fields.country
        if (country.isBlank() || localId != null) return
        viewModelScope.launch {
            val iso = _uiState.value.countries.firstOrNull { it.name == country }?.isoCode
            val remaining = iso?.let { container.rolfIdRepository.remaining(it) }
            _uiState.update { it.copy(idsRemaining = remaining) }
        }
    }

    fun goToStep(step: EditStep) {
        _uiState.update { it.copy(step = step) }
    }

    fun nextStep() {
        val state = _uiState.value
        val order = EditStep.entries
        when (state.step) {
            EditStep.BASIC -> if (!state.basicComplete) {
                _uiState.update { it.copy(validationError = true) }
                return
            }

            EditStep.ABOUT -> if (!state.requiredComplete) {
                _uiState.update { it.copy(validationError = true) }
                return
            }

            else -> Unit
        }
        val next = order.getOrNull(order.indexOf(state.step) + 1) ?: return
        _uiState.update { it.copy(step = next, validationError = false) }
    }

    fun previousStep() {
        val order = EditStep.entries
        val prev = order.getOrNull(order.indexOf(_uiState.value.step) - 1) ?: return
        _uiState.update { it.copy(step = prev, validationError = false) }
    }

    fun attachCapture(type: PendingMediaType, file: File) {
        val size = file.length()
        val media = CapturedMedia(type, file, size)
        when (type) {
            PendingMediaType.PHOTO -> _uiState.update { it.copy(capturedPhoto = media, mediaError = null) }
            PendingMediaType.VIDEO -> _uiState.update { it.copy(capturedVideo = media, mediaError = null) }
        }
    }

    fun removeCapture(type: PendingMediaType) {
        when (type) {
            PendingMediaType.PHOTO -> {
                _uiState.value.capturedPhoto?.file?.delete()
                _uiState.update { it.copy(capturedPhoto = null) }
            }

            PendingMediaType.VIDEO -> {
                _uiState.value.capturedVideo?.file?.delete()
                _uiState.update { it.copy(capturedVideo = null) }
            }
        }
    }

    fun save() {
        val state = _uiState.value
        if (state.saving) return
        if (!state.requiredComplete) {
            _uiState.update { it.copy(validationError = true) }
            return
        }
        _uiState.update { it.copy(saving = true) }

        val birth = parseIsoDate(state.birthDateText)
        val fields = state.fields.copy(
            firstName = state.fields.firstName.trim(),
            lastName = state.fields.lastName.trim(),
            birthYear = birth?.first,
            birthMonth = birth?.second,
            birthDay = birth?.third,
            dateJoined = state.dateJoinedText.trim(),
        )

        viewModelScope.launch {
            val targetLocalId: String
            var savedAsDraft = false
            if (localId == null) {
                when (val result = container.childRepository.createChild(fields)) {
                    is CreateChildResult.Finalized -> targetLocalId = result.localId
                    is CreateChildResult.SavedAsDraft -> {
                        targetLocalId = result.localId
                        savedAsDraft = true
                    }
                }
            } else {
                container.childRepository.updateChild(localId, fields)
                targetLocalId = localId
            }

            val mediaError = queueCapturedMedia(targetLocalId)
            if (mediaError != null) {
                _uiState.update { it.copy(saving = false, mediaError = mediaError) }
                return@launch
            }

            _uiState.update { it.copy(saving = false, savedAsDraft = savedAsDraft, done = true) }
        }
    }

    /** Encrypts staged captures into the pending queue; deletes plaintext. */
    private suspend fun queueCapturedMedia(childLocalId: String): MediaError? {
        val state = _uiState.value
        for (capture in listOfNotNull(state.capturedPhoto, state.capturedVideo)) {
            val result = container.mediaRepository.queueCapture(
                childLocalId = childLocalId,
                type = capture.type,
                plainSizeBytes = capture.sizeBytes,
                open = { capture.file.inputStream() },
            )
            capture.file.delete()
            when (result) {
                is QueueMediaResult.Queued -> Unit
                QueueMediaResult.FileTooLarge -> return when (capture.type) {
                    PendingMediaType.PHOTO -> MediaError.PHOTO_TOO_LARGE
                    PendingMediaType.VIDEO -> MediaError.VIDEO_TOO_LARGE
                }

                QueueMediaResult.StorageFull -> return MediaError.STORAGE_FULL
            }
        }
        return null
    }

    companion object {
        fun factory(container: AppContainer, localId: String?): ViewModelProvider.Factory =
            viewModelFactory {
                initializer { ChildEditViewModel(container, localId) }
            }
    }
}
