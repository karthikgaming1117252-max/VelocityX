package com.velocityx.app

import android.app.Application
import com.velocityx.app.core.database.VelocityDatabase
import com.velocityx.app.core.engine.DownloadManager
import com.velocityx.app.core.network.NetworkMonitor
import com.velocityx.app.core.settings.SettingsRepository
import com.velocityx.app.core.telegram.TelegramBotClient
import com.velocityx.app.core.telegram.TelegramBotStore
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
    lateinit var telegramBotStore: TelegramBotStore
        private set
    lateinit var telegramBotClient: TelegramBotClient
        private set
    lateinit var cloudBridgeClient: com.velocityx.app.core.telegram.CloudBridgeClient
        private set

    override fun onCreate() {
        super.onCreate()
        DownloadForegroundService.createChannels(this)
        database = VelocityDatabase.getInstance(this)
        settingsRepository = SettingsRepository(this)
        networkMonitor = NetworkMonitor(this)
        telegramBotStore = TelegramBotStore(this)
        telegramBotClient = TelegramBotClient()
        cloudBridgeClient = com.velocityx.app.core.telegram.CloudBridgeClient()
        downloadManager = DownloadManager(
            context = this,
            database = database,
            settingsRepository = settingsRepository,
            networkMonitor = networkMonitor
        )
        DownloadRecoveryWorker.schedule(this, settingsRepository.settings.value.wifiOnly)
    }
}
