package com.velocityx.app

import android.app.Application
import com.velocityx.app.core.database.VelocityDatabase
import com.velocityx.app.core.engine.DownloadManager
import com.velocityx.app.core.movies.ArchiveOrgClient
import com.velocityx.app.core.movies.MovieStore
import com.velocityx.app.core.movies.OttUpdateWorker
import com.velocityx.app.core.movies.TmdbClient
import com.velocityx.app.core.network.NetworkMonitor
import com.velocityx.app.core.settings.SettingsRepository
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
    lateinit var movieStore: MovieStore
        private set
    lateinit var archiveOrgClient: ArchiveOrgClient
        private set
    lateinit var tmdbClient: TmdbClient
        private set

    override fun onCreate() {
        super.onCreate()
        DownloadForegroundService.createChannels(this)
        database = VelocityDatabase.getInstance(this)
        settingsRepository = SettingsRepository(this)
        networkMonitor = NetworkMonitor(this)
        movieStore = MovieStore(this)
        archiveOrgClient = ArchiveOrgClient()
        tmdbClient = TmdbClient()
        downloadManager = DownloadManager(
            context = this,
            database = database,
            settingsRepository = settingsRepository,
            networkMonitor = networkMonitor
        )
        DownloadRecoveryWorker.schedule(this, settingsRepository.settings.value.wifiOnly)
        val moviesCfg = movieStore.config.value
        OttUpdateWorker.schedule(this, moviesCfg.autoCheckOttUpdates && moviesCfg.isTmdbConfigured)
    }
}
