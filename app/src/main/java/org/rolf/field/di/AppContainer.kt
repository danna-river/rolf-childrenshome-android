package org.rolf.field.di

import android.content.Context
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.rolf.field.core.data.ChildRepository
import org.rolf.field.core.data.ConflictRepository
import org.rolf.field.core.data.MediaRepository
import org.rolf.field.core.data.RolfIdRepository
import org.rolf.field.core.data.SessionRepository
import org.rolf.field.core.db.RolfDatabase
import org.rolf.field.core.security.KeystoreMediaKeyProvider
import org.rolf.field.core.security.MediaCipher
import org.rolf.field.core.sync.SyncEngine
import org.rolf.field.core.sync.api.MockRolfApi
import org.rolf.field.core.sync.api.RolfApi

/**
 * Manual dependency graph. The API is the mock implementation until the
 * backend's /api/mobile/v1 endpoints ship; swapping in the HTTP client is a
 * one-line change here.
 */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext

    val appVersionName: String =
        runCatching {
            appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName
        }.getOrNull() ?: "dev"

    val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val database: RolfDatabase = RolfDatabase.build(appContext)

    val api: RolfApi = MockRolfApi()

    val sessionRepository = SessionRepository(appContext)

    val rolfIdRepository = RolfIdRepository(database.rolfIdBlockDao())

    val childRepository = ChildRepository(
        childDao = database.childDao(),
        countryDao = database.countryDao(),
        outboxDao = database.outboxDao(),
        rolfIds = rolfIdRepository,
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

    val outboxDao = database.outboxDao()
    val conflictDao = database.conflictDao()

    val syncEngine = SyncEngine(
        api = api,
        childDao = database.childDao(),
        countryDao = database.countryDao(),
        outboxDao = database.outboxDao(),
        conflictDao = database.conflictDao(),
        children = childRepository,
        rolfIds = rolfIdRepository,
        media = mediaRepository,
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
