package org.rolf.field.feature.child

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
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.rolf.field.R
import org.rolf.field.core.designsystem.FieldRow
import org.rolf.field.core.designsystem.RolfColors
import org.rolf.field.core.designsystem.SectionCard
import org.rolf.field.core.designsystem.StatusBadge
import org.rolf.field.core.model.ChildStatus
import org.rolf.field.feature.nav.appContainer

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChildProfileScreen(
    localId: String,
    onBack: () -> Unit,
    onEdit: () -> Unit,
) {
    val container = appContainer()
    val childFlow = remember(localId) { container.childRepository.observeChild(localId) }
    val child by childFlow.collectAsState(initial = null)
    val current = child ?: return

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        current.displayName.ifBlank { stringResource(R.string.child_unnamed) },
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.child_back_registry),
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onEdit) {
                        Icon(
                            Icons.Filled.Edit,
                            contentDescription = stringResource(R.string.child_edit_profile),
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = RolfColors.Navy,
                    titleContentColor = RolfColors.Ice,
                    navigationIconContentColor = RolfColors.Ice,
                    actionIconContentColor = RolfColors.Ice,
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
            SectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = current.rolfId
                                ?: stringResource(R.string.child_rolf_id_unknown),
                            style = MaterialTheme.typography.titleMedium,
                            color = RolfColors.Navy,
                        )
                        current.ageYears()?.let {
                            Text(
                                text = "$it ${stringResource(R.string.child_years_old)}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = RolfColors.TextMuted,
                            )
                        }
                    }
                    StatusBadge(
                        active = current.fields.status == ChildStatus.ACTIVE.wire,
                        activeLabel = stringResource(R.string.child_status_active),
                        inactiveLabel = stringResource(R.string.child_status_inactive),
                    )
                }
            }

            SectionCard(title = stringResource(R.string.edit_basic_info)) {
                val notRecorded = stringResource(R.string.child_not_recorded)
                FieldRow(
                    label = stringResource(R.string.child_date_of_birth),
                    value = current.fields.birthYear?.let { y ->
                        "%04d-%02d-%02d".format(
                            y,
                            current.fields.birthMonth ?: 1,
                            current.fields.birthDay ?: 1,
                        )
                    } ?: notRecorded,
                )
                FieldRow(
                    label = stringResource(R.string.child_date_joined),
                    value = current.fields.dateJoined ?: notRecorded,
                )
                FieldRow(
                    label = stringResource(R.string.child_country),
                    value = current.fields.country.ifBlank { notRecorded },
                )
            }

            SectionCard(title = stringResource(R.string.edit_about_them)) {
                val notRecorded = stringResource(R.string.child_not_recorded)
                FieldRow(
                    label = stringResource(R.string.child_career_aspiration),
                    value = current.fields.careerAspiration.ifBlank { notRecorded },
                )
                FieldRow(
                    label = stringResource(R.string.child_favorite_subject),
                    value = current.fields.favoriteSubject.ifBlank { notRecorded },
                )
                FieldRow(
                    label = stringResource(R.string.child_hobbies),
                    value = current.fields.hobby.ifBlank { notRecorded },
                )
            }

            if (current.fields.bio.isNotBlank()) {
                SectionCard(title = stringResource(R.string.child_bio)) {
                    Text(
                        text = current.fields.bio,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            SectionCard(title = stringResource(R.string.child_internal_notes)) {
                Text(
                    text = current.fields.notes.ifBlank {
                        stringResource(R.string.child_no_internal_notes)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (current.fields.notes.isBlank()) {
                        RolfColors.TextMuted
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
            }
        }
    }
}
