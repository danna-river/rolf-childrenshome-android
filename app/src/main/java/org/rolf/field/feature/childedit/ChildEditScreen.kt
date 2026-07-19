package org.rolf.field.feature.childedit

import android.net.Uri
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File
import org.rolf.field.R
import org.rolf.field.core.designsystem.FieldRow
import org.rolf.field.core.designsystem.RolfColors
import org.rolf.field.core.designsystem.RolfDatePickerField
import org.rolf.field.core.designsystem.SectionCard
import org.rolf.field.core.model.ChildStatus
import org.rolf.field.core.model.PendingMediaType
import org.rolf.field.core.model.Subject
import org.rolf.field.feature.media.copyUriToCacheFile
import org.rolf.field.feature.media.newCaptureFile
import org.rolf.field.feature.media.rememberCameraGate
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
    onDone: (savedLocalId: String?) -> Unit,
) {
    val container = appContainer()
    val viewModel: ChildEditViewModel = viewModel(
        key = "edit-${localId ?: "new"}",
        factory = ChildEditViewModel.factory(container, localId),
    )
    val state by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    var showDiscardDialog by remember { mutableStateOf(false) }

    LaunchedEffect(state.done, state.savedLocalId) {
        if (state.done) onDone(state.savedLocalId)
    }

    // Backing out with unsaved edits (system back or the top-bar arrow) asks
    // for confirmation instead of silently dropping the changes.
    fun requestExit() {
        if (state.hasUnsavedChanges) showDiscardDialog = true else onDone(null)
    }
    BackHandler(enabled = state.hasUnsavedChanges) { showDiscardDialog = true }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            title = { Text(stringResource(R.string.edit_discard_title)) },
            text = { Text(stringResource(R.string.edit_discard_body)) },
            confirmButton = {
                TextButton(onClick = {
                    showDiscardDialog = false
                    onDone(null)
                }) {
                    Text(stringResource(R.string.edit_discard_confirm), color = RolfColors.Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardDialog = false }) {
                    Text(stringResource(R.string.edit_keep_editing))
                }
            },
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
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
                    IconButton(onClick = ::requestExit) {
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
        bottomBar = {
            // Docked save bar for edits: the button stays visible however far
            // the form scrolls. The wizard keeps its own step controls.
            if (!state.isNew) {
                Surface(shadowElevation = 8.dp) {
                    Button(
                        onClick = viewModel::save,
                        enabled = !state.saving,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                    ) {
                        Text(
                            if (state.saving) stringResource(R.string.register_saving)
                            else stringResource(R.string.edit_save_changes),
                        )
                    }
                }
            }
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
                    EditStep.MEDIA -> MediaSection(state, viewModel, snackbarHostState)
                    EditStep.REVIEW -> ReviewSection(state)
                }
                ValidationAndErrors(state)
                WizardControls(state, viewModel)
            } else {
                BasicInfoSection(state, viewModel)
                AboutSection(state, viewModel)
                StatusSection(state, viewModel)
                MediaSection(state, viewModel, snackbarHostState)
                LibrarySection(state, viewModel, snackbarHostState)
                ValidationAndErrors(state)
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

/** Whole years between an ISO date and today, like the web form's calcAge. */
fun yearsSince(isoDate: String, nowEpochMillis: Long = System.currentTimeMillis()): Int? {
    val (year, month, day) = parseIsoDate(isoDate) ?: return null
    val now = java.util.Calendar.getInstance().apply { timeInMillis = nowEpochMillis }
    var years = now.get(java.util.Calendar.YEAR) - year
    val beforeAnniversary =
        now.get(java.util.Calendar.MONTH) + 1 < month ||
            (now.get(java.util.Calendar.MONTH) + 1 == month &&
                now.get(java.util.Calendar.DAY_OF_MONTH) < day)
    if (beforeAnniversary) years -= 1
    return years.coerceAtLeast(0)
}

/** Sky-blue inline badge like the web form's calculated-age chip. */
@Composable
private fun CalculatedBadge(value: String, label: String) {
    Row(
        modifier = Modifier
            .background(RolfColors.Sky.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = RolfColors.Navy,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = RolfColors.Navy.copy(alpha = 0.5f),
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
        RolfDatePickerField(
            label = stringResource(R.string.register_date_of_birth),
            isoDate = state.birthDateText,
            onDateSelected = viewModel::setBirthDateText,
            isError = state.birthDateText.isNotBlank() && parseIsoDate(state.birthDateText) == null,
            modifier = Modifier.fillMaxWidth(),
        )
        yearsSince(state.birthDateText)?.let { age ->
            CalculatedBadge(
                value = age.toString(),
                label = stringResource(R.string.register_years_old),
            )
        }
        RolfDatePickerField(
            label = stringResource(R.string.register_date_joined_home),
            isoDate = state.dateJoinedText,
            onDateSelected = viewModel::setDateJoinedText,
            isError = state.dateJoinedText.isNotBlank() && parseIsoDate(state.dateJoinedText) == null,
            modifier = Modifier.fillMaxWidth(),
        )
        if (!state.isNew) {
            yearsSince(state.dateJoinedText)?.let { years ->
                CalculatedBadge(
                    value = years.toString(),
                    label = stringResource(R.string.edit_years_in_home),
                )
            }
        }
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
    Text(
        text = stringResource(R.string.register_id_assigned_on_sync),
        style = MaterialTheme.typography.bodySmall,
        color = RolfColors.TextMuted,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AboutSection(state: ChildEditUiState, viewModel: ChildEditViewModel) {
    SectionCard(title = stringResource(R.string.edit_about_them)) {
        Text(
            text = stringResource(R.string.register_english_only_help),
            style = MaterialTheme.typography.bodySmall,
            color = RolfColors.Warning,
            modifier = Modifier
                .fillMaxWidth()
                .background(RolfColors.WarningContainer, RoundedCornerShape(8.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )
        OutlinedTextField(
            value = state.fields.careerAspiration,
            onValueChange = { value -> viewModel.updateFields { it.copy(careerAspiration = value) } },
            label = { Text(stringResource(R.string.register_career_question)) },
            placeholder = { Text(stringResource(R.string.register_career_placeholder)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        SubjectChips(state, viewModel)
        OutlinedTextField(
            value = state.fields.hobby,
            onValueChange = { value -> viewModel.updateFields { it.copy(hobby = value) } },
            label = { Text(stringResource(R.string.register_hobbies)) },
            placeholder = { Text(stringResource(R.string.register_hobbies_placeholder)) },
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

/**
 * Favorite subject as a wrapping grid of choices, like the web form's button
 * grid. Choosing Other opens a free-text field; the stored value stays in
 * English (the wire value) while chip labels follow the UI language.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubjectChips(state: ChildEditUiState, viewModel: ChildEditViewModel) {
    val labels = mapOf(
        Subject.MATH to stringResource(R.string.subject_math),
        Subject.LANGUAGE to stringResource(R.string.subject_language),
        Subject.SCIENCE to stringResource(R.string.subject_science),
        Subject.SOCIAL_STUDIES to stringResource(R.string.subject_social_studies),
        Subject.GYM to stringResource(R.string.subject_gym),
        Subject.MUSIC to stringResource(R.string.subject_music),
        Subject.ART to stringResource(R.string.subject_art),
        Subject.HISTORY to stringResource(R.string.subject_history),
    )
    val presets = Subject.entries.filter { it != Subject.OTHER }
    val current = state.fields.favoriteSubject
    val isOther = current.isNotEmpty() && presets.none { it.wire == current }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.register_favorite_subject),
            style = MaterialTheme.typography.labelLarge,
            color = RolfColors.Navy,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            presets.forEach { subject ->
                FilterChip(
                    selected = current == subject.wire,
                    onClick = { viewModel.updateFields { it.copy(favoriteSubject = subject.wire) } },
                    label = { Text(labels.getValue(subject)) },
                )
            }
            FilterChip(
                selected = isOther,
                // The single space marks "Other chosen, text pending" like the web.
                onClick = { viewModel.updateFields { it.copy(favoriteSubject = " ") } },
                label = { Text(stringResource(R.string.subject_other)) },
            )
        }
        if (isOther) {
            OutlinedTextField(
                value = current.trim(),
                onValueChange = { value ->
                    viewModel.updateFields { it.copy(favoriteSubject = value.ifBlank { " " }) }
                },
                placeholder = { Text(stringResource(R.string.register_custom_subject_placeholder)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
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
private fun MediaSection(
    state: ChildEditUiState,
    viewModel: ChildEditViewModel,
    snackbarHostState: SnackbarHostState,
) {
    val context = LocalContext.current
    val withCameraPermission = rememberCameraGate(snackbarHostState)

    fun captureFile(prefix: String, extension: String): Pair<File, Uri> =
        newCaptureFile(context, prefix, extension)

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
    val photoPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        uri?.let { copyUriToCacheFile(context, it, "gallery-photo", "jpg") }
            ?.let { viewModel.attachCapture(PendingMediaType.PHOTO, it) }
    }
    val videoPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        uri?.let { copyUriToCacheFile(context, it, "gallery-video", "mp4") }
            ?.let { viewModel.attachCapture(PendingMediaType.VIDEO, it) }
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
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = {
                    withCameraPermission {
                        val (file, uri) = captureFile("photo", "jpg")
                        pendingPhotoFile = file
                        photoLauncher.launch(uri)
                    }
                },
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = if (state.capturedPhoto == null) {
                        stringResource(R.string.media_take_photo)
                    } else {
                        stringResource(R.string.media_retake_photo)
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            OutlinedButton(
                onClick = {
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                    )
                },
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = stringResource(R.string.media_upload_photo),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (state.capturedPhoto != null) {
            CapturedFileRow(
                removeLabel = stringResource(R.string.media_remove_photo),
                onRemove = { viewModel.removeCapture(PendingMediaType.PHOTO) },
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
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = {
                    withCameraPermission {
                        val (file, uri) = captureFile("video", "mp4")
                        pendingVideoFile = file
                        videoLauncher.launch(uri)
                    }
                },
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = stringResource(R.string.media_record_video),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            OutlinedButton(
                onClick = {
                    videoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly),
                    )
                },
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = stringResource(R.string.media_upload_video),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (state.capturedVideo != null) {
            CapturedFileRow(
                removeLabel = stringResource(R.string.media_remove_video),
                onRemove = { viewModel.removeCapture(PendingMediaType.VIDEO) },
            )
        }
    }
}

@Composable
private fun CapturedFileRow(
    removeLabel: String,
    onRemove: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.register_review_file_captured),
            style = MaterialTheme.typography.bodySmall,
            color = RolfColors.Success,
            modifier = Modifier.weight(1f),
        )
        IconButton(
            onClick = onRemove,
            modifier = Modifier
                .size(44.dp)
                .border(1.dp, RolfColors.Danger.copy(alpha = 0.45f), CircleShape),
        ) {
            Icon(
                imageVector = Icons.Filled.Delete,
                contentDescription = removeLabel,
                tint = RolfColors.Danger,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/**
 * Extra photos/videos for the child's media library (edit mode only, like the
 * web edit form's library portfolio). Captures queue offline and upload with
 * usage_type "library" once the record syncs.
 */
@Composable
private fun LibrarySection(
    state: ChildEditUiState,
    viewModel: ChildEditViewModel,
    snackbarHostState: SnackbarHostState,
) {
    val context = LocalContext.current
    val withCameraPermission = rememberCameraGate(snackbarHostState)

    fun captureFile(prefix: String, extension: String): Pair<File, Uri> =
        newCaptureFile(context, prefix, extension)

    var pendingPhotoFile by remember { mutableStateOf<File?>(null) }
    var pendingVideoFile by remember { mutableStateOf<File?>(null) }

    val photoLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { success ->
        val file = pendingPhotoFile
        if (success && file != null && file.exists()) {
            viewModel.attachLibraryCapture(PendingMediaType.PHOTO, file)
        } else {
            file?.delete()
        }
    }
    val videoLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CaptureVideo(),
    ) { success ->
        val file = pendingVideoFile
        if (success && file != null && file.exists()) {
            viewModel.attachLibraryCapture(PendingMediaType.VIDEO, file)
        } else {
            file?.delete()
        }
    }
    val photoPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        uri?.let { copyUriToCacheFile(context, it, "library-gallery-photo", "jpg") }
            ?.let { viewModel.attachLibraryCapture(PendingMediaType.PHOTO, it) }
    }
    val videoPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        uri?.let { copyUriToCacheFile(context, it, "library-gallery-video", "mp4") }
            ?.let { viewModel.attachLibraryCapture(PendingMediaType.VIDEO, it) }
    }

    SectionCard(title = stringResource(R.string.edit_media_library)) {
        Text(
            text = stringResource(R.string.edit_media_library_help),
            style = MaterialTheme.typography.bodySmall,
            color = RolfColors.TextMuted,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                withCameraPermission {
                    val (file, uri) = captureFile("library-photo", "jpg")
                    pendingPhotoFile = file
                    photoLauncher.launch(uri)
                }
            }) {
                Text(stringResource(R.string.media_take_photo))
            }
            OutlinedButton(onClick = {
                withCameraPermission {
                    val (file, uri) = captureFile("library-video", "mp4")
                    pendingVideoFile = file
                    videoLauncher.launch(uri)
                }
            }) {
                Text(stringResource(R.string.media_record_video))
            }
            OutlinedButton(onClick = {
                photoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                )
            }) {
                Text(stringResource(R.string.media_upload_photo))
            }
            OutlinedButton(onClick = {
                videoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly),
                )
            }) {
                Text(stringResource(R.string.media_upload_video))
            }
        }
        state.capturedLibrary.forEach { capture ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "${capture.type.wire} · ${capture.sizeBytes / 1024} KB",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedButton(onClick = { viewModel.removeLibraryCapture(capture) }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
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
            label = stringResource(R.string.register_review_calculated_age),
            value = yearsSince(state.birthDateText)?.toString() ?: none,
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
            label = stringResource(R.string.register_review_rolf_id),
            value = state.rolfId ?: stringResource(R.string.register_id_assigned_on_sync),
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
