package org.rolf.field.feature.child

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.rolf.field.core.data.IntakeAnswerDraft
import org.rolf.field.core.data.LibraryActionResult
import org.rolf.field.core.data.QueueMediaResult
import org.rolf.field.core.data.SaveIntakeResult
import org.rolf.field.core.data.evaluateIntake
import org.rolf.field.core.model.Child
import org.rolf.field.core.model.ChildMediaItem
import org.rolf.field.core.model.EligibleIntakeForm
import org.rolf.field.core.model.IntakeEvaluation
import org.rolf.field.core.model.IntakeFieldType
import org.rolf.field.core.model.StaffPermissions
import org.rolf.field.di.AppContainer

/** A captured intake answer staged in memory until the form is saved. */
data class StagedIntakeCapture(
    val file: File,
    val fieldType: IntakeFieldType,
)

sealed interface IntakeSaveStatus {
    data object Idle : IntakeSaveStatus
    data object Saving : IntakeSaveStatus
    data object Saved : IntakeSaveStatus
    data object NumericError : IntakeSaveStatus
    data object Unauthorized : IntakeSaveStatus
    data object MediaTooLarge : IntakeSaveStatus
    data object StorageFull : IntakeSaveStatus
}

data class ChildProfileUiState(
    val child: Child? = null,
    /** Whether the signed-in staff member may manage this child (web country rule). */
    val canManage: Boolean = false,
    val intake: IntakeEvaluation = IntakeEvaluation.EMPTY,
    /** True once bootstrap/sync has downloaded at least one intake template. */
    val intakeCatalogDownloaded: Boolean = false,
    /** Selected form id; null mirrors the web's "choose form" placeholder row. */
    val selectedFormId: String? = null,
    val page: Int = 1,
    /** Unsaved text edits for the selected form (questionId → value). */
    val drafts: Map<String, String> = emptyMap(),
    /** Captures staged for the selected form, replacing any text draft. */
    val stagedCaptures: Map<String, StagedIntakeCapture> = emptyMap(),
    /** Locked questions the staff member pencil-unlocked (non-media only). */
    val unlockedFields: Set<String> = emptySet(),
    val numericErrors: Set<String> = emptySet(),
    val saveStatus: IntakeSaveStatus = IntakeSaveStatus.Idle,
    val library: List<ChildMediaItem> = emptyList(),
    val libraryError: Boolean = false,
    val queuedMediaCount: Int = 0,
) {
    val selectedForm: EligibleIntakeForm?
        get() = intake.eligibleForms.firstOrNull { it.template.id == selectedFormId }

    /** The value a question shows right now: staged capture > draft > saved/suggested. */
    fun displayValue(questionId: String): String =
        drafts[questionId] ?: selectedForm?.answers?.get(questionId)?.value.orEmpty()

    fun isAnswered(questionId: String): Boolean =
        stagedCaptures.containsKey(questionId) || displayValue(questionId).isNotBlank()

    /** Answered count including unsaved edits, like the web's merged formState. */
    fun answeredCount(form: EligibleIntakeForm): Int =
        if (form.template.id != selectedFormId) {
            form.answeredCount
        } else {
            form.template.questions.count { isAnswered(it.id) }
        }
}

private data class IntakeFormState(
    val selectedFormId: String? = null,
    val selectionInitialized: Boolean = false,
    val page: Int = 1,
    val drafts: Map<String, String> = emptyMap(),
    val stagedCaptures: Map<String, StagedIntakeCapture> = emptyMap(),
    val unlockedFields: Set<String> = emptySet(),
    val numericErrors: Set<String> = emptySet(),
    val saveStatus: IntakeSaveStatus = IntakeSaveStatus.Idle,
    val libraryError: Boolean = false,
)

private data class ProfileSourceState(
    val child: Child?,
    val evaluation: IntakeEvaluation,
    val library: List<ChildMediaItem>,
    val intakeCatalogDownloaded: Boolean,
)

