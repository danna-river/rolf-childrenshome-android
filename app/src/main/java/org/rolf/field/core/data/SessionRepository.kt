package org.rolf.field.core.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.rolf.field.core.model.LeasePolicy
import org.rolf.field.core.model.StaffPermissions

/** Snapshot of the enrolled device session. */
data class Session(
    val enrolled: Boolean,
    val deviceInstallationId: String?,
    val staffEmail: String?,
    /** admin | staff, from the bootstrap payload. */
    val staffRole: String = StaffPermissions.ROLE_STAFF,
    val staffCountries: List<String>,
    val lastOnlineVerification: Long,
    val leaseExpiresAt: Long,
    val lastSuccessfulSync: Long,
) {
    fun leaseValid(now: Long = System.currentTimeMillis()): Boolean =
        enrolled && now < leaseExpiresAt

    fun leaseDaysLeft(now: Long = System.currentTimeMillis()): Int =
        TimeUnit.MILLISECONDS.toDays((leaseExpiresAt - now).coerceAtLeast(0)).toInt()

    /** Offline mirror of the web's admin/staff-country management rules. */
    val permissions: StaffPermissions
        get() = StaffPermissions(role = staffRole, countries = staffCountries)
}

/** Session persistence surface, abstracted so sync logic tests run on the JVM. */
interface SessionStore {
    val session: Flow<Session>
    suspend fun current(): Session
    suspend fun deviceInstallationId(): String
    suspend fun recordEnrollment(
        staffEmail: String,
        countries: List<String>,
        role: String = StaffPermissions.ROLE_STAFF,
        now: Long = System.currentTimeMillis(),
    )

    suspend fun recordSyncSuccess(now: Long = System.currentTimeMillis())
    suspend fun clear()
}

private val Context.sessionStore: DataStore<Preferences> by preferencesDataStore(
    name = "rolf-session",
)

/**
 * Device enrollment and offline-lease state. Backed by DataStore in
 * app-private storage; excluded from backup like everything else. Access and
 * refresh tokens are NOT kept here — they belong in Keystore-protected
 * storage wired in with the real Supabase sign-in.
 */
class SessionRepository(private val context: Context) : SessionStore {

    override val session: Flow<Session> = context.sessionStore.data.map { prefs ->
        Session(
            enrolled = prefs[ENROLLED] ?: false,
            deviceInstallationId = prefs[DEVICE_ID],
            staffEmail = prefs[STAFF_EMAIL],
            staffRole = prefs[STAFF_ROLE] ?: StaffPermissions.ROLE_STAFF,
            staffCountries = prefs[COUNTRIES]?.split('|')?.filter { it.isNotBlank() } ?: emptyList(),
            lastOnlineVerification = prefs[LAST_VERIFIED] ?: 0L,
            leaseExpiresAt = prefs[LEASE_EXPIRES] ?: 0L,
            lastSuccessfulSync = prefs[LAST_SYNC] ?: 0L,
        )
    }

    override suspend fun current(): Session = session.first()

    /** Installation ID is minted once per install and identifies the device row. */
    override suspend fun deviceInstallationId(): String {
        val existing = current().deviceInstallationId
        if (existing != null) return existing
        val minted = UUID.randomUUID().toString()
        context.sessionStore.edit { it[DEVICE_ID] = minted }
        return minted
    }

    /** Records a successful online verification and renews the 90-day lease. */
    override suspend fun recordEnrollment(
        staffEmail: String,
        countries: List<String>,
        role: String,
        now: Long,
    ) {
        context.sessionStore.edit { prefs ->
            prefs[ENROLLED] = true
            prefs[STAFF_EMAIL] = staffEmail
            prefs[STAFF_ROLE] = role
            prefs[COUNTRIES] = countries.joinToString("|")
            prefs[LAST_VERIFIED] = now
            prefs[LEASE_EXPIRES] = now + TimeUnit.DAYS.toMillis(LeasePolicy.OFFLINE_LEASE_DAYS.toLong())
        }
    }

    override suspend fun recordSyncSuccess(now: Long) {
        context.sessionStore.edit { prefs ->
            prefs[LAST_SYNC] = now
            prefs[LAST_VERIFIED] = now
            prefs[LEASE_EXPIRES] = now + TimeUnit.DAYS.toMillis(LeasePolicy.OFFLINE_LEASE_DAYS.toLong())
        }
    }

    /** Revoked or expired devices clear their session; callers also wipe Room. */
    override suspend fun clear() {
        context.sessionStore.edit { it.clear() }
    }

    private companion object {
        val ENROLLED = booleanPreferencesKey("enrolled")
        val DEVICE_ID = stringPreferencesKey("device_installation_id")
        val STAFF_EMAIL = stringPreferencesKey("staff_email")
        val STAFF_ROLE = stringPreferencesKey("staff_role")
        val COUNTRIES = stringPreferencesKey("staff_countries")
        val LAST_VERIFIED = longPreferencesKey("last_online_verification")
        val LEASE_EXPIRES = longPreferencesKey("lease_expires_at")
        val LAST_SYNC = longPreferencesKey("last_successful_sync")
    }
}
