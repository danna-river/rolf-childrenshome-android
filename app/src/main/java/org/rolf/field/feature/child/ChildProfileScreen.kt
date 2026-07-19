package org.rolf.field.feature.child

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import org.rolf.field.R
import org.rolf.field.core.designsystem.AdultBadge
import org.rolf.field.core.designsystem.FieldRow
import org.rolf.field.core.designsystem.RolfBadge
import org.rolf.field.core.designsystem.RolfColors
import org.rolf.field.core.designsystem.SectionCard
import org.rolf.field.core.designsystem.StatusBadge
import org.rolf.field.core.model.Child
import org.rolf.field.core.model.ChildStatus
import org.rolf.field.core.model.ChildSyncState
import org.rolf.field.core.model.isAdult

import org.rolf.field.feature.nav.appContainer

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChildProfileScreen(
    localId: String,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onOpenSyncCenter: () -> Unit,
) {
    val container = appContainer()
    val viewModel: ChildProfileViewModel = viewModel(
        key = "profile-$localId",
        factory = ChildProfileViewModel.factory(container, localId),
    )
    val state by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val current = state.child ?: return

    val libraryErrorText = stringResource(R.string.library_error)
    LaunchedEffect(state.libraryError) {
        if (state.libraryError) {
            snackbarHostState.showSnackbar(libraryErrorText)
            viewModel.dismissLibraryError()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.child_back_registry)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.child_back_registry),
                        )
                    }
                },
                actions = {
                    // The web hides management actions for staff outside the
                    // child's country; unauthorized edits also fail to queue.
                    if (state.canManage) {
                        Button(
                            onClick = onEdit,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = RolfColors.Teal,
                                contentColor = Color.White,
                            ),
                            modifier = Modifier.padding(end = 12.dp),
                        ) {
                            Text(stringResource(R.string.child_edit_profile))
                        }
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
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ProfileHeader(current)
            SyncStateNotice(current, state.queuedMediaCount)
            if (!state.canManage) {
                Text(
                    text = stringResource(R.string.child_view_only),
                    style = MaterialTheme.typography.bodySmall,
                    color = RolfColors.TextMuted,
                )
            }
            ProfileStats(current)
            IntakeSection(state, viewModel, snackbarHostState, onOpenSyncCenter)
            ProfileDetails(current)
            InternalNotesCard(current)
            LibrarySection(state, viewModel)
        }
    }
}

/** Centered avatar + name + ROLF ID + status pill, like the web profile top. */
@Composable
private fun ProfileHeader(child: Child) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(96.dp)
                .background(RolfColors.Teal, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = child.fields.firstName.take(1).uppercase().ifBlank { "?" } +
                    child.fields.lastName.take(1).uppercase(),
                style = MaterialTheme.typography.headlineMedium,
                color = Color.White,
                fontWeight = FontWeight.Bold,
            )
        }
        Text(
            text = child.displayName.ifBlank { stringResource(R.string.child_unnamed) },
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = RolfColors.Navy,
        )
        Text(
            text = child.rolfId ?: stringResource(R.string.child_rolf_id_unknown),
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = FontFamily.Monospace,
            color = if (child.rolfId != null) RolfColors.Teal else RolfColors.TextMuted,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (child.isAdult()) {
                AdultBadge()
            }
            StatusBadge(
                active = child.fields.status == ChildStatus.ACTIVE.wire,
                activeLabel = stringResource(R.string.child_status_active),
                inactiveLabel = stringResource(R.string.child_status_inactive),
            )
        }
    }
}

@Composable
private fun SyncStateNotice(child: Child, queuedMedia: Int) {
    when (child.syncState) {
        ChildSyncState.PENDING_CREATE, ChildSyncState.PENDING_SYNC, ChildSyncState.DRAFT ->
            RolfBadge(
                text = stringResource(R.string.registry_pending_sync_badge),
                container = RolfColors.Sky,
                content = RolfColors.Navy,
                modifier = Modifier,
            )

        ChildSyncState.CONFLICT -> RolfBadge(
            text = stringResource(R.string.sync_conflicts),
            container = RolfColors.DangerContainer,
            content = RolfColors.Danger,
        )

        ChildSyncState.SYNCED -> Unit
    }
    if (queuedMedia > 0) {
        Text(
            text = stringResource(R.string.child_media_queued, queuedMedia),
            style = MaterialTheme.typography.bodySmall,
            color = RolfColors.TextMuted,
        )
    }
}

/** Age / Country / Joined tiles matching the web profile's 3-column grid. */
@Composable
private fun ProfileStats(child: Child) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ProfileStatTile(
            value = child.ageYears()?.toString() ?: "—",
            label = stringResource(R.string.child_years_old),
            modifier = Modifier.weight(1f),
        )
        ProfileStatTile(
            value = child.fields.country.ifBlank { "—" },
            label = stringResource(R.string.child_country),
            modifier = Modifier.weight(1f),
        )
        ProfileStatTile(
            value = child.fields.dateJoined?.take(4) ?: "—",
            label = stringResource(R.string.child_joined),
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ProfileStatTile(value: String, label: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(Color.White, RoundedCornerShape(8.dp))
            .border(1.dp, RolfColors.Stone, RoundedCornerShape(8.dp))
            .padding(vertical = 14.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = RolfColors.Navy,
            maxLines = 1,
        )
        Text(
            text = label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = RolfColors.Navy.copy(alpha = 0.45f),
        )
    }
}

@Composable
private fun ProfileDetails(child: Child) {
    val notRecorded = stringResource(R.string.child_not_recorded)
    SectionCard {
        FieldRow(
            label = stringResource(R.string.child_date_of_birth),
            value = child.fields.birthYear?.let { y ->
                "%04d-%02d-%02d".format(y, child.fields.birthMonth ?: 1, child.fields.birthDay ?: 1)
            } ?: notRecorded,
        )
        FieldRow(
            label = stringResource(R.string.child_date_joined),
            value = child.fields.dateJoined ?: notRecorded,
        )
        FieldRow(
            label = stringResource(R.string.child_career_aspiration),
            value = child.fields.careerAspiration.ifBlank { notRecorded },
        )
        FieldRow(
            label = stringResource(R.string.child_favorite_subject),
            value = child.fields.favoriteSubject.ifBlank { notRecorded },
        )
        FieldRow(
            label = stringResource(R.string.child_hobbies),
            value = child.fields.hobby.ifBlank { notRecorded },
        )
        FieldRow(
            label = stringResource(R.string.child_bio),
            value = child.fields.bio.ifBlank { notRecorded },
        )
    }
}

/** Amber internal-notes card matching the web profile's staff-only block. */
@Composable
private fun InternalNotesCard(child: Child) {
    val shape = RoundedCornerShape(8.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(RolfColors.WarningContainer, shape)
            .border(1.dp, RolfColors.Warning.copy(alpha = 0.35f), shape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = stringResource(R.string.child_internal_notes).uppercase(),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = RolfColors.Warning,
        )
        Text(
            text = child.fields.notes.ifBlank {
                stringResource(R.string.child_no_internal_notes)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = if (child.fields.notes.isBlank()) {
                RolfColors.Warning.copy(alpha = 0.6f)
            } else {
                RolfColors.TextPrimary
            },
        )
    }
}