@OptIn(ExperimentalCoroutinesApi::class)
class ChildProfileViewModel(
    private val container: AppContainer,
    private val localId: String,
) : ViewModel() {

    private val formState = MutableStateFlow(IntakeFormState())

    private val childFlow = container.childRepository.observeChild(localId)

    private val libraryFlow = childFlow.flatMapLatest { child ->
        child?.serverId
            ?.let { container.mediaLibraryRepository.observeLibrary(it) }
            ?: flowOf(emptyList())
    }

    private val evaluationFlow = combine(
        childFlow,
        container.intakeRepository.observeTemplates(),
        container.intakeRepository.observeAnswers(localId),
        libraryFlow,
    ) { child, templates, answers, library ->
        val evaluation = child?.let {
            evaluateIntake(
                templates = templates,
                answers = answers,
                childCountry = it.fields.country,
                joinedYear = it.fields.dateJoined?.take(4)?.toIntOrNull(),
                childMedia = library,
            )
        } ?: IntakeEvaluation.EMPTY
        ProfileSourceState(
            child = child,
            evaluation = evaluation,
            library = library,
            intakeCatalogDownloaded = templates.isNotEmpty(),
        )
    }

    val uiState: StateFlow<ChildProfileUiState> = combine(
        evaluationFlow,
        formState,
        container.sessionRepository.session,
        container.mediaRepository.observeAll(),
    ) { source, form, session, queuedMedia ->
        // Web auto-select: skip completed registries, land on the first
        // pending form; done once so staff picker choices stick.
        val effective = if (!form.selectionInitialized && source.evaluation.eligibleForms.isNotEmpty()) {
            val initial = if (source.evaluation.latestCompleted) {
                null
            } else {
                (source.evaluation.eligibleForms.firstOrNull { !it.isCompleted }
                    ?: source.evaluation.eligibleForms.firstOrNull())?.template?.id
            }
            formState.update { it.copy(selectedFormId = initial, selectionInitialized = true) }
            form.copy(selectedFormId = initial)
        } else {
            form
        }

        ChildProfileUiState(
            child = source.child,
            canManage = source.child != null &&
                session.permissions.canManageCountry(source.child.fields.country),
            intake = source.evaluation,
            intakeCatalogDownloaded = source.intakeCatalogDownloaded,
            selectedFormId = effective.selectedFormId,
            page = effective.page,
            drafts = effective.drafts,
            stagedCaptures = effective.stagedCaptures,
            unlockedFields = effective.unlockedFields,
            numericErrors = effective.numericErrors,
            saveStatus = effective.saveStatus,
            library = source.library,
            libraryError = effective.libraryError,
            queuedMediaCount = queuedMedia.count { it.childLocalId == localId },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChildProfileUiState())

    // region intake form

    fun selectForm(templateId: String?) {
        formState.value.stagedCaptures.values.forEach { it.file.delete() }
        formState.update {
            it.copy(
                selectedFormId = templateId,
                page = 1,
                drafts = emptyMap(),
                stagedCaptures = emptyMap(),
                unlockedFields = emptySet(),
                numericErrors = emptySet(),
                saveStatus = IntakeSaveStatus.Idle,
            )
        }
    }

    fun setPage(page: Int) = formState.update { it.copy(page = page.coerceAtLeast(1)) }

    fun updateAnswer(questionId: String, value: String, fieldType: IntakeFieldType) {
        formState.update { state ->
            val numeric = state.numericErrors.toMutableSet()
            if (fieldType == IntakeFieldType.NUMBER) {
                val invalid = value.isNotEmpty() && !value.all { it.isDigit() }
                if (invalid) numeric += questionId else numeric -= questionId
            }
            state.stagedCaptures[questionId]?.file?.delete()
            state.copy(
                drafts = state.drafts + (questionId to value),
                stagedCaptures = state.stagedCaptures - questionId,
                numericErrors = numeric,
                saveStatus = IntakeSaveStatus.Idle,
            )
        }
    }

    fun stageCapture(questionId: String, fieldType: IntakeFieldType, file: File) {
        formState.update { state ->
            state.stagedCaptures[questionId]?.file?.delete()
            state.copy(
                stagedCaptures = state.stagedCaptures +
                    (questionId to StagedIntakeCapture(file, fieldType)),
                drafts = state.drafts - questionId,
                saveStatus = IntakeSaveStatus.Idle,
            )
        }
    }

    /** Clears the staged/suggested/draft value for one unanswered question. */
    fun clearAnswer(questionId: String) {
        formState.update { state ->
            state.stagedCaptures[questionId]?.file?.delete()
            state.copy(
                drafts = state.drafts + (questionId to ""),
                stagedCaptures = state.stagedCaptures - questionId,
                saveStatus = IntakeSaveStatus.Idle,
            )
        }
    }

    fun toggleFieldUnlock(questionId: String) {
        formState.update {
            val unlocked = if (questionId in it.unlockedFields) {
                it.unlockedFields - questionId
            } else {
                it.unlockedFields + questionId
            }
            it.copy(unlockedFields = unlocked)
        }
    }

    fun saveForm() {
        val state = uiState.value
        val child = state.child ?: return
        val form = state.selectedForm ?: return
        if (state.saveStatus == IntakeSaveStatus.Saving) return
        if (state.numericErrors.isNotEmpty()) {
            formState.update { it.copy(saveStatus = IntakeSaveStatus.NumericError) }
            return
        }

        formState.update { it.copy(saveStatus = IntakeSaveStatus.Saving) }
        viewModelScope.launch {
            val permissions = container.sessionRepository.current().permissions

            // Stage captures into the encrypted pending queue first; a size or
            // storage rejection stops the save so nothing half-commits.
            val drafts = mutableMapOf<String, IntakeAnswerDraft>()
            for ((questionId, capture) in state.stagedCaptures) {
                val queued = container.mediaRepository.queueCapture(
                    childLocalId = child.localId,
                    type = capture.fieldType.mediaType,
                    usage = capture.fieldType.mediaUsage,
                    plainSizeBytes = capture.file.length(),
                    open = { capture.file.inputStream() },
                )
                when (queued) {
                    is QueueMediaResult.Queued -> {
                        capture.file.delete()
                        drafts[questionId] = IntakeAnswerDraft.Capture(queued.media.id)
                    }

                    QueueMediaResult.FileTooLarge -> {
                        formState.update { it.copy(saveStatus = IntakeSaveStatus.MediaTooLarge) }
                        return@launch
                    }

                    QueueMediaResult.StorageFull -> {
                        formState.update { it.copy(saveStatus = IntakeSaveStatus.StorageFull) }
                        return@launch
                    }
                }
            }

            form.template.questions.forEach { question ->
                if (drafts.containsKey(question.id)) return@forEach
                val draftValue = state.drafts[question.id]
                val viewAnswer = form.answers[question.id]
                when {
                    // Explicit edit (including clearing a suggestion).
                    draftValue != null -> {
                        drafts[question.id] =
                            if (question.fieldType.isMedia && draftValue.isNotBlank()) {
                                IntakeAnswerDraft.ExistingMedia(draftValue)
                            } else {
                                IntakeAnswerDraft.Text(draftValue)
                            }
                    }

                    // Untouched suggestion: saving commits it, like the web.
                    form.suggestedMedia.containsKey(question.id) &&
                        viewAnswer?.value?.isNotBlank() == true -> {
                        drafts[question.id] = IntakeAnswerDraft.ExistingMedia(viewAnswer.value)
                    }

                    else -> Unit
                }
            }

            val result = container.intakeRepository.saveForm(
                permissions = permissions,
                child = child,
                templateId = form.template.id,
                drafts = drafts,
            )
            when (result) {
                SaveIntakeResult.Unauthorized ->
                    formState.update { it.copy(saveStatus = IntakeSaveStatus.Unauthorized) }

                SaveIntakeResult.Saved -> {
                    formState.update {
                        it.copy(
                            saveStatus = IntakeSaveStatus.Saved,
                            drafts = emptyMap(),
                            stagedCaptures = emptyMap(),
                            unlockedFields = emptySet(),
                        )
                    }
                    delay(4_000)
                    formState.update {
                        if (it.saveStatus == IntakeSaveStatus.Saved) {
                            it.copy(saveStatus = IntakeSaveStatus.Idle)
                        } else {
                            it
                        }
                    }
                }
            }
        }
    }

    // endregion

    // region media library

    fun setAsProfile(mediaId: String) {
        val child = uiState.value.child ?: return
        viewModelScope.launch {
            val permissions = container.sessionRepository.current().permissions
            val result = container.mediaLibraryRepository.setAsProfile(permissions, child, mediaId)
            formState.update { it.copy(libraryError = result != LibraryActionResult.Queued) }
        }
    }

    fun deleteMedia(mediaId: String) {
        val child = uiState.value.child ?: return
        viewModelScope.launch {
            val permissions = container.sessionRepository.current().permissions
            val result = container.mediaLibraryRepository.deleteMedia(permissions, child, mediaId)
            formState.update { it.copy(libraryError = result != LibraryActionResult.Queued) }
        }
    }

    fun dismissLibraryError() = formState.update { it.copy(libraryError = false) }

    // endregion

    companion object {
        fun factory(container: AppContainer, localId: String): ViewModelProvider.Factory =
            viewModelFactory {
                initializer { ChildProfileViewModel(container, localId) }
            }
    }
}
