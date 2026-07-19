package org.rolf.field.core.data

import kotlinx.serialization.json.Json
import org.rolf.field.core.db.ChildEntity
import org.rolf.field.core.model.Child
import org.rolf.field.core.model.ChildFields
import org.rolf.field.core.model.ChildSyncState

/** Single Json instance for all sync payloads: stable field order, lenient reads. */
val RolfJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

fun ChildEntity.toDomain(): Child =
    Child(
        localId = localId,
        serverId = serverId,
        rolfId = rolfId,
        fields = toFields(),
        profileComplete = profileComplete,
        photoThumbPath = photoThumbPath,
        syncVersion = syncVersion,
        syncState = ChildSyncState.valueOf(syncState),
        updatedAt = updatedAt,
    )

fun ChildEntity.toFields(): ChildFields =
    ChildFields(
        firstName = firstName,
        lastName = lastName,
        birthYear = birthYear,
        birthMonth = birthMonth,
        birthDay = birthDay,
        country = country,
        dateJoined = dateJoined,
        careerAspiration = careerAspiration,
        favoriteSubject = favoriteSubject,
        hobby = hobby,
        bio = bio,
        notes = notes,
        status = status,
    )

fun ChildEntity.withFields(fields: ChildFields): ChildEntity =
    copy(
        firstName = fields.firstName,
        lastName = fields.lastName,
        birthYear = fields.birthYear,
        birthMonth = fields.birthMonth,
        birthDay = fields.birthDay,
        country = fields.country,
        dateJoined = fields.dateJoined,
        careerAspiration = fields.careerAspiration,
        favoriteSubject = fields.favoriteSubject,
        hobby = fields.hobby,
        bio = fields.bio,
        notes = fields.notes,
        status = fields.status,
    )

fun childEntityOf(
    localId: String,
    fields: ChildFields,
    serverId: String? = null,
    rolfId: String? = null,
    profileComplete: Boolean = false,
    photoThumbPath: String? = null,
    syncVersion: Long = 0L,
    syncState: ChildSyncState = ChildSyncState.SYNCED,
    updatedAt: Long = System.currentTimeMillis(),
): ChildEntity =
    ChildEntity(
        localId = localId,
        serverId = serverId,
        rolfId = rolfId,
        firstName = fields.firstName,
        lastName = fields.lastName,
        birthYear = fields.birthYear,
        birthMonth = fields.birthMonth,
        birthDay = fields.birthDay,
        country = fields.country,
        dateJoined = fields.dateJoined,
        careerAspiration = fields.careerAspiration,
        favoriteSubject = fields.favoriteSubject,
        hobby = fields.hobby,
        bio = fields.bio,
        notes = fields.notes,
        status = fields.status,
        profileComplete = profileComplete,
        photoThumbPath = photoThumbPath,
        syncVersion = syncVersion,
        syncState = syncState.name,
        updatedAt = updatedAt,
    )
