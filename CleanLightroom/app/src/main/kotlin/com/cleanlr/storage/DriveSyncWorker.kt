package com.cleanlr.storage

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Optional background Google Drive sync worker scheduled ONLY when the user turns on
 * Google Drive Sync in Settings. Respects Wi-Fi-only preference and user-dedicated Drive storage cap.
 */
class DriveSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val client = GoogleDriveSyncClient(applicationContext)
        val cfg = client.loadConfig()
        if (!cfg.syncEnabled) return Result.success()

        val store = LocalDocumentStore(applicationContext)
        return when (client.syncRecipesDelta(store)) {
            is DriveSyncOutcome.Success -> Result.success()
            is DriveSyncOutcome.DedicatedCapReached -> Result.success() // Pause cleanly until user raises cap
            is DriveSyncOutcome.GoogleQuotaExceeded -> Result.success() // Pause cleanly until user frees Drive space
            is DriveSyncOutcome.AuthRequired -> Result.failure()
            is DriveSyncOutcome.Failure -> Result.retry()
        }
    }

    companion object {
        private const val UNIQUE_PERIODIC_NAME = "cleanlr_gdrive_periodic_sync"
        private const val UNIQUE_IMMEDIATE_NAME = "cleanlr_gdrive_immediate_sync"

        fun scheduleOrCancel(context: Context, config: DriveSyncConfig) {
            val wm = runCatching { WorkManager.getInstance(context) }.getOrNull() ?: return
            if (!config.syncEnabled) {
                wm.cancelUniqueWork(UNIQUE_PERIODIC_NAME)
                wm.cancelUniqueWork(UNIQUE_IMMEDIATE_NAME)
                return
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(
                    if (config.wifiOnlyForPhotos) NetworkType.UNMETERED else NetworkType.CONNECTED
                )
                .build()
            val periodic = PeriodicWorkRequestBuilder<DriveSyncWorker>(6, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            wm.enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                periodic
            )
        }

        fun enqueueImmediateSync(context: Context, wifiOnly: Boolean) {
            val wm = runCatching { WorkManager.getInstance(context) }.getOrNull() ?: return
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .build()
            val oneTime = OneTimeWorkRequestBuilder<DriveSyncWorker>()
                .setConstraints(constraints)
                .build()
            wm.enqueueUniqueWork(UNIQUE_IMMEDIATE_NAME, ExistingWorkPolicy.REPLACE, oneTime)
        }
    }
}
