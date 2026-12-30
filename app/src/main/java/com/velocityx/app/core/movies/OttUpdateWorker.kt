package com.velocityx.app.core.movies

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.velocityx.app.VelocityApp
import java.util.concurrent.TimeUnit

class OttUpdateWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? VelocityApp ?: return Result.success()
        val cfg = app.movieStore.config.value
        if (!cfg.autoCheckOttUpdates || !cfg.isTmdbConfigured) {
            return Result.success()
        }
        val watchlist = app.movieStore.watchlist.value.filter { it.source == MovieSource.TMDB_OTT }
        if (watchlist.isEmpty()) {
            return Result.success()
        }

        val updated = app.movieStore.watchlist.value.toMutableList()
        val newlyReleasedTitles = mutableListOf<String>()

        for (i in updated.indices) {
            val item = updated[i]
            val tmdbId = item.tmdbNumericId ?: continue
            val hadStreaming = item.hasStreamingOtt
            app.tmdbClient.fetchOttProviders(cfg.tmdbApiKey, tmdbId, cfg.region)
                .onSuccess { (link, providers) ->
                    val nowStreaming = providers.any { it.kind == "Stream" || it.kind == "Free" }
                    val becameAvailable = !hadStreaming && nowStreaming
                    updated[i] = item.copy(
                        ottProviders = providers,
                        ottLink = link ?: item.ottLink,
                        newlyOnOtt = item.newlyOnOtt || becameAvailable
                    )
                    if (becameAvailable) {
                        val names = providers.filter { it.kind == "Stream" || it.kind == "Free" }
                            .take(2)
                            .joinToString(", ") { it.name }
                        newlyReleasedTitles.add("${item.title} ($names)")
                    }
                }
        }

        app.movieStore.replaceWatchlist(updated)
        app.movieStore.updateConfig { it.copy(lastOttCheckEpochMs = System.currentTimeMillis()) }

        if (newlyReleasedTitles.isNotEmpty()) {
            showOttAlertNotification(applicationContext, newlyReleasedTitles)
        }
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "velocityx_ott_update_check"
        private const val CHANNEL_ID = "velocityx_ott_updates"
        private const val NOTIF_ID = 4201

        fun schedule(context: Context, enabled: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(WORK_NAME)
                return
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = PeriodicWorkRequestBuilder<OttUpdateWorker>(12, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        private fun showOttAlertNotification(context: Context, titles: List<String>) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "OTT Release Updates",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Notifies when watchlisted movies release on OTT platforms"
                }
                nm.createNotificationChannel(channel)
            }
            val summary = if (titles.size == 1) {
                titles.first()
            } else {
                "${titles.first()} +${titles.size - 1} more"
            }
            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Now on OTT in India")
                .setContentText(summary)
                .setAutoCancel(true)
                .build()
            runCatching { nm.notify(NOTIF_ID, notif) }
        }
    }
}
