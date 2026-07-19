package org.rolf.field.feature.child

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import org.rolf.field.R
import org.rolf.field.core.designsystem.RolfBadge
import org.rolf.field.core.designsystem.RolfColors
import org.rolf.field.core.designsystem.SectionCard
import org.rolf.field.core.model.ChildMediaItem

/**
 * The child's synced media library, the Android counterpart of the web
 * LibraryViewer: photo and video groups, the current profile photo/video
 * marked, and (for staff who may manage the child) set-as-profile and delete
 * actions that queue for the next sync. File bytes stay server-side — tiles
 * show type, name, and date until thumbnail sync exists on the mobile API.
 */
@Composable
fun LibrarySection(state: ChildProfileUiState, viewModel: ChildProfileViewModel) {
    if (state.library.isEmpty()) return
    var activeItem by remember { mutableStateOf<ChildMediaItem?>(null) }
    var confirmingDelete by remember { mutableStateOf(false) }

    val photos = state.library.filter { it.isPhoto }.sortedByDescending { it.createdAtMillis }
    val videos = state.library.filterNot { it.isPhoto }.sortedByDescending { it.createdAtMillis }

    SectionCard(title = stringResource(R.string.library_title, state.library.size)) {
        if (photos.isNotEmpty()) {
            MediaGroup(stringResource(R.string.library_photos), photos) { activeItem = it }
        }
        if (videos.isNotEmpty()) {
            MediaGroup(stringResource(R.string.library_videos), videos) { activeItem = it }
        }
        Text(
            text = stringResource(R.string.library_queued_note),
            style = MaterialTheme.typography.bodySmall,
            color = RolfColors.TextMuted,
        )
    }

    val item = activeItem
    if (item != null && !confirmingDelete) {
        MediaDetailDialog(
            item = item,
            canManage = state.canManage,
            onSetProfile = {
                viewModel.setAsProfile(item.id)
                activeItem = null
            },
            onDelete = { confirmingDelete = true },
            onDismiss = { activeItem = null },
        )
    }

    if (item != null && confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text(stringResource(R.string.library_delete_confirm_title)) },
            text = { Text(stringResource(R.string.library_delete_confirm_body)) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteMedia(item.id)
                    confirmingDelete = false
                    activeItem = null
                }) {
                    Text(stringResource(R.string.library_delete), color = RolfColors.Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}

@Composable
private fun MediaGroup(
    title: String,
    items: List<ChildMediaItem>,
    onOpen: (ChildMediaItem) -> Unit,
) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = RolfColors.Navy,
    )
    items.chunked(3).forEach { rowItems ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            rowItems.forEach { item ->
                MediaTile(item, Modifier.weight(1f)) { onOpen(item) }
            }
            repeat(3 - rowItems.size) {
                Box(modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun MediaTile(item: ChildMediaItem, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = modifier
            .border(1.dp, RolfColors.Stone, shape)
            .background(if (item.isPhoto) RolfColors.Sky else RolfColors.Navy, shape)
            .clickable(onClick = onClick)
            .padding(10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(
                imageVector = if (item.isPhoto) Icons.Filled.Face else Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = if (item.isPhoto) RolfColors.Navy else Color.White,
                modifier = Modifier.size(28.dp),
            )
            Text(
                text = item.filename,
                style = MaterialTheme.typography.labelSmall,
                color = if (item.isPhoto) RolfColors.Navy else RolfColors.Ice,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = DateFormat.getDateInstance(DateFormat.SHORT)
                    .format(Date(item.createdAtMillis)),
                style = MaterialTheme.typography.labelSmall,
                color = (if (item.isPhoto) RolfColors.Navy else RolfColors.Ice).copy(alpha = 0.7f),
            )
        }
        if (item.isCurrentProfile) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .background(RolfColors.Teal, CircleShape)
                    .padding(3.dp),
            ) {
                Icon(
                    Icons.Filled.AccountCircle,
                    contentDescription = stringResource(R.string.library_profile_badge),
                    tint = Color.White,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

@Composable
private fun MediaDetailDialog(
    item: ChildMediaItem,
    canManage: Boolean,
    onSetProfile: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = item.filename,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = DateFormat.getDateInstance(DateFormat.MEDIUM)
                        .format(Date(item.createdAtMillis)),
                    style = MaterialTheme.typography.bodySmall,
                    color = RolfColors.TextMuted,
                )
                if (item.isCurrentProfile) {
                    RolfBadge(
                        text = stringResource(
                            if (item.isPhoto) {
                                R.string.library_current_profile_picture
                            } else {
                                R.string.library_current_profile_video
                            },
                        ),
                        container = RolfColors.SuccessContainer,
                        content = RolfColors.Success,
                    )
                }
                if (canManage) {
                    if (!item.isCurrentProfile) {
                        OutlinedButton(
                            onClick = onSetProfile,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                stringResource(
                                    if (item.isPhoto) {
                                        R.string.library_set_profile_picture
                                    } else {
                                        R.string.library_set_profile_video
                                    },
                                ),
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = onDelete,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.library_delete), color = RolfColors.Danger)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
        },
    )
}
