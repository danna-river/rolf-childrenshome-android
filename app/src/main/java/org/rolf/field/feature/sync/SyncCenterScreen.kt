package org.rolf.field.feature.sync

import androidx.appcompat.app.AppCompatDelegate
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import org.rolf.field.R
import org.rolf.field.core.designsystem.RolfColors
import org.rolf.field.core.designsystem.SectionCard
import org.rolf.field.core.designsystem.StatTile
import org.rolf.field.core.model.MediaLimits
import org.rolf.field.core.model.MediaOpType
import org.rolf.field.core.model.OutboxState
import org.rolf.field.core.model.PendingMediaState
import org.rolf.field.core.model.PendingMediaUsage
import org.rolf.field.core.model.SyncOperationType
import org.rolf.field.feature.nav.appContainer

private fun formatBytes(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f MB", mb)
}

private fun currentLanguageCode(): String {
    val appLocale = AppCompatDelegate.getApplicationLocales()[0]?.language
    return if (appLocale == "fr") "fr" else "en"
}

@Composable
private fun LanguageOptionButton(
    languageCode: String,
    selectedLanguage: String,
    label: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (selectedLanguage == languageCode) {
        Button(onClick = { onSelect(languageCode) }, modifier = modifier) {
            Text(label)
        }
    } else {
        OutlinedButton(onClick = { onSelect(languageCode) }, modifier = modifier) {
            Text(label)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncCenterScreen(
    onBack: () -> Unit,
    onOpenConflict: (String) -> Unit,
    onSignInRequired: () -> Unit,
) {
    val container = appContainer()
    val viewModel: SyncCenterViewModel = viewModel(
        factory = SyncCenterViewModel.factory(container),
    )
    val state by viewModel.uiState.collectAsState()
    val configuration = LocalConfiguration.current
    var selectedLanguage by remember(configuration) { mutableStateOf(currentLanguageCode()) }

    fun switchLanguage(languageCode: String) {
        selectedLanguage = languageCode
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(languageCode))
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.sync_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.child_back_registry),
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
            Text(
                text = if (state.lastSync > 0) {
                    stringResource(
                        R.string.sync_last_success,
                        DateFormat.getDateTimeInstance().format(Date(state.lastSync)),
                    )
                } else {
                    stringResource(R.string.sync_never)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = RolfColors.TextMuted,
            )

            SectionCard(title = stringResource(R.string.sync_how_it_works_title)) {
                Text(
                    text = stringResource(R.string.sync_how_it_works_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = RolfColors.TextMuted,
                )
            }

            SectionCard(title = stringResource(R.string.language_title)) {
                Text(
                    text = stringResource(R.string.language_description),
                    style = MaterialTheme.typography.bodySmall,
                    color = RolfColors.TextMuted,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LanguageOptionButton(
                        languageCode = "en",
                        selectedLanguage = selectedLanguage,
                        label = stringResource(R.string.language_english),
                        onSelect = ::switchLanguage,
                        modifier = Modifier.weight(1f),
                    )
                    LanguageOptionButton(
                        languageCode = "fr",
                        selectedLanguage = selectedLanguage,
                        label = stringResource(R.string.language_french),
                        onSelect = ::switchLanguage,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Button(
                onClick = { viewModel.syncNow() },
                enabled = !state.syncing,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(if (state.syncing) R.string.sync_running else R.string.sync_now))
            }
            Text(
                text = stringResource(R.string.sync_wifi_only_note),
                style = MaterialTheme.typography.bodySmall,
                color = RolfColors.TextMuted,
            )
            state.syncError?.let { error ->
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                if (error.contains("No Supabase session", ignoreCase = true)) {
                    OutlinedButton(
                        onClick = onSignInRequired,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.sync_sign_in_online))
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile(
                    label = stringResource(R.string.sync_queued_operations),
                    value = state.pendingOps.size.toString(),
                    modifier = Modifier.weight(1f),
                )
                StatTile(
                    label = stringResource(R.string.sync_queued_media),
                    value = state.media.size.toString(),
                    modifier = Modifier.weight(1f),
                )
                StatTile(
                    label = stringResource(R.string.sync_conflicts),
                    value = state.conflicts.size.toString(),
                    modifier = Modifier.weight(1f),
                )
            }

            SectionCard(title = stringResource(R.string.sync_storage_use)) {
                LinearProgressIndicator(
                    progress = {
                        (state.queuedBytes.toFloat() / MediaLimits.MAX_QUEUED_BYTES).coerceIn(0f, 1f)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    color = RolfColors.Teal,
                    trackColor = RolfColors.Stone,
                )
                Text(
                    text = stringResource(
                        R.string.sync_storage_detail,
                        formatBytes(state.queuedBytes),
                        formatBytes(MediaLimits.MAX_QUEUED_BYTES),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = RolfColors.TextMuted,
                )
            }

            if (state.pendingOps.isNotEmpty() || state.failedOps.isNotEmpty()) {
                SectionCard(title = stringResource(R.string.sync_queued_operations)) {
                    state.pendingOps.forEach { op ->
                        Text(
                            text = stringResource(
                                if (op.opType == SyncOperationType.CREATE_CHILD.wire) {
                                    R.string.sync_op_create
                                } else {
                                    R.string.sync_op_update
                                },
                                op.childName,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    state.failedOps.forEach { op ->
                        Column {
                            Text(
                                text = stringResource(
                                    if (op.opType == SyncOperationType.CREATE_CHILD.wire) {
                                        R.string.sync_op_create
                                    } else {
                                        R.string.sync_op_update
                                    },
                                    op.childName,
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                            op.lastError?.let {
                                Text(
                                    text = it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                            OutlinedButton(onClick = { viewModel.retry(op.opId) }) {
                                Text(stringResource(R.string.sync_retry))
                            }
                        }
                    }
                }
            }

            if (state.media.isNotEmpty()) {
                SectionCard(title = stringResource(R.string.sync_queued_media)) {
                    state.media.forEach { item ->
                        val failed = item.state == PendingMediaState.FAILED.name
                        val usageLabel = when (PendingMediaUsage.fromWire(item.usageType)) {
                            PendingMediaUsage.PROFILE_PICTURE -> stringResource(R.string.register_profile_photo)
                            PendingMediaUsage.PROFILE_VIDEO -> stringResource(R.string.register_short_video)
                            PendingMediaUsage.LIBRARY -> stringResource(R.string.edit_media_library)
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "$usageLabel · ${item.type}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (failed) MaterialTheme.colorScheme.error else RolfColors.Navy,
                            )
                            LinearProgressIndicator(
                                progress = {
                                    if (item.sizeBytes == 0L) 0f
                                    else (item.uploadedBytes.toFloat() / item.sizeBytes).coerceIn(0f, 1f)
                                },
                                modifier = Modifier.fillMaxWidth(),
                                color = if (failed) RolfColors.Danger else RolfColors.Teal,
                                trackColor = RolfColors.Stone,
                            )
                            Text(
                                text = stringResource(
                                    R.string.sync_media_progress,
                                    formatBytes(item.uploadedBytes),
                                    formatBytes(item.sizeBytes),
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = RolfColors.TextMuted,
                            )
                            if (failed) {
                                item.lastError?.let { error ->
                                    Text(
                                        text = error,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = { viewModel.retryMedia(item.id) }) {
                                        Text(stringResource(R.string.sync_retry))
                                    }
                                    OutlinedButton(onClick = { viewModel.discardMedia(item.id) }) {
                                        Text(stringResource(R.string.sync_discard_media))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (state.mediaOps.isNotEmpty()) {
                SectionCard(title = stringResource(R.string.sync_library_changes)) {
                    state.mediaOps.forEach { op ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = stringResource(
                                    if (op.opType == MediaOpType.ASSIGN_PROFILE.wire) {
                                        R.string.sync_media_op_assign
                                    } else {
                                        R.string.sync_media_op_delete
                                    },
                                    op.childName,
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (op.failed) MaterialTheme.colorScheme.error else RolfColors.Navy,
                            )
                            if (op.failed) {
                                op.lastError?.let { error ->
                                    Text(
                                        text = error,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = { viewModel.retryMediaOp(op.opId) }) {
                                        Text(stringResource(R.string.sync_retry))
                                    }
                                    OutlinedButton(onClick = { viewModel.discardMediaOp(op.opId) }) {
                                        Text(stringResource(R.string.sync_discard_media))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            SectionCard(title = stringResource(R.string.sync_conflicts)) {
                if (state.conflicts.isEmpty()) {
                    Text(
                        text = stringResource(R.string.conflict_none),
                        style = MaterialTheme.typography.bodySmall,
                        color = RolfColors.TextMuted,
                    )
                } else {
                    state.conflicts.forEach { conflict ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = conflict.childName,
                                style = MaterialTheme.typography.bodyMedium,
                                color = RolfColors.Danger,
                            )
                            OutlinedButton(onClick = { onOpenConflict(conflict.opId) }) {
                                Text(stringResource(R.string.conflict_title))
                            }
                        }
                    }
                }
            }

            if (state.pendingOps.isEmpty() && state.media.isEmpty() &&
                state.conflicts.isEmpty() && state.failedOps.isEmpty() &&
                state.mediaOps.isEmpty()
            ) {
                Text(
                    text = stringResource(R.string.sync_no_pending),
                    style = MaterialTheme.typography.bodyMedium,
                    color = RolfColors.Success,
                )
            }
        }
    }
}
