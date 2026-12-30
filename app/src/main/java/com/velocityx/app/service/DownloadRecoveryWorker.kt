package com.velocityx.app.service

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.velocityx.app.VelocityApp
import java.util.concurrent.TimeUnit

/**
 * Periodically checks for queued/interrupted downloads when network & battery conditions allow.
 */
class DownloadRecoveryWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? VelocityApp ?: return Result.failure()
        if (app.settingsRepository.settings.value.autoResumeOnReconnect &&
            app.downloadManager.canStartOnCurrentNetwork()
        ) {
            app.downloadManager.scheduleNextDownloads()
        }
        return Result.success()
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "velocity_x_recovery_worker"

        fun schedule(context: Context, wifiOnly: Boolean) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build()

            val request = PeriodicWorkRequestBuilder<DownloadRecoveryWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }
    }
}
