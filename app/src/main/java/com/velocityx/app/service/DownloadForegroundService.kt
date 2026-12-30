package com.velocityx.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.velocityx.app.MainActivity
import com.velocityx.app.R
import com.velocityx.app.VelocityApp
import com.velocityx.app.core.model.DownloadItem
import com.velocityx.app.core.util.FormatUtils

class DownloadForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE_ALL -> {
                (application as VelocityApp).downloadManager.pauseAll()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_UPDATE -> {
                val activeCount = intent.getIntExtra(EXTRA_ACTIVE_COUNT, 0)
                val speedBps = intent.getLongExtra(EXTRA_SPEED_BPS, 0L)
                val progress = intent.getIntExtra(EXTRA_PROGRESS, -1)
                val subtitle = intent.getStringExtra(EXTRA_SUBTITLE) ?: "Downloading..."
                val notification = buildNotification(activeCount, speedBps, progress, subtitle)
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTIFICATION_ID, notification)
                return START_STICKY
            }
            else -> {
                val notification = buildNotification(1, 0L, -1, "Preparing download engine...")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
                return START_STICKY
            }
        }
    }

    private fun buildNotification(
        activeCount: Int,
        speedBps: Long,
        progressPercent: Int,
        subtitle: String
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseIntent = Intent(this, DownloadForegroundService::class.java).apply {
            action = ACTION_PAUSE_ALL
        }
        val pausePending = PendingIntent.getService(
            this,
            1,
            pauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (activeCount == 1) {
            "Velocity X • ${FormatUtils.formatSpeed(speedBps)}"
        } else {
            "Velocity X • $activeCount active • ${FormatUtils.formatSpeed(speedBps)}"
        }

        if (speedBps > 0L) {
            speedSamples.add(speedBps)
            if (speedSamples.size > 32) speedSamples.removeAt(0)
        }
        val sparkBitmap = renderSpeedSparkline(speedSamples)

        return NotificationCompat.Builder(this, CHANNEL_ACTIVE_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setColor(0xFF2E9BFF.toInt())
            .setLargeIcon(sparkBitmap)
            .setStyle(
                NotificationCompat.BigPictureStyle()
                    .bigPicture(sparkBitmap)
                    .setSummaryText(subtitle)
            )
            .setContentIntent(openPending)
            .setProgress(100, progressPercent.coerceIn(0, 100), progressPercent < 0)
            .addAction(0, "Pause All", pausePending)
            .build()
    }

    private fun renderSpeedSparkline(samples: List<Long>): android.graphics.Bitmap {
        val w = 360
        val h = 96
        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        canvas.drawColor(0xFF07090E.toInt())

        val gridPaint = android.graphics.Paint().apply {
            color = 0xFF1A2636.toInt()
            strokeWidth = 1f
        }
        canvas.drawLine(0f, h * 0.33f, w.toFloat(), h * 0.33f, gridPaint)
        canvas.drawLine(0f, h * 0.66f, w.toFloat(), h * 0.66f, gridPaint)

        if (samples.size >= 2) {
            val maxVal = (samples.maxOrNull() ?: 1L).coerceAtLeast(1L).toFloat()
            val path = android.graphics.Path()
            val stepX = w.toFloat() / (samples.size - 1).coerceAtLeast(1)
            samples.forEachIndexed { idx, v ->
                val x = idx * stepX
                val y = h - 12f - ((v.toFloat() / maxVal) * (h - 24f))
                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            val linePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF2E9BFF.toInt()
                strokeWidth = 3.5f
                style = android.graphics.Paint.Style.STROKE
                strokeJoin = android.graphics.Paint.Join.ROUND
                strokeCap = android.graphics.Paint.Cap.ROUND
            }
            canvas.drawPath(path, linePaint)
        }
        return bmp
    }

    private val speedSamples = mutableListOf<Long>()

    companion object {
        const val CHANNEL_ACTIVE_ID = "velocity_x_active"
        const val CHANNEL_COMPLETE_ID = "velocity_x_complete"
        private const val NOTIFICATION_ID = 1001

        private const val ACTION_START = "com.velocityx.app.action.START"
        private const val ACTION_UPDATE = "com.velocityx.app.action.UPDATE"
        private const val ACTION_STOP = "com.velocityx.app.action.STOP"
        private const val ACTION_PAUSE_ALL = "com.velocityx.app.action.PAUSE_ALL"

        private const val EXTRA_ACTIVE_COUNT = "active_count"
        private const val EXTRA_SPEED_BPS = "speed_bps"
        private const val EXTRA_PROGRESS = "progress"
        private const val EXTRA_SUBTITLE = "subtitle"

        fun createChannels(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val activeChannel = NotificationChannel(
                CHANNEL_ACTIVE_ID,
                context.getString(R.string.channel_downloads_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.channel_downloads_desc)
                setShowBadge(false)
            }
            val completeChannel = NotificationChannel(
                CHANNEL_COMPLETE_ID,
                context.getString(R.string.channel_completed_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = context.getString(R.string.channel_completed_desc)
            }
            nm.createNotificationChannel(activeChannel)
            nm.createNotificationChannel(completeChannel)
        }

        fun start(context: Context) {
            runCatching {
                val intent = Intent(context, DownloadForegroundService::class.java).apply {
                    action = ACTION_START
                }
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun syncState(
            context: Context,
            activeCount: Int,
            speedBps: Long,
            activeItems: List<DownloadItem>
        ) {
            if (activeCount <= 0) {
                stop(context)
                return
            }
            val totalKnown = activeItems.filter { it.totalBytes > 0L }
            val progress = if (totalKnown.isNotEmpty()) {
                val sumTotal = totalKnown.sumOf { it.totalBytes }.coerceAtLeast(1L)
                val sumDone = totalKnown.sumOf { it.downloadedBytes }
                ((sumDone * 100L) / sumTotal).toInt().coerceIn(0, 100)
            } else -1
            val subtitle = activeItems.firstOrNull()?.fileName ?: "$activeCount downloads in progress"

            runCatching {
                val intent = Intent(context, DownloadForegroundService::class.java).apply {
                    action = ACTION_UPDATE
                    putExtra(EXTRA_ACTIVE_COUNT, activeCount)
                    putExtra(EXTRA_SPEED_BPS, speedBps)
                    putExtra(EXTRA_PROGRESS, progress)
                    putExtra(EXTRA_SUBTITLE, subtitle)
                }
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            runCatching {
                val intent = Intent(context, DownloadForegroundService::class.java).apply {
                    action = ACTION_STOP
                }
                context.startService(intent)
            }
        }
    }
}
