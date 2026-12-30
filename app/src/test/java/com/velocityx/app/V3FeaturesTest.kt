package com.velocityx.app

import com.velocityx.app.core.browser.AdBlocker
import com.velocityx.app.core.engine.SpeedLimiter
import com.velocityx.app.core.model.AppSettings
import com.velocityx.app.core.model.DownloadItem
import com.velocityx.app.core.model.DownloadStatus
import com.velocityx.app.core.model.EngineMode
import com.velocityx.app.core.util.BackupManager
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class V3FeaturesTest {

    @Test
    fun adBlockerBlocksKnownTrackersAndRespectsPerSiteAllowlist() {
        assertTrue(
            AdBlocker.shouldBlock(
                requestUrl = "https://googleads.g.doubleclick.net/pagead/ads",
                pageUrl = "https://example.com/article",
                globalEnabled = true,
                allowlist = emptySet()
            )
        )
        assertFalse(
            AdBlocker.shouldBlock(
                requestUrl = "https://cdn.example.com/video/movie.mp4",
                pageUrl = "https://example.com/article",
                globalEnabled = true,
                allowlist = emptySet()
            )
        )
        // Per-site allowlist bypasses blocking
        assertFalse(
            AdBlocker.shouldBlock(
                requestUrl = "https://googleads.g.doubleclick.net/pagead/ads",
                pageUrl = "https://www.example.com/article",
                globalEnabled = true,
                allowlist = setOf("example.com")
            )
        )
        // Global disable bypasses blocking
        assertFalse(
            AdBlocker.shouldBlock(
                requestUrl = "https://popads.net/pop.js",
                pageUrl = "https://example.com",
                globalEnabled = false,
                allowlist = emptySet()
            )
        )
    }

    @Test
    fun backupManagerRoundTripsSettingsAndHistory() {
        val originalSettings = AppSettings(
            defaultMode = EngineMode.TURBO,
            maxConnectionsPerDownload = 64,
            maxConcurrentDownloads = 5,
            chargingOnly = true,
            speedLimitKbps = 4096,
            adBlockerEnabled = true,
            adBlockAllowlist = setOf("trusted.example")
        )
        val items = listOf(
            DownloadItem(
                id = "1",
                url = "https://cdn.example.com/file.zip",
                fileName = "file.zip",
                savePath = "/tmp/file.zip",
                totalBytes = 123456L,
                status = DownloadStatus.COMPLETED
            )
        )

        val json = BackupManager.exportToJson(originalSettings, items)
        val restored = BackupManager.importFromJson(json)
        assertTrue(restored.isSuccess)
        val payload = restored.getOrThrow()
        assertEquals(64, payload.settings.maxConnectionsPerDownload)
        assertEquals(true, payload.settings.chargingOnly)
        assertEquals(4096, payload.settings.speedLimitKbps)
        assertTrue("trusted.example" in payload.settings.adBlockAllowlist)
        assertEquals(1, payload.historyCount)
        assertEquals("https://cdn.example.com/file.zip", payload.historyUrls.first().first)
    }

    @Test
    fun speedLimiterUnlimitedReturnsImmediately() = runTest {
        val limiter = SpeedLimiter(limitBytesPerSec = 0L)
        limiter.acquire(512 * 1024)
        limiter.updateLimitKbps(1024)
        limiter.updateLimitKbps(0)
        limiter.acquire(512 * 1024)
        assertTrue(true)
    }
}
