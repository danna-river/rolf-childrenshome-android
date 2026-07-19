package org.rolf.field.core.model

/**
 * Mirror of the web app's canManageChildCountry rule: admins manage every
 * child, staff manage only children in their assigned countries. The role and
 * country list come from the bootstrap payload and live in the session store,
 * so the check works fully offline.
 */
data class StaffPermissions(
    val role: String,
    val countries: List<String>,
) {
    val isAdmin: Boolean get() = role == ROLE_ADMIN

    fun canManageCountry(country: String?): Boolean =
        isAdmin || (!country.isNullOrBlank() && country in countries)

    companion object {
        const val ROLE_ADMIN = "admin"
        const val ROLE_STAFF = "staff"
    }
}
