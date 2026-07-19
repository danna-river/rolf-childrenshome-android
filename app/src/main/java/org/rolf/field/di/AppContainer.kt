package org.rolf.field.di

import android.content.Context
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.rolf.field.BuildConfig
import org.rolf.field.core.auth.SupabaseAuthRepository
import org.rolf.field.core.data.ChildRepository
import org.rolf.field.core.data.ConflictRepository
import org.rolf.field.core.data.IntakeRepository
import org.rolf.field.core.data.MediaLibraryRepository
import org.rolf.field.core.data.MediaRepository
import org.rolf.field.core.data.SessionRepository
import org.rolf.field.core.db.RolfDatabase
import org.rolf.field.core.security.KeystoreMediaKeyProvider
import org.rolf.field.core.security.MediaCipher
import org.rolf.field.core.sync.SyncEngine
import org.rolf.field.core.sync.api.HttpRolfApi
import org.rolf.field.core.sync.api.MockRolfApi
import org.rolf.field.core.sync.api.RolfApi

/**
 * Manual dependency graph. With ROLF_API_BASE_URL configured, sync uses the
 * hosted server-owned mobile API. Blank config falls back to mock mode for
 * local UI demos.
 */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext

    val appVersionName: String =
        runCatching {
            appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName
        }.getOrNull() ?: "dev"

    val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val database: RolfDatabase = RolfDatabase.build(appContext)

    val authRepository = SupabaseAuthRepository(
        supabaseUrl = BuildConfig.SUPABASE_URL,
        publishableKey = BuildConfig.SUPABASE_PUBLISHABLE_KEY,
    )

    val usesRealApi: Boolean = BuildConfig.ROLF_API_BASE_URL.isNotBlank()

    val api: RolfApi = if (!usesRealApi) {
        MockRolfApi()
    } else {
        HttpRolfApi(
            baseUrl = BuildConfig.ROLF_API_BASE_URL,
            accessToken = authRepository::accessToken,
        )
    }

    val sessionRepository = SessionRepository(appContext)

    val childRepository = ChildRepository(
        childDao = database.childDao(),
        countryDao = database.countryDao(),
        outboxDao = database.outboxDao(),
    )

    val mediaRepository = MediaRepository(
        dao = database.pendingMediaDao(),
        cipher = MediaCipher(KeystoreMediaKeyProvider()),
        mediaDir = File(appContext.filesDir, "pending_media"),
    )

    val conflictRepository = ConflictRepository(
        conflictDao = database.conflictDao(),
        outboxDao = database.outboxDao(),
        childDao = database.childDao(),
    )

    val intakeRepository = IntakeRepository(
        intakeDao = database.intakeDao(),
    )

    val mediaLibraryRepository = MediaLibraryRepository(
        childMediaDao = database.childMediaDao(),
        mediaOpDao = database.mediaOpDao(),
        intakeRepository = intakeRepository,
    )

    val outboxDao = database.outboxDao()
    val conflictDao = database.conflictDao()
    val mediaOpDao = database.mediaOpDao()

    val syncEngine = SyncEngine(
        api = api,
        childDao = database.childDao(),
        countryDao = database.countryDao(),
        outboxDao = database.outboxDao(),
        conflictDao = database.conflictDao(),
        mediaOpDao = database.mediaOpDao(),
        children = childRepository,
        media = mediaRepository,
        intake = intakeRepository,
        library = mediaLibraryRepository,
        session = sessionRepository,
        onRevoked = { clearLocalCache() },
    )

    /** Wipes every cached record after revocation or lease expiry. */
    suspend fun clearLocalCache() {
        database.clearAllTables()
    }

    fun clearLocalCacheAsync() {
        applicationScope.launch { clearLocalCache() }
    }
}
