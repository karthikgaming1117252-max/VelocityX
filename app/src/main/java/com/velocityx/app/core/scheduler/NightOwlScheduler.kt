package com.velocityx.app.core.scheduler

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.velocityx.app.VelocityApp
import com.velocityx.app.core.model.DownloadStatus
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

object NightOwlHelper {
    fun isWithinWindow(hourOfDay: Int, startHour: Int, endHour: Int): Boolean {
        val h = hourOfDay.coerceIn(0, 23)
        val s = startHour.coerceIn(0, 23)
        val e = endHour.coerceIn(0, 23)
        return if (s <= e) {
            h in s until e
        } else {
            h >= s || h < e // wraps past midnight (e.g., 23:00 -> 06:00)
        }
    }
}

/**
 * Night-Owl Autopilot Worker: wakes periodically, checks if current time is inside
 * the user's off-peak window, resumes queued downloads, and records a Morning Report.
 */
class NightOwlWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? VelocityApp ?: return Result.success()
        val settings = app.settingsRepository.settings.value
        if (!settings.nightOwlEnabled) return Result.success()

        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (!NightOwlHelper.isWithinWindow(hour, settings.nightOwlStartHour, settings.nightOwlEndHour)) {
            return Result.success()
        }

        val queuedCount = app.downloadManager.downloads.value.count {
            it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.PAUSED
        }
        val completedBefore = app.downloadManager.downloads.value.count {
            it.status == DownloadStatus.COMPLETED
        }

        if (queuedCount > 0) {
            app.downloadManager.resumeAll()
        }

        val ts = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(Date())
        val report = if (queuedCount > 0) {
            "Night Owl ($ts): Started $queuedCount queued item(s) • $completedBefore total done"
        } else {
            "Night Owl ($ts): Queue empty • $completedBefore total done"
        }
        app.settingsRepository.update { it.copy(nightOwlLastReport = report) }
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "velocityx_night_owl_autopilot"

        fun schedule(context: Context, enabled: Boolean, wifiOnly: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(WORK_NAME)
                return
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .build()
            val req = PeriodicWorkRequestBuilder<NightOwlWorker>(30, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()
            wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
