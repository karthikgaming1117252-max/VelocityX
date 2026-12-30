package com.velocityx.app

import android.app.Application
import com.velocityx.app.core.database.VelocityDatabase
import com.velocityx.app.core.engine.DownloadManager
import com.velocityx.app.core.network.NetworkMonitor
import com.velocityx.app.core.scheduler.NightOwlWorker
import com.velocityx.app.core.settings.SettingsRepository
import com.velocityx.app.core.share.LocalFileShareServer
import com.velocityx.app.core.share.WebCockpitServer
import com.velocityx.app.service.DownloadForegroundService
import com.velocityx.app.service.DownloadRecoveryWorker

class VelocityApp : Application() {
    lateinit var database: VelocityDatabase
        private set
    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var networkMonitor: NetworkMonitor
        private set
    lateinit var downloadManager: DownloadManager
        private set
    lateinit var localFileShareServer: LocalFileShareServer
        private set
    lateinit var webCockpitServer: WebCockpitServer
        private set

    override fun onCreate() {
        super.onCreate()
        DownloadForegroundService.createChannels(this)
        database = VelocityDatabase.getInstance(this)
        settingsRepository = SettingsRepository(this)
        networkMonitor = NetworkMonitor(this)
        localFileShareServer = LocalFileShareServer()
        webCockpitServer = WebCockpitServer(this)
        downloadManager = DownloadManager(
            context = this,
            database = database,
            settingsRepository = settingsRepository,
            networkMonitor = networkMonitor
        )
        val s = settingsRepository.settings.value
        downloadManager.applySpeedLimit(s.speedLimitKbps)
        downloadManager.applyDualBoost(s.dualNetworkBoost, s.boostMobileCapMb)
        DownloadRecoveryWorker.schedule(this, s.wifiOnly)
        NightOwlWorker.schedule(this, s.nightOwlEnabled, s.wifiOnly)
    }
}
