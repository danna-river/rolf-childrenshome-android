package org.rolf.field.feature.childedit

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.rolf.field.core.data.CreateChildResult
import org.rolf.field.core.data.QueueMediaResult
import org.rolf.field.core.model.ChildFields
import org.rolf.field.core.model.ChildStatus
import org.rolf.field.core.model.CountryConfig
import org.rolf.field.core.model.PendingMediaType
import org.rolf.field.core.model.PendingMediaUsage
import org.rolf.field.di.AppContainer

/** Web parity: the register form pre-fills the hobbies field with this stem. */
const val HOBBY_PREFILL = "I like to "

/** Wizard steps for new registrations, mirroring the web form. */
enum class EditStep { BASIC, ABOUT, MEDIA, REVIEW }

data class CapturedMedia(
    val type: PendingMediaType,
    val usage: PendingMediaUsage,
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
    /** The form values as loaded, for the unsaved-changes warning on back. */
    val originalFields: ChildFields = ChildFields(),
    val originalBirthDateText: String = "",
    val originalDateJoinedText: String = "",
    val countries: List<CountryConfig> = emptyList(),
    val rolfId: String? = null,
    val capturedPhoto: CapturedMedia? = null,
    val capturedVideo: CapturedMedia? = null,
    /** Extra photos/videos queued for the child's media library (edit mode). */
    val capturedLibrary: List<CapturedMedia> = emptyList(),
    val validationError: Boolean = false,
    val mediaError: MediaError? = null,
    val saving: Boolean = false,
    val done: Boolean = false,
    val savedLocalId: String? = null,
) {
    /** True when backing out now would lose edits or unsaved captures. */
    val hasUnsavedChanges: Boolean
        get() = loaded && !done && !saving && (
            fields != originalFields ||
                birthDateText != originalBirthDateText ||
                dateJoinedText != originalDateJoinedText ||
                capturedPhoto != null ||
                capturedVideo != null ||
                capturedLibrary.isNotEmpty()
            )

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

    private val _uiState = MutableStateFlow(
        ChildEditUiState(
            isNew = localId == null,
            fields = if (localId == null) ChildFields(hobby = HOBBY_PREFILL) else ChildFields(),
            originalFields = if (localId == null) ChildFields(hobby = HOBBY_PREFILL) else ChildFields(),
        ),
    )
    val uiState: StateFlow<ChildEditUiState> = _uiState

    init {
        viewModelScope.launch {
            // Staff can only file children under their assigned countries; the
            // dropdown hides the rest so unauthorized edits never even queue.
            combine(
                container.childRepository.observeCountries(),
                container.sessionRepository.session,
            ) { countries, session ->
                if (session.staffCountries.isEmpty()) {
                    countries
                } else {
                    countries.filter { it.name in session.staffCountries }
                }
            }.collect { countries ->
                _uiState.update { it.copy(countries = countries) }
            }
        }
        if (localId != null) {
            viewModelScope.launch {
                val child = container.childRepository.getChild(localId)
                if (child != null) {
                    val birthText = child.fields.birthYear?.let { y ->
                        "%04d-%02d-%02d".format(
                            y,
                            child.fields.birthMonth ?: 1,
                            child.fields.birthDay ?: 1,
                        )
                    } ?: ""
                    val joinedText = child.fields.dateJoined ?: ""
                    _uiState.update {
                        it.copy(
                            loaded = true,
                            fields = child.fields,
                            rolfId = child.rolfId,
                            birthDateText = birthText,
                            dateJoinedText = joinedText,
                            originalFields = child.fields,
                            originalBirthDateText = birthText,
                            originalDateJoinedText = joinedText,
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
        val usage = when (type) {
            PendingMediaType.PHOTO -> PendingMediaUsage.PROFILE_PICTURE
            PendingMediaType.VIDEO -> PendingMediaUsage.PROFILE_VIDEO
        }
        val media = CapturedMedia(type, usage, file, size)
        when (type) {
            PendingMediaType.PHOTO -> _uiState.update { it.copy(capturedPhoto = media, mediaError = null) }
            PendingMediaType.VIDEO -> _uiState.update { it.copy(capturedVideo = media, mediaError = null) }
        }
    }

    /** Queues an extra capture for the child's media library. */
    fun attachLibraryCapture(type: PendingMediaType, file: File) {
        val media = CapturedMedia(type, PendingMediaUsage.LIBRARY, file, file.length())
        _uiState.update { it.copy(capturedLibrary = it.capturedLibrary + media, mediaError = null) }
    }

    fun removeLibraryCapture(media: CapturedMedia) {
        media.file.delete()
        _uiState.update { it.copy(capturedLibrary = it.capturedLibrary - media) }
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

        // Same trimming the web form applies on submit.
        val birth = parseIsoDate(state.birthDateText)
        val fields = state.fields.copy(
            firstName = state.fields.firstName.trim(),
            lastName = state.fields.lastName.trim(),
            birthYear = birth?.first,
            birthMonth = birth?.second,
            birthDay = birth?.third,
            dateJoined = state.dateJoinedText.trim(),
            careerAspiration = state.fields.careerAspiration.trim(),
            favoriteSubject = state.fields.favoriteSubject.trim(),
            hobby = state.fields.hobby.trim(),
            bio = state.fields.bio.trim(),
            notes = state.fields.notes.trim(),
        )

        viewModelScope.launch {
            val targetLocalId: String
            if (localId == null) {
                when (val result = container.childRepository.createChild(fields)) {
                    is CreateChildResult.Queued -> targetLocalId = result.localId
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

            _uiState.update { it.copy(saving = false, done = true, savedLocalId = targetLocalId) }
        }
    }

    /** Encrypts staged captures into the pending queue; deletes plaintext. */
    private suspend fun queueCapturedMedia(childLocalId: String): MediaError? {
        val state = _uiState.value
        val captures = listOfNotNull(state.capturedPhoto, state.capturedVideo) + state.capturedLibrary
        for (capture in captures) {
            val result = container.mediaRepository.queueCapture(
                childLocalId = childLocalId,
                type = capture.type,
                usage = capture.usage,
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
