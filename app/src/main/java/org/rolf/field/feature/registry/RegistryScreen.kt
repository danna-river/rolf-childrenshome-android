package org.rolf.field.feature.registry

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import java.text.DateFormat
import java.util.Date
import org.rolf.field.R
import org.rolf.field.core.designsystem.EmptyState
import org.rolf.field.core.designsystem.RolfBadge
import org.rolf.field.core.designsystem.RolfColors
import org.rolf.field.core.designsystem.StatTile
import org.rolf.field.core.designsystem.StatusBadge
import org.rolf.field.core.model.Child
import org.rolf.field.core.model.ChildStatus
import org.rolf.field.core.model.ChildSyncState
import org.rolf.field.feature.nav.appContainer

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RegistryScreen(
    onOpenChild: (String) -> Unit,
    onRegisterChild: () -> Unit,
    onOpenSyncCenter: () -> Unit,
) {
    val container = appContainer()
    val viewModel: RegistryViewModel = viewModel(
        factory = RegistryViewModel.factory(container),
    )
    val state by viewModel.uiState.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.registry_title),
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Text(
                            text = stringResource(R.string.brand_eyebrow),
                            style = MaterialTheme.typography.labelMedium,
                            color = RolfColors.Sky,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = RolfColors.Navy,
                    titleContentColor = RolfColors.Ice,
                    actionIconContentColor = RolfColors.Ice,
                ),
                actions = {
                    IconButton(onClick = onOpenSyncCenter) {
                        Icon(
                            imageVector = Icons.Filled.Sync,
                            contentDescription = stringResource(R.string.sync_title),
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onRegisterChild,
                containerColor = RolfColors.Teal,
                contentColor = RolfColors.Navy,
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.registry_register_child)) },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatTile(
                            label = stringResource(R.string.registry_total_children),
                            value = state.totalCount.toString(),
                            modifier = Modifier.weight(1f),
                        )
                        StatTile(
                            label = stringResource(R.string.registry_active),
                            value = state.activeCount.toString(),
                            modifier = Modifier.weight(1f),
                        )
                        StatTile(
                            label = stringResource(R.string.registry_countries),
                            value = state.countryCount.toString(),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                item {
                    Text(
                        text = if (state.lastSync > 0) {
                            stringResource(
                                R.string.registry_cache_fresh,
                                DateFormat.getDateTimeInstance().format(Date(state.lastSync)),
                            )
                        } else {
                            stringResource(R.string.registry_cache_never)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = RolfColors.TextMuted,
                    )
                }
                item {
                    OutlinedTextField(
                        value = state.query,
                        onValueChange = viewModel::onQueryChange,
                        placeholder = { Text(stringResource(R.string.registry_search_placeholder)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (state.children.isEmpty()) {
                    item {
                        EmptyState(
                            title = stringResource(R.string.registry_no_children),
                            help = stringResource(R.string.registry_no_children_help),
                        )
                    }
                } else {
                    items(state.children, key = { it.localId }) { child ->
                        ChildCard(child = child, onClick = { onOpenChild(child.localId) })
                    }
                }
            }
        }
    }
}

@Composable
private fun ChildCard(child: Child, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(child)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = child.displayName.ifBlank { stringResource(R.string.child_unnamed) },
                    style = MaterialTheme.typography.titleMedium,
                    color = RolfColors.Navy,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = buildString {
                        append(child.rolfId ?: stringResource(R.string.child_rolf_id_unknown))
                        append(" · ")
                        append(child.fields.country)
                        child.ageYears()?.let {
                            append(" · ")
                            append(stringResource(R.string.child_age_years_short, it))
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = RolfColors.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                SyncStateBadgeRow(child)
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
private fun SyncStateBadgeRow(child: Child) {
    when (child.syncState) {
        ChildSyncState.DRAFT -> RolfBadge(
            text = stringResource(R.string.registry_draft_badge),
            container = RolfColors.WarningContainer,
            content = RolfColors.Warning,
        )

        ChildSyncState.PENDING_SYNC, ChildSyncState.PENDING_CREATE -> RolfBadge(
            text = stringResource(R.string.registry_pending_sync_badge),
            container = RolfColors.Sky,
            content = RolfColors.Navy,
        )

        ChildSyncState.CONFLICT -> RolfBadge(
            text = stringResource(R.string.sync_conflicts),
            container = RolfColors.DangerContainer,
            content = RolfColors.Danger,
        )

        ChildSyncState.SYNCED -> Unit
    }
}

@Composable
private fun Avatar(child: Child) {
    // Thumbnails come from the encrypted-scoped thumbnail cache when synced;
    // until wired, initials on the brand sky circle stand in.
    Box(
        modifier = Modifier
            .size(44.dp)
            .background(RolfColors.Sky, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = child.displayName
                .split(' ')
                .filter { it.isNotBlank() }
                .take(2)
                .map { it.first().uppercaseChar() }
                .joinToString(""),
            style = MaterialTheme.typography.titleSmall,
            color = RolfColors.Navy,
        )
    }
}
