package org.rolf.field.feature.child

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlin.math.ceil
import org.rolf.field.R
import org.rolf.field.core.designsystem.RolfBadge
import org.rolf.field.core.designsystem.RolfColors
import org.rolf.field.core.designsystem.RolfDatePickerField
import org.rolf.field.core.designsystem.SectionCard
import org.rolf.field.core.model.EligibleIntakeForm
import org.rolf.field.core.model.IntakeFieldType
import org.rolf.field.core.model.IntakeQuestion
import org.rolf.field.feature.media.copyUriToCacheFile
import org.rolf.field.feature.media.newCaptureFile
import org.rolf.field.feature.media.rememberCameraGate

private const val QUESTIONS_PER_PAGE = 8

/**
 * Offline intake forms on the child profile, mirroring the web IntakeSection:
 * eligible-form picker with latest/completed badges and answered progress,
 * 8-question pages, saved-answer locking with pencil unlock for non-media
 * fields, and capture/upload media answers that queue for the next sync.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IntakeSection(
    state: ChildProfileUiState,
    viewModel: ChildProfileViewModel,
    snackbarHostState: SnackbarHostState,
    onOpenSyncCenter: () -> Unit,
) {
    SectionCard {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.intake_title),
                style = MaterialTheme.typography.titleMedium,
                color = RolfColors.Navy,
                modifier = Modifier.weight(1f),
            )
            // No pill when nothing is eligible — a bare "Completed" next to the
            // empty message reads as finished forms, like the web's early return.
            if (state.intake.eligibleForms.isNotEmpty()) {
                if (state.intake.latestCompleted) {
                    RolfBadge(
                        text = stringResource(R.string.intake_latest_completed),
                        container = RolfColors.SuccessContainer,
                        content = RolfColors.Success,
                    )
                } else {
                    RolfBadge(
                        text = stringResource(R.string.intake_latest_pending),
                        container = RolfColors.DangerContainer,
                        content = RolfColors.Danger,
                    )
                }
            }
        }

        if (state.intake.eligibleForms.isEmpty()) {
            Text(
                text = stringResource(
                    if (state.intakeCatalogDownloaded) {
                        R.string.intake_empty
                    } else {
                        R.string.intake_catalog_missing
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                fontStyle = FontStyle.Italic,
                color = RolfColors.TextMuted,
            )
            if (!state.intakeCatalogDownloaded) {
                OutlinedButton(onClick = onOpenSyncCenter) {
                    Text(stringResource(R.string.intake_open_sync_center))
                }
            }
            return@SectionCard
        }

        Text(
            text = stringResource(R.string.intake_english_only),
            style = MaterialTheme.typography.bodySmall,
            color = RolfColors.Warning,
        )

        FormPicker(state, viewModel)

        val form = state.selectedForm
        if (form == null) {
            Text(
                text = stringResource(R.string.intake_select_help),
                style = MaterialTheme.typography.bodyMedium,
                color = RolfColors.TextMuted,
            )
        } else if (state.canManage) {
            FormBody(state, form, viewModel, snackbarHostState)
        } else {
            // Read-only outside assigned countries: answers show, inputs don't.
            Text(
                text = stringResource(R.string.child_view_only),
                style = MaterialTheme.typography.bodySmall,
                color = RolfColors.TextMuted,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FormPicker(state: ChildProfileUiState, viewModel: ChildProfileViewModel) {
    var expanded by remember { mutableStateOf(false) }
    val selected = state.selectedForm

    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = selected?.template?.title ?: stringResource(R.string.intake_choose_form),
            onValueChange = {},
            readOnly = true,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(R.string.intake_choose_form),
                        fontStyle = FontStyle.Italic,
                        color = RolfColors.TextMuted,
                    )
                },
                onClick = {
                    viewModel.selectForm(null)
                    expanded = false
                },
            )
            // Actionable (pending) forms first, completed below, like the web.
            val displayForms = state.intake.eligibleForms.sortedBy { it.isCompleted }
            displayForms.forEach { form ->
                DropdownMenuItem(
                    text = { FormPickerRow(state, form) },
                    onClick = {
                        viewModel.selectForm(form.template.id)
                        expanded = false
                    },
                )
            }
        }
    }

    if (selected != null) {
        val total = selected.template.questions.size
        val answered = state.answeredCount(selected)
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LinearProgressIndicator(
                progress = { if (total == 0) 0f else answered.toFloat() / total },
                color = RolfColors.Teal,
                trackColor = RolfColors.Stone,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.intake_answered_count, answered, total),
                style = MaterialTheme.typography.bodySmall,
                color = RolfColors.TextMuted,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FormPickerRow(state: ChildProfileUiState, form: EligibleIntakeForm) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = form.template.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Bold,
                color = RolfColors.Navy,
            )
            if (form.isLatest) {
                RolfBadge(
                    text = stringResource(R.string.intake_latest_badge),
                    container = RolfColors.Sky,
                    content = RolfColors.Navy,
                )
            }
            if (form.isCompleted) {
                RolfBadge(
                    text = stringResource(R.string.intake_completed),
                    container = RolfColors.SuccessContainer,
                    content = RolfColors.Success,
                )
            } else {
                RolfBadge(
                    text = stringResource(R.string.intake_pending),
                    container = RolfColors.WarningContainer,
                    content = RolfColors.Warning,
                )
            }
        }
        Text(
            text = stringResource(
                R.string.intake_answered_count,
                state.answeredCount(form),
                form.template.questions.size,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = RolfColors.TextMuted,
        )
    }
}

@Composable
private fun FormBody(
    state: ChildProfileUiState,
    form: EligibleIntakeForm,
    viewModel: ChildProfileViewModel,
    snackbarHostState: SnackbarHostState,
) {
    val context = LocalContext.current
    val withCameraPermission = rememberCameraGate(snackbarHostState)

    // One launcher set serves every media question; the target question rides
    // in these holders, like pendingPhotoFile on the edit screen.
    var captureTarget by remember { mutableStateOf<Pair<IntakeQuestion, File>?>(null) }
    var pickTarget by remember { mutableStateOf<IntakeQuestion?>(null) }

    val photoLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { success ->
        val (question, file) = captureTarget ?: return@rememberLauncherForActivityResult
        captureTarget = null
        if (success && file.exists()) {
            viewModel.stageCapture(question.id, question.fieldType, file)
        } else {
            file.delete()
        }
    }
    val videoLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CaptureVideo(),
    ) { success ->
        val (question, file) = captureTarget ?: return@rememberLauncherForActivityResult
        captureTarget = null
        if (success && file.exists()) {
            viewModel.stageCapture(question.id, question.fieldType, file)
        } else {
            file.delete()
        }
    }
    val pickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        val question = pickTarget ?: return@rememberLauncherForActivityResult
        pickTarget = null
        val fallback = if (question.fieldType.isVideo) "mp4" else "jpg"
        uri?.let { copyUriToCacheFile(context, it, "intake-gallery", fallback) }
            ?.let { viewModel.stageCapture(question.id, question.fieldType, it) }
    }

    val totalPages = ceil(form.template.questions.size / QUESTIONS_PER_PAGE.toFloat())
        .toInt()
        .coerceAtLeast(1)
    val page = state.page.coerceIn(1, totalPages)
    val startIndex = (page - 1) * QUESTIONS_PER_PAGE
    val visibleQuestions = form.template.questions.drop(startIndex).take(QUESTIONS_PER_PAGE)

    visibleQuestions.forEachIndexed { index, question ->
        QuestionCard(
            state = state,
            form = form,
            question = question,
            number = startIndex + index + 1,
            viewModel = viewModel,
            onTakeMedia = {
                withCameraPermission {
                    val extension = if (question.fieldType.isVideo) "mp4" else "jpg"
                    val (file, uri) = newCaptureFile(context, "intake-${question.fieldType.wire}", extension)
                    captureTarget = question to file
                    if (question.fieldType.isVideo) videoLauncher.launch(uri) else photoLauncher.launch(uri)
                }
            },
            onPickMedia = {
                pickTarget = question
                pickerLauncher.launch(
                    PickVisualMediaRequest(
                        if (question.fieldType.isVideo) {
                            ActivityResultContracts.PickVisualMedia.VideoOnly
                        } else {
                            ActivityResultContracts.PickVisualMedia.ImageOnly
                        },
                    ),
                )
            },
        )
    }

    if (totalPages > 1) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = { viewModel.setPage(page - 1) },
                enabled = page > 1,
            ) { Text(stringResource(R.string.intake_prev)) }
            Text(
                text = stringResource(R.string.intake_page_of, page, totalPages),
                style = MaterialTheme.typography.labelMedium,
                fontFamily = FontFamily.Monospace,
                color = RolfColors.TextMuted,
            )
            OutlinedButton(
                onClick = { viewModel.setPage(page + 1) },
                enabled = page < totalPages,
            ) { Text(stringResource(R.string.intake_next)) }
        }
    }

    SaveFooter(state, viewModel)
}

@Composable
private fun SaveFooter(state: ChildProfileUiState, viewModel: ChildProfileViewModel) {
    when (state.saveStatus) {
        IntakeSaveStatus.Saved -> StatusText(stringResource(R.string.intake_saved), RolfColors.Success)
        IntakeSaveStatus.NumericError -> StatusText(stringResource(R.string.intake_numeric_error), RolfColors.Danger)
        IntakeSaveStatus.Unauthorized -> StatusText(stringResource(R.string.intake_unauthorized), RolfColors.Danger)
        IntakeSaveStatus.MediaTooLarge -> StatusText(
            stringResource(R.string.media_photo_too_large, 15),
            RolfColors.Danger,
        )

        IntakeSaveStatus.StorageFull -> StatusText(stringResource(R.string.media_storage_full), RolfColors.Danger)
        IntakeSaveStatus.Idle, IntakeSaveStatus.Saving -> Unit
    }

    Button(
        onClick = viewModel::saveForm,
        enabled = state.saveStatus != IntakeSaveStatus.Saving,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            if (state.saveStatus == IntakeSaveStatus.Saving) {
                stringResource(R.string.intake_saving)
            } else {
                stringResource(R.string.intake_save)
            },
        )
    }
}

@Composable
private fun StatusText(text: String, color: androidx.compose.ui.graphics.Color) {
    Text(text = text, style = MaterialTheme.typography.bodySmall, color = color)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuestionCard(
    state: ChildProfileUiState,
    form: EligibleIntakeForm,
    question: IntakeQuestion,
    number: Int,
    viewModel: ChildProfileViewModel,
    onTakeMedia: () -> Unit,
    onPickMedia: () -> Unit,
) {
    val isMedia = question.fieldType.isMedia
    val isDbLocked = question.id in form.lockedQuestionIds
    val isUnlockedLocally = question.id in state.unlockedFields
    // Pencil unlock only bypasses the lock for non-media fields, like the web.
    val isLocked = if (isMedia) isDbLocked else isDbLocked && !isUnlockedLocally
    val isBlank = !state.isAnswered(question.id)
    val shape = RoundedCornerShape(8.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, RolfColors.Stone, shape)
            .background(MaterialTheme.colorScheme.surface, shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "#$number",
                style = MaterialTheme.typography.labelLarge,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = RolfColors.Teal,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = question.questionText,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isLocked) RolfColors.TextMuted else RolfColors.Navy,
                )
                if (isBlank) {
                    Text(
                        text = stringResource(R.string.intake_required),
                        style = MaterialTheme.typography.bodySmall,
                        fontStyle = FontStyle.Italic,
                        color = RolfColors.Danger,
                    )
                }
            }
            if (isDbLocked) {
                Icon(
                    Icons.Filled.Lock,
                    contentDescription = stringResource(R.string.intake_locked),
                    tint = RolfColors.TextMuted,
                    modifier = Modifier.size(16.dp),
                )
            }
            if (isDbLocked && !isMedia) {
                IconButton(onClick = { viewModel.toggleFieldUnlock(question.id) }) {
                    Icon(
                        Icons.Filled.Edit,
                        contentDescription = stringResource(R.string.intake_unlock_field),
                        tint = if (isUnlockedLocally) RolfColors.Teal else RolfColors.TextMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        if (isMedia) {
            MediaAnswer(state, form, question, isLocked, onTakeMedia, onPickMedia, viewModel)
        } else {
            ScalarAnswer(state, question, isLocked, viewModel)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScalarAnswer(
    state: ChildProfileUiState,
    question: IntakeQuestion,
    isLocked: Boolean,
    viewModel: ChildProfileViewModel,
) {
    val value = state.displayValue(question.id)

    if (isLocked) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            enabled = false,
            modifier = Modifier.fillMaxWidth(),
        )
        return
    }

    when (question.fieldType) {
        IntakeFieldType.SELECT -> {
            var expanded by remember { mutableStateOf(false) }
            ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                OutlinedTextField(
                    value = value.ifBlank { stringResource(R.string.intake_choose_option) },
                    onValueChange = {},
                    readOnly = true,
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .menuAnchor(),
                )
                ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.intake_choose_option)) },
                        onClick = {
                            viewModel.updateAnswer(question.id, "", question.fieldType)
                            expanded = false
                        },
                    )
                    question.choices.forEach { choice ->
                        DropdownMenuItem(
                            text = { Text(choice) },
                            onClick = {
                                viewModel.updateAnswer(question.id, choice, question.fieldType)
                                expanded = false
                            },
                        )
                    }
                }
            }
        }

        IntakeFieldType.BOOLEAN -> {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    "Yes" to stringResource(R.string.intake_yes),
                    "No" to stringResource(R.string.intake_no),
                ).forEach { (wire, label) ->
                    val chosen = value == wire
                    OutlinedButton(
                        onClick = {
                            viewModel.updateAnswer(
                                question.id,
                                if (chosen) "" else wire,
                                question.fieldType,
                            )
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        if (chosen) {
                            Icon(
                                Icons.Filled.Check,
                                contentDescription = null,
                                tint = RolfColors.Teal,
                                modifier = Modifier
                                    .size(16.dp)
                                    .padding(end = 2.dp),
                            )
                        }
                        Text(label, color = if (chosen) RolfColors.Teal else RolfColors.Navy)
                    }
                }
            }
        }

        IntakeFieldType.DATE -> RolfDatePickerField(
            label = "",
            isoDate = value,
            onDateSelected = { viewModel.updateAnswer(question.id, it, question.fieldType) },
        )

        else -> {
            val isNumber = question.fieldType == IntakeFieldType.NUMBER
            val hasError = question.id in state.numericErrors
            OutlinedTextField(
                value = value,
                onValueChange = { viewModel.updateAnswer(question.id, it, question.fieldType) },
                placeholder = {
                    Text(stringResource(R.string.intake_placeholder, question.fieldType.wire))
                },
                isError = hasError,
                supportingText = if (hasError) {
                    { Text(stringResource(R.string.intake_digits_only), color = RolfColors.Danger) }
                } else {
                    null
                },
                keyboardOptions = if (isNumber) {
                    KeyboardOptions(keyboardType = KeyboardType.Number)
                } else {
                    KeyboardOptions.Default
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MediaAnswer(
    state: ChildProfileUiState,
    form: EligibleIntakeForm,
    question: IntakeQuestion,
    isLocked: Boolean,
    onTakeMedia: () -> Unit,
    onPickMedia: () -> Unit,
    viewModel: ChildProfileViewModel,
) {
    if (isLocked) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(RolfColors.Ice, RoundedCornerShape(8.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(R.string.intake_media_locked_body),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = RolfColors.Navy,
            )
            Text(
                text = stringResource(R.string.intake_media_locked_hint),
                style = MaterialTheme.typography.bodySmall,
                color = RolfColors.TextMuted,
            )
        }
        return
    }

    if (question.fieldType.isProfileMedia) {
        Text(
            text = stringResource(
                if (question.fieldType.isVideo) {
                    R.string.intake_profile_video_note
                } else {
                    R.string.intake_profile_photo_note
                },
            ),
            style = MaterialTheme.typography.bodySmall,
            color = RolfColors.Navy.copy(alpha = 0.8f),
        )
    }

    val staged = state.stagedCaptures[question.id]
    val suggestionActive = form.suggestedMedia.containsKey(question.id) &&
        staged == null &&
        !state.drafts.containsKey(question.id) &&
        state.displayValue(question.id).isNotBlank()

    if (suggestionActive) {
        val date = DateFormat.getDateInstance(DateFormat.MEDIUM)
            .format(Date(form.suggestedMedia.getValue(question.id)))
        Text(
            text = stringResource(
                if (question.fieldType.isVideo) {
                    R.string.intake_prefilled_video
                } else {
                    R.string.intake_prefilled_photo
                },
                date,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = RolfColors.Navy.copy(alpha = 0.8f),
        )
    }

    if (staged != null) {
        Text(
            text = stringResource(R.string.intake_media_attached),
            style = MaterialTheme.typography.bodySmall,
            color = RolfColors.Success,
        )
    }

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        OutlinedButton(onClick = onTakeMedia) {
            Text(
                stringResource(
                    if (question.fieldType.isVideo) R.string.media_record_video else R.string.media_take_photo,
                ),
            )
        }
        OutlinedButton(onClick = onPickMedia) {
            Text(
                stringResource(
                    if (question.fieldType.isVideo) R.string.media_upload_video else R.string.media_upload_photo,
                ),
            )
        }
        if (staged != null || suggestionActive) {
            OutlinedButton(onClick = { viewModel.clearAnswer(question.id) }) {
                Text(stringResource(R.string.intake_remove))
            }
        }
    }
}
