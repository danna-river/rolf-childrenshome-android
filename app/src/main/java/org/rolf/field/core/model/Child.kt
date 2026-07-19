package org.rolf.field.core.model

import kotlinx.serialization.Serializable

/** Child statuses accepted by the backend (`children_status_check`). */
enum class ChildStatus(val wire: String) {
    ACTIVE("active"),
    INACTIVE("inactive");

    companion object {
        fun fromWire(value: String?): ChildStatus =
            entries.firstOrNull { it.wire == value } ?: ACTIVE
    }
}

/** How a locally cached record relates to the server. */
enum class ChildSyncState {
    /** Matches the last server snapshot. */
    SYNCED,

    /** Local edits are queued in the outbox. */
    PENDING_SYNC,

    /** Created offline; the server will assign a ROLF ID during sync. */
    PENDING_CREATE,

    /** Legacy state from older builds; edited drafts are converted to pending creates. */
    DRAFT,

    /** A queued operation hit a server-side version conflict. */
    CONFLICT,
}

/**
 * The editable child field set — exactly the columns staff may write from the
 * field app. This is also the sync payload shape, so it is serializable.
 * All values stay in English per the backend contract.
 */
@Serializable
data class ChildFields(
    val firstName: String = "",
    val lastName: String = "",
    val birthYear: Int? = null,
    val birthMonth: Int? = null,
    val birthDay: Int? = null,
    val country: String = "",
    val dateJoined: String? = null, // ISO yyyy-MM-dd
    val careerAspiration: String = "",
    val favoriteSubject: String = "",
    val hobby: String = "",
    val bio: String = "",
    val notes: String = "",
    val status: String = ChildStatus.ACTIVE.wire,
) {
    val displayName: String
        get() = listOf(firstName, lastName).filter { it.isNotBlank() }.joinToString(" ")
}

/** A child record as read from the offline registry. */
data class Child(
    val localId: String,
    val serverId: String?,
    val rolfId: String?,
    val fields: ChildFields,
    /** Server-computed completeness flag behind the web "Missing Fields" badge. */
    val profileComplete: Boolean = false,
    val photoThumbPath: String?,
    val syncVersion: Long,
    val syncState: ChildSyncState,
    val updatedAt: Long,
) {
    val displayName: String get() = fields.displayName

    /** Web parity: inactive records never flag missing fields. */
    val hasMissingFields: Boolean
        get() = fields.status == ChildStatus.ACTIVE.wire && !profileComplete

    /** Age from the recorded birth date, matching the web registry's display. */
    fun ageYears(nowEpochMillis: Long = System.currentTimeMillis()): Int? {
        val year = fields.birthYear ?: return null
        val month = fields.birthMonth ?: 1
        val day = fields.birthDay ?: 1
        val calendar = java.util.Calendar.getInstance().apply { timeInMillis = nowEpochMillis }
        var age = calendar.get(java.util.Calendar.YEAR) - year
        val beforeBirthday =
            calendar.get(java.util.Calendar.MONTH) + 1 < month ||
                (calendar.get(java.util.Calendar.MONTH) + 1 == month &&
                    calendar.get(java.util.Calendar.DAY_OF_MONTH) < day)
        if (beforeBirthday) age -= 1
        return age.coerceAtLeast(0)
    }
}

/** Favorite-subject choices shared with the web form. */
enum class Subject(val wire: String) {
    MATH("Math"),
    LANGUAGE("Language"),
    SCIENCE("Science"),
    SOCIAL_STUDIES("Social Studies"),
    GYM("Gym / PE"),
    MUSIC("Music"),
    ART("Art"),
    HISTORY("History"),
    OTHER("Other"),
}

/** A country the staff member is assigned to, from the bootstrap payload. */
data class CountryConfig(
    val name: String,
    val isoCode: String,
)
