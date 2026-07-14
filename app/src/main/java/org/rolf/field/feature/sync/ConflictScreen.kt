package org.rolf.field.feature.sync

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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.rolf.field.R
import org.rolf.field.core.data.ConflictReview
import org.rolf.field.core.designsystem.RolfColors
import org.rolf.field.core.designsystem.SectionCard
import org.rolf.field.feature.nav.appContainer

/**
 * Field-by-field conflict resolution. Every differing field must be decided
 * (phone vs server) before the merged record is resubmitted against the
 * server's current sync_version — never automatic last-write-wins.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConflictScreen(
    opId: String,
    onDone: () -> Unit,
) {
    val container = appContainer()
    val scope = rememberCoroutineScope()

    var review by remember { mutableStateOf<ConflictReview?>(null) }
    val choices = remember { mutableStateMapOf<String, Boolean>() } // key -> useLocal
    var showIncomplete by remember { mutableStateOf(false) }

    LaunchedEffect(opId) {
        review = container.conflictRepository.review(opId)
    }

    val current = review ?: return

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.conflict_title)) },
                navigationIcon = {
                    IconButton(onClick = onDone) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.common_cancel),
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
                text = stringResource(R.string.conflict_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = RolfColors.TextMuted,
            )

            current.fields.forEach { field ->
                SectionCard(title = field.key) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "${stringResource(R.string.conflict_local_version)}: " +
                                field.localValue.ifBlank { "—" },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = "${stringResource(R.string.conflict_server_version)}: " +
                                field.serverValue.ifBlank { "—" },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = choices[field.key] == true,
                                onClick = { choices[field.key] = true },
                                label = { Text(stringResource(R.string.conflict_use_local)) },
                            )
                            FilterChip(
                                selected = choices[field.key] == false,
                                onClick = { choices[field.key] = false },
                                label = { Text(stringResource(R.string.conflict_use_server)) },
                            )
                        }
                    }
                }
            }

            if (showIncomplete) {
                Text(
                    text = stringResource(R.string.conflict_unresolved_fields),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Button(
                onClick = {
                    val undecided = current.fields.any { it.key !in choices }
                    if (undecided) {
                        showIncomplete = true
                        return@Button
                    }
                    scope.launch {
                        container.conflictRepository.resolve(
                            opId = opId,
                            useLocal = choices.filterValues { it }.keys,
                        )
                        onDone()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.conflict_resolve_submit))
            }
        }
    }
}
