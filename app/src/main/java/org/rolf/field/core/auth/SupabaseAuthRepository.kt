package org.rolf.field.core.auth

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.createSupabaseClient
import org.rolf.field.core.sync.api.ApiUnavailableException

/**
 * Staff authentication via Supabase Auth. The Android app only uses the public
 * project URL/key; service-role/admin credentials remain server-side.
 */
class SupabaseAuthRepository(
    supabaseUrl: String,
    publishableKey: String,
) {
    private val configured = supabaseUrl.isNotBlank() && publishableKey.isNotBlank()

    private val client: SupabaseClient? = if (configured) {
        createSupabaseClient(supabaseUrl, publishableKey) {
            install(Auth)
        }
    } else {
        null
    }

    suspend fun signIn(email: String, password: String) {
        val auth = authPlugin()
        auth.awaitInitialization()
        auth.signInWith(Email) {
            this.email = email
            this.password = password
        }
    }

    suspend fun accessToken(): String {
        val auth = authPlugin()
        auth.awaitInitialization()
        auth.currentAccessTokenOrNull()?.let { return it }
        auth.loadFromStorage()
        return auth.currentAccessTokenOrNull()
            ?: throw ApiUnavailableException("No Supabase session is available. Sign in online first.")
    }

    private fun authPlugin(): Auth =
        client?.auth ?: throw ApiUnavailableException(
            "Supabase is not configured. Add SUPABASE_URL and SUPABASE_PUBLISHABLE_KEY to local.properties.",
        )
}
