package org.rolf.field.core.sync

import android.content.Context
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit
import org.rolf.field.RolfFieldApp

/**
 * Background sync entry point. A single unique queue ensures one sync at a
 * time; constraints keep it to unmetered Wi-Fi with battery not low, and
 * failures back off exponentially, per the offline-first sync design.
 */
class SyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as RolfFieldApp).container
        return when (
            val result = container.syncEngine.runSync(
                deviceLabel = "${Build.MANUFACTURER} ${Build.MODEL}",
                appVersion = container.appVersionName,
            )
        ) {
            is SyncResult.Success -> Result.success()
            is SyncResult.Revoked -> Result.failure()
            is SyncResult.Unavailable ->
                if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "rolf-field-sync"
        private const val MAX_ATTEMPTS = 8

        /** Queues a sync (manual "Sync now" and post-edit nudges both land here). */
        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.UNMETERED)
                        .setRequiresBatteryNotLow(true)
                        .build(),
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request,
            )
        }
    }
}
