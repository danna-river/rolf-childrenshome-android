package org.rolf.field.core.data

import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.rolf.field.core.db.ChildMediaDao
import org.rolf.field.core.db.ChildMediaEntity
import org.rolf.field.core.db.MediaOpDao
import org.rolf.field.core.db.MediaOpEntity
import org.rolf.field.core.model.Child
import org.rolf.field.core.model.ChildMediaItem
import org.rolf.field.core.model.MediaOpType
import org.rolf.field.core.model.OutboxState
import org.rolf.field.core.model.PendingMediaType
import org.rolf.field.core.model.PendingMediaUsage
import org.rolf.field.core.model.StaffPermissions
import org.rolf.field.core.sync.api.ChildMediaDto

sealed interface LibraryActionResult {
    /** Applied locally and queued for the next sync. */
    data object Queued : LibraryActionResult

    /** The staff member may not manage this child's country. */
    data object Unauthorized : LibraryActionResult

    /** Media does not exist, belongs to another child, or has the wrong type. */
    data object Invalid : LibraryActionResult
}

/**
 * The synced child media library: bootstrap fills the index, staff actions
 * (set-as-profile, delete) apply optimistically to the local rows and queue a
 * media op that syncs after uploads. Permission and ownership checks mirror
 * the web's setProfileMediaAction / deleteLibraryItemAction.
 */
class MediaLibraryRepository(
    private val childMediaDao: ChildMediaDao,
    private val mediaOpDao: MediaOpDao,
    private val intakeRepository: IntakeRepository,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    fun observeLibrary(childServerId: String): Flow<List<ChildMediaItem>> =
        childMediaDao.observeForChild(childServerId).map { rows -> rows.map { it.toDomain() } }

    fun observeOps(): Flow<List<MediaOpEntity>> = mediaOpDao.observeAll()

    /** Promotes a library item to the child's profile photo/video. */
    suspend fun setAsProfile(
        permissions: StaffPermissions,
        child: Child,
        mediaId: String,
    ): LibraryActionResult {
        if (!permissions.canManageCountry(child.fields.country)) return LibraryActionResult.Unauthorized
        val childServerId = child.serverId ?: return LibraryActionResult.Invalid
        val item = childMediaDao.getById(mediaId) ?: return LibraryActionResult.Invalid
        if (item.childServerId != childServerId) return LibraryActionResult.Invalid
        if (item.mediaType != PendingMediaType.PHOTO.wire && item.mediaType != PendingMediaType.VIDEO.wire) {
            return LibraryActionResult.Invalid
        }

        promoteLocally(item)
        mediaOpDao.insert(
            MediaOpEntity(
                opId = UUID.randomUUID().toString(),
                opType = MediaOpType.ASSIGN_PROFILE.wire,
                mediaId = item.id,
                childServerId = childServerId,
                mediaType = item.mediaType,
                state = OutboxState.PENDING.name,
                createdAt = clock(),
            ),
        )
        return LibraryActionResult.Queued
    }

    /**
     * Deletes a media item: local intake answers referencing it clear (the
     * server also clears its profile slot and report answers when the queued
     * op applies).
     */
    suspend fun deleteMedia(
        permissions: StaffPermissions,
        child: Child,
        mediaId: String,
    ): LibraryActionResult {
        if (!permissions.canManageCountry(child.fields.country)) return LibraryActionResult.Unauthorized
        val childServerId = child.serverId ?: return LibraryActionResult.Invalid
        val item = childMediaDao.getById(mediaId) ?: return LibraryActionResult.Invalid
        if (item.childServerId != childServerId) return LibraryActionResult.Invalid

        intakeRepository.clearAnswersForMedia(item.id)
        childMediaDao.delete(item.id)
        mediaOpDao.insert(
            MediaOpEntity(
                opId = UUID.randomUUID().toString(),
                opType = MediaOpType.DELETE_MEDIA.wire,
                mediaId = item.id,
                childServerId = childServerId,
                mediaType = item.mediaType,
                state = OutboxState.PENDING.name,
                createdAt = clock(),
            ),
        )
        return LibraryActionResult.Queued
    }

    /** Files a freshly confirmed upload into the local index, like the server does. */
    suspend fun recordUploadedMedia(
        serverMediaId: String,
        childServerId: String,
        mediaType: PendingMediaType,
        usage: PendingMediaUsage,
        filename: String,
    ) {
        val entity = ChildMediaEntity(
            id = serverMediaId,
            childServerId = childServerId,
            mediaType = mediaType.wire,
            usageType = usage.wire,
            filename = filename,
            createdAtMillis = clock(),
        )
        if (usage != PendingMediaUsage.LIBRARY) {
            demoteCurrentProfile(childServerId, usage.wire, keepId = serverMediaId)
        }
        childMediaDao.upsert(entity)
    }

    /**
     * Snapshot replacement: server rows win, except items with a queued local
     * delete stay hidden and queued assignments keep their optimistic usage.
     */
    suspend fun applyServerMedia(media: List<ChildMediaDto>) {
        val pendingDeletes = mediaOpDao.pendingDeleteMediaIds().toSet()
        val rows = media
            .filter { it.id !in pendingDeletes }
            .map {
                ChildMediaEntity(
                    id = it.id,
                    childServerId = it.childId,
                    mediaType = it.mediaType,
                    usageType = it.usageType,
                    filename = it.filename,
                    createdAtMillis = it.createdAt,
                )
            }
        childMediaDao.upsertAll(rows)
        childMediaDao.deleteNotIn(rows.map { it.id }.ifEmpty { listOf("") })

        for (op in mediaOpDao.pendingInOrder()) {
            if (op.opType != MediaOpType.ASSIGN_PROFILE.wire) continue
            childMediaDao.getById(op.mediaId)?.let { promoteLocally(it) }
        }
    }

    private suspend fun promoteLocally(item: ChildMediaEntity) {
        val usage = profileUsageFor(item.mediaType)
        demoteCurrentProfile(item.childServerId, usage, keepId = item.id)
        childMediaDao.updateUsage(item.id, usage)
    }

    private suspend fun demoteCurrentProfile(childServerId: String, usage: String, keepId: String) {
        childMediaDao.forChild(childServerId)
            .filter { it.usageType == usage && it.id != keepId }
            .forEach { childMediaDao.updateUsage(it.id, PendingMediaUsage.LIBRARY.wire) }
    }

    private fun profileUsageFor(mediaType: String): String =
        if (mediaType == PendingMediaType.VIDEO.wire) {
            PendingMediaUsage.PROFILE_VIDEO.wire
        } else {
            PendingMediaUsage.PROFILE_PICTURE.wire
        }
}

private fun ChildMediaEntity.toDomain(): ChildMediaItem =
    ChildMediaItem(
        id = id,
        childServerId = childServerId,
        mediaType = mediaType,
        usageType = usageType,
        filename = filename,
        createdAtMillis = createdAtMillis,
    )
