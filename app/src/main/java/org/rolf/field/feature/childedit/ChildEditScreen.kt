package org.rolf.field.feature.childedit

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File
import org.rolf.field.R
import org.rolf.field.core.designsystem.FieldRow
import org.rolf.field.core.designsystem.RolfColors
import org.rolf.field.core.designsystem.SectionCard
import org.rolf.field.core.model.ChildStatus
import org.rolf.field.core.model.PendingMediaType
import org.rolf.field.core.model.Subject
import org.rolf.field.feature.nav.appContainer

/**
 * Shared form: a 4-step wizard for new registrations (matching the web app's
 * Basic Info → About Them → Photo & Video → Review) and a single scrolling
 * form for edits. Everything works fully offline.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChildEditScreen(
    localId: String?,
    onDone: () -> Unit,
) {
    val container = appContainer()
    val viewModel: ChildEditViewModel = viewModel(
        key = "edit-${localId ?: "new"}",
        factory = ChildEditViewModel.factory(container, localId),
    )
    val state by viewModel.uiState.collectAsState()

    LaunchedEffect(state.done) {
        if (state.done) onDone()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (state.isNew) {
                            stringResource(R.string.register_title)
                        } else {
                            stringResource(R.string.edit_header)
                        },
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onDone) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.edit_cancel),
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = RolfColors.Navy,
                    titleContentColor = RolfColors.Ice,
                    navigationIconContentColor = RolfColors.Ice,
                ),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.isNew) {
                WizardHeader(state)
                when (state.step) {
                    EditStep.BASIC -> BasicInfoSection(state, viewModel)
                    EditStep.ABOUT -> AboutSection(state, viewModel)
                    EditStep.MEDIA -> MediaSection(state, viewModel)
                    EditStep.REVIEW -> ReviewSection(state)
                }
                ValidationAndErrors(state)
                WizardControls(state, viewModel)
            } else {
                BasicInfoSection(state, viewModel)
                AboutSection(state, viewModel)
                StatusSection(state, viewModel)
                MediaSection(state, viewModel)
                ValidationAndErrors(state)
                Button(
                    onClick = viewModel::save,
                    enabled = !state.saving,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (state.saving) stringResource(R.string.register_saving)
                        else stringResource(R.string.edit_save_changes),
                    )
                }
            }
        }
    }
}

@Composable
private fun WizardHeader(state: ChildEditUiState) {
    val steps = EditStep.entries
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(
                R.string.register_step,
                steps.indexOf(state.step) + 1,
                steps.size,
            ),
            style = MaterialTheme.typography.labelMedium,
            color = RolfColors.TextMuted,
        )
        LinearProgressIndicator(
            progress = { (steps.indexOf(state.step) + 1f) / steps.size },
            modifier = Modifier.fillMaxWidth(),
            color = RolfColors.Teal,
            trackColor = RolfColors.Stone,
        )
        Text(
            text = when (state.step) {
                EditStep.BASIC -> stringResource(R.string.register_step_basic)
                EditStep.ABOUT -> stringResource(R.string.register_step_about)
                EditStep.MEDIA -> stringResource(R.string.register_step_media)
                EditStep.REVIEW -> stringResource(R.string.register_step_review)
            },
            style = MaterialTheme.typography.titleMedium,
            color = RolfColors.Navy,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BasicInfoSection(state: ChildEditUiState, viewModel: ChildEditViewModel) {
    SectionCard(title = stringResource(R.string.edit_basic_info)) {
        OutlinedTextField(
            value = state.fields.firstName,
            onValueChange = { value -> viewModel.updateFields { it.copy(firstName = value) } },
            label = { Text(stringResource(R.string.register_first_name)) },
            supportingText = { Text(stringResource(R.string.register_english_only_help)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.fields.lastName,
            onValueChange = { value -> viewModel.updateFields { it.copy(lastName = value) } },
            label = { Text(stringResource(R.string.register_last_name)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.birthDateText,
            onValueChange = viewModel::setBirthDateText,
            label = { Text(stringResource(R.string.register_date_of_birth)) },
            placeholder = { Text("YYYY-MM-DD") },
            singleLine = true,
            isError = state.birthDateText.isNotBlank() && parseIsoDate(state.birthDateText) == null,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.dateJoinedText,
            onValueChange = viewModel::setDateJoinedText,
            label = { Text(stringResource(R.string.register_date_joined_home)) },
            placeholder = { Text("YYYY-MM-DD") },
            singleLine = true,
            isError = state.dateJoinedText.isNotBlank() && parseIsoDate(state.dateJoinedText) == null,
            modifier = Modifier.fillMaxWidth(),
        )
        CountryDropdown(state, viewModel)
        RolfIdInfo(state)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CountryDropdown(state: ChildEditUiState, viewModel: ChildEditViewModel) {
    var expanded by remember { mutableStateOf(false) }
    // Country moves are an admin operation on the web; the field app locks it
    // after registration like ROLF ID.
    val enabled = state.isNew
    ExposedDropdownMenuBox(
        expanded = expanded && enabled,
        onExpandedChange = { if (enabled) expanded = it },
    ) {
        OutlinedTextField(
            value = state.fields.country.ifBlank { stringResource(R.string.register_select_country) },
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = { Text(stringResource(R.string.register_country)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(),
        )
        ExposedDropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            state.countries.forEach { country ->
                DropdownMenuItem(
                    text = { Text(country.name) },
                    onClick = {
                        viewModel.setCountry(country.name)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun RolfIdInfo(state: ChildEditUiState) {
    if (!state.isNew) {
        FieldRow(
            label = stringResource(R.string.register_rolf_id),
            value = state.rolfId ?: stringResource(R.string.child_rolf_id_unknown),
        )
        Text(
            text = stringResource(R.string.edit_id_help_staff),
            style = MaterialTheme.typography.bodySmall,
            color = RolfColors.TextMuted,
        )
        return
    }
    if (state.fields.country.isBlank()) return
    val remaining = state.idsRemaining
    if (remaining != null && remaining <= 0) {
        Text(
            text = stringResource(R.string.register_id_block_exhausted),
            style = MaterialTheme.typography.bodySmall,
            color = RolfColors.Warning,
        )
    } else {
        Text(
            text = stringResource(R.string.register_id_from_block),
            style = MaterialTheme.typography.bodySmall,
            color = RolfColors.TextMuted,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AboutSection(state: ChildEditUiState, viewModel: ChildEditViewModel) {
    SectionCard(title = stringResource(R.string.edit_about_them)) {
        OutlinedTextField(
            value = state.fields.careerAspiration,
            onValueChange = { value -> viewModel.updateFields { it.copy(careerAspiration = value) } },
            label = { Text(stringResource(R.string.register_career_question)) },
            placeholder = { Text(stringResource(R.string.register_career_placeholder)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        SubjectDropdown(state, viewModel)
        OutlinedTextField(
            value = state.fields.hobby,
            onValueChange = { value -> viewModel.updateFields { it.copy(hobby = value) } },
            label = { Text(stringResource(R.string.register_hobbies)) },
            placeholder = { Text(stringResource(R.string.register_hobbies_placeholder)) },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.fields.bio,
            onValueChange = { value -> viewModel.updateFields { it.copy(bio = value) } },
            label = { Text(stringResource(R.string.register_short_bio)) },
            placeholder = { Text(stringResource(R.string.register_bio_placeholder)) },
            minLines = 3,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.fields.notes,
            onValueChange = { value -> viewModel.updateFields { it.copy(notes = value) } },
            label = { Text(stringResource(R.string.register_internal_notes)) },
            placeholder = { Text(stringResource(R.string.register_notes_placeholder)) },
            minLines = 3,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SubjectDropdown(state: ChildEditUiState, viewModel: ChildEditViewModel) {
    var expanded by remember { mutableStateOf(false) }
    val labels = mapOf(
        Subject.MATH to stringResource(R.string.subject_math),
        Subject.LANGUAGE to stringResource(R.string.subject_language),
        Subject.SCIENCE to stringResource(R.string.subject_science),
        Subject.SOCIAL_STUDIES to stringResource(R.string.subject_social_studies),
        Subject.GYM to stringResource(R.string.subject_gym),
        Subject.MUSIC to stringResource(R.string.subject_music),
        Subject.ART to stringResource(R.string.subject_art),
        Subject.HISTORY to stringResource(R.string.subject_history),
        Subject.OTHER to stringResource(R.string.subject_other),
    )
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = state.fields.favoriteSubject,
            onValueChange = { value -> viewModel.updateFields { it.copy(favoriteSubject = value) } },
            label = { Text(stringResource(R.string.register_favorite_subject)) },
            placeholder = { Text(stringResource(R.string.register_custom_subject_placeholder)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            Subject.entries.forEach { subject ->
                DropdownMenuItem(
                    text = { Text(labels.getValue(subject)) },
                    onClick = {
                        // Stored value stays in English (the wire value); the
                        // menu label follows the UI language.
                        viewModel.updateFields { it.copy(favoriteSubject = subject.wire) }
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun StatusSection(state: ChildEditUiState, viewModel: ChildEditViewModel) {
    SectionCard(title = stringResource(R.string.edit_child_status)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = state.fields.status == ChildStatus.ACTIVE.wire,
                onClick = { viewModel.updateFields { it.copy(status = ChildStatus.ACTIVE.wire) } },
                label = { Text(stringResource(R.string.child_status_active)) },
            )
            FilterChip(
                selected = state.fields.status == ChildStatus.INACTIVE.wire,
                onClick = { viewModel.updateFields { it.copy(status = ChildStatus.INACTIVE.wire) } },
                label = { Text(stringResource(R.string.child_status_inactive)) },
            )
        }
        if (state.fields.status == ChildStatus.INACTIVE.wire) {
            Text(
                text = stringResource(R.string.edit_inactive_help),
                style = MaterialTheme.typography.bodySmall,
                color = RolfColors.Warning,
            )
        }
    }
}

@Composable
private fun MediaSection(state: ChildEditUiState, viewModel: ChildEditViewModel) {
    val context = LocalContext.current

    fun captureFile(prefix: String, extension: String): Pair<File, Uri> {
        val dir = File(context.cacheDir, "capture").apply { mkdirs() }
        val file = File(dir, "$prefix-${System.currentTimeMillis()}.$extension")
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        return file to uri
    }

    var pendingPhotoFile by remember { mutableStateOf<File?>(null) }
    var pendingVideoFile by remember { mutableStateOf<File?>(null) }

    val photoLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { success ->
        val file = pendingPhotoFile
        if (success && file != null && file.exists()) {
            viewModel.attachCapture(PendingMediaType.PHOTO, file)
        } else {
            file?.delete()
        }
    }
    val videoLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CaptureVideo(),
    ) { success ->
        val file = pendingVideoFile
        if (success && file != null && file.exists()) {
            viewModel.attachCapture(PendingMediaType.VIDEO, file)
        } else {
            file?.delete()
        }
    }

    SectionCard(title = stringResource(R.string.edit_photo_video)) {
        Text(
            text = stringResource(R.string.register_media_limit),
            style = MaterialTheme.typography.bodySmall,
            color = RolfColors.TextMuted,
        )
        Text(
            text = stringResource(R.string.media_encrypted_note),
            style = MaterialTheme.typography.bodySmall,
            color = RolfColors.TextMuted,
        )

        Text(
            text = stringResource(R.string.register_profile_photo),
            style = MaterialTheme.typography.titleSmall,
            color = RolfColors.Navy,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                val (file, uri) = captureFile("photo", "jpg")
                pendingPhotoFile = file
                photoLauncher.launch(uri)
            }) {
                Text(
                    if (state.capturedPhoto == null) stringResource(R.string.media_take_photo)
                    else stringResource(R.string.media_retake_photo),
                )
            }
            if (state.capturedPhoto != null) {
                OutlinedButton(onClick = { viewModel.removeCapture(PendingMediaType.PHOTO) }) {
                    Text(stringResource(R.string.media_remove_photo))
                }
            }
        }
        if (state.capturedPhoto != null) {
            Text(
                text = stringResource(R.string.register_review_file_captured),
                style = MaterialTheme.typography.bodySmall,
                color = RolfColors.Success,
            )
        }

        Text(
            text = stringResource(R.string.register_short_video),
            style = MaterialTheme.typography.titleSmall,
            color = RolfColors.Navy,
        )
        Text(
            text = stringResource(R.string.media_video_instruction),
            style = MaterialTheme.typography.bodySmall,
            color = RolfColors.TextMuted,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                val (file, uri) = captureFile("video", "mp4")
                pendingVideoFile = file
                videoLauncher.launch(uri)
            }) {
                Text(stringResource(R.string.media_record_video))
            }
            if (state.capturedVideo != null) {
                OutlinedButton(onClick = { viewModel.removeCapture(PendingMediaType.VIDEO) }) {
                    Text(stringResource(R.string.media_remove_video))
                }
            }
        }
        if (state.capturedVideo != null) {
            Text(
                text = stringResource(R.string.register_review_file_captured),
                style = MaterialTheme.typography.bodySmall,
                color = RolfColors.Success,
            )
        }
    }
}

@Composable
private fun ReviewSection(state: ChildEditUiState) {
    val none = stringResource(R.string.register_review_none)
    SectionCard(title = stringResource(R.string.register_step_review)) {
        FieldRow(
            label = stringResource(R.string.register_review_full_name),
            value = state.fields.displayName.ifBlank { none },
        )
        FieldRow(
            label = stringResource(R.string.register_review_date_of_birth),
            value = state.birthDateText.ifBlank { none },
        )
        FieldRow(
            label = stringResource(R.string.register_review_date_joined),
            value = state.dateJoinedText.ifBlank { none },
        )
        FieldRow(
            label = stringResource(R.string.register_review_country),
            value = state.fields.country.ifBlank { none },
        )
        FieldRow(
            label = stringResource(R.string.register_review_career),
            value = state.fields.careerAspiration.ifBlank { none },
        )
        FieldRow(
            label = stringResource(R.string.register_review_subject),
            value = state.fields.favoriteSubject.ifBlank { none },
        )
        FieldRow(
            label = stringResource(R.string.register_review_hobbies),
            value = state.fields.hobby.ifBlank { none },
        )
        FieldRow(
            label = stringResource(R.string.register_review_bio),
            value = state.fields.bio.ifBlank { none },
        )
        FieldRow(
            label = stringResource(R.string.register_review_photo),
            value = if (state.capturedPhoto != null) {
                stringResource(R.string.register_review_file_captured)
            } else {
                none
            },
        )
        FieldRow(
            label = stringResource(R.string.register_review_video),
            value = if (state.capturedVideo != null) {
                stringResource(R.string.register_review_file_captured)
            } else {
                none
            },
        )
        if ((state.idsRemaining ?: 1) <= 0) {
            Text(
                text = stringResource(R.string.register_id_block_exhausted),
                style = MaterialTheme.typography.bodySmall,
                color = RolfColors.Warning,
            )
        }
    }
}

@Composable
private fun ValidationAndErrors(state: ChildEditUiState) {
    if (state.validationError) {
        Text(
            text = stringResource(R.string.register_required_error),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
    when (state.mediaError) {
        MediaError.PHOTO_TOO_LARGE -> Text(
            text = stringResource(R.string.media_photo_too_large, 15),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )

        MediaError.VIDEO_TOO_LARGE -> Text(
            text = stringResource(R.string.media_video_too_large, 50),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )

        MediaError.STORAGE_FULL -> Text(
            text = stringResource(R.string.media_storage_full),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )

        null -> Unit
    }
}

@Composable
private fun WizardControls(state: ChildEditUiState, viewModel: ChildEditViewModel) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (state.step != EditStep.BASIC) {
            OutlinedButton(
                onClick = viewModel::previousStep,
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.register_back))
            }
        }
        Button(
            onClick = {
                if (state.step == EditStep.REVIEW) viewModel.save() else viewModel.nextStep()
            },
            enabled = !state.saving,
            modifier = Modifier.weight(1f),
        ) {
            Text(
                when {
                    state.saving -> stringResource(R.string.register_saving)
                    state.step == EditStep.REVIEW -> stringResource(R.string.registry_register_child)
                    else -> stringResource(R.string.register_continue)
                },
            )
        }
    }
}
